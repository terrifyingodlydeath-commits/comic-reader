package com.comicfold.reader.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

/**
 * Low-memory comic archive loader supporting:
 *  - .cbz (ZIP of images, downsampled via inSampleSize)
 *  - .pdf (rendered on demand via Android PdfRenderer)
 *  - built-in multi-page sample comic ("ASTRO FOLD #1")
 */
class ComicRepository(private val context: Context) {

    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val cacheSizeKb = (maxMemoryKb / 6).coerceAtLeast(8 * 1024)

    private val pageCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    private var activeTempFile: File? = null
    private var activeZip: ZipFile? = null
    private var activeZipEntries: List<String> = emptyList()
    private var activePdfPfd: ParcelFileDescriptor? = null
    private var activePdfRenderer: PdfRenderer? = null

    fun builtInSampleComic(): ComicBook = ComicBook(
        id = "sample_astro_fold_1",
        title = "ASTRO FOLD #1",
        subtitle = "Built-in Foldable Showcase",
        format = ComicFormat.SAMPLE,
        pageCount = 8
    )

    suspend fun openUri(uri: Uri): Result<ComicBook> = withContext(Dispatchers.IO) {
        runCatching {
            closeActive()
            val displayName = queryDisplayName(uri) ?: "Comic"
            val ext = displayName.substringAfterLast('.', "").lowercase()
            val format = when (ext) {
                "pdf" -> ComicFormat.PDF
                else -> ComicFormat.CBZ
            }

            // Copy to app cache so ZipFile and PdfRenderer have random-access file descriptors.
            val cacheFile = File(context.cacheDir, "active_comic_${System.currentTimeMillis()}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(cacheFile).use { output -> input.copyTo(output) }
            } ?: error("Unable to open selected file.")

            activeTempFile = cacheFile

            val pageCount = when (format) {
                ComicFormat.PDF -> {
                    val pfd = ParcelFileDescriptor.open(cacheFile, ParcelFileDescriptor.MODE_READ_ONLY)
                    val renderer = PdfRenderer(pfd)
                    activePdfPfd = pfd
                    activePdfRenderer = renderer
                    renderer.pageCount
                }
                ComicFormat.CBZ -> {
                    val zip = ZipFile(cacheFile)
                    val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp")
                    val entries = zip.entries().asSequence()
                        .filter { !it.isDirectory }
                        .map { it.name }
                        .filter { name ->
                            val e = name.substringAfterLast('.', "").lowercase()
                            e in imageExtensions && !name.startsWith("__MACOSX")
                        }
                        .sorted()
                        .toList()
                    require(entries.isNotEmpty()) { "No comic page images found in archive." }
                    activeZip = zip
                    activeZipEntries = entries
                    entries.size
                }
                ComicFormat.SAMPLE -> 8
            }

            pageCache.evictAll()

            ComicBook(
                id = uri.toString(),
                title = displayName.substringBeforeLast('.'),
                subtitle = "$pageCount pages • ${format.label}",
                format = format,
                pageCount = pageCount,
                uri = uri
            )
        }
    }

    suspend fun loadPage(book: ComicBook, pageIndex: Int, targetWidthPx: Int = 1080): Bitmap? =
        withContext(Dispatchers.IO) {
            if (pageIndex < 0 || pageIndex >= book.pageCount) return@withContext null
            val cacheKey = "${book.id}:$pageIndex:$targetWidthPx"
            pageCache.get(cacheKey)?.let { if (!it.isRecycled) return@withContext it }

            val bitmap = when (book.format) {
                ComicFormat.SAMPLE -> renderSamplePage(pageIndex, targetWidthPx.coerceIn(720, 1280))
                ComicFormat.CBZ -> decodeCbzPage(pageIndex, targetWidthPx)
                ComicFormat.PDF -> renderPdfPage(pageIndex, targetWidthPx)
            }

            if (bitmap != null) {
                pageCache.put(cacheKey, bitmap)
            }
            bitmap
        }

    private fun decodeCbzPage(pageIndex: Int, targetWidthPx: Int): Bitmap? {
        val zip = activeZip ?: return null
        val entryName = activeZipEntries.getOrNull(pageIndex) ?: return null
        val entry = zip.getEntry(entryName) ?: return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, bounds) }

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= targetWidthPx) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }

    private fun renderPdfPage(pageIndex: Int, targetWidthPx: Int): Bitmap? {
        val renderer = activePdfRenderer ?: return null
        return synchronized(renderer) {
            renderer.openPage(pageIndex).use { page ->
                val scale = targetWidthPx.toFloat() / page.width.coerceAtLeast(1)
                val height = (page.height * scale).toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(targetWidthPx, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        }
    }

    fun closeActive() {
        runCatching { activeZip?.close() }
        activeZip = null
        activeZipEntries = emptyList()

        runCatching { activePdfRenderer?.close() }
        activePdfRenderer = null
        runCatching { activePdfPfd?.close() }
        activePdfPfd = null

        activeTempFile?.delete()
        activeTempFile = null
    }

    private fun queryDisplayName(uri: Uri): String? {
        return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIdx != -1 && cursor.moveToFirst()) cursor.getString(nameIdx) else null
        }
    }

    private fun renderSamplePage(pageIndex: Int, width: Int): Bitmap {
        val height = (width * 1.45f).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val palettes = listOf(
            intArrayOf(Color.parseColor("#182032"), Color.parseColor("#FF7043")),
            intArrayOf(Color.parseColor("#1D263B"), Color.parseColor("#4DD0E1")),
            intArrayOf(Color.parseColor("#2A1B3D"), Color.parseColor("#FFB74D")),
            intArrayOf(Color.parseColor("#162B2B"), Color.parseColor("#AED581"))
        )
        val pal = palettes[pageIndex % palettes.size]

        // Paper background
        val paperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FAF4E8") }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paperPaint)

        // Outer comic border
        val margin = width * 0.055f
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111318")
            style = Paint.Style.STROKE
            strokeWidth = width * 0.009f
        }

        // Top hero panel
        val topRect = RectF(margin, margin, width - margin, height * 0.56f)
        val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                topRect.left, topRect.top, topRect.right, topRect.bottom,
                pal[0], pal[1], Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(topRect, gradPaint)

        // Stylized horizon circle / sun
        val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFF3E0") }
        canvas.drawCircle(
            topRect.centerX(),
            topRect.top + topRect.height() * 0.42f,
            width * (0.14f + (pageIndex % 3) * 0.02f),
            sunPaint
        )

        // Diagonal action lines
        val actionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(45, 255, 255, 255)
            strokeWidth = width * 0.006f
        }
        for (i in 0..6) {
            val x = topRect.left + i * (topRect.width() / 6f)
            canvas.drawLine(x, topRect.bottom, x + width * 0.14f, topRect.top, actionPaint)
        }
        canvas.drawRect(topRect, borderPaint)

        // Bottom two panels
        val gap = width * 0.03f
        val botTop = topRect.bottom + gap
        val botBottom = height - margin - width * 0.06f
        val leftPanel = RectF(margin, botTop, width / 2f - gap / 2f, botBottom)
        val rightPanel = RectF(width / 2f + gap / 2f, botTop, width - margin, botBottom)

        val panelFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#212633") }
        canvas.drawRect(leftPanel, panelFill)
        canvas.drawRect(leftPanel, borderPaint)

        val panelFill2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal[1] }
        canvas.drawRect(rightPanel, panelFill2)
        canvas.drawRect(rightPanel, borderPaint)

        // Speech bubble on top panel
        val captions = listOf(
            "ASTRO FOLD #1\nSWIPE OR TAP TO TURN",
            "\"THE HINGE OPENS\nA NEW DIMENSION!\"",
            "\"TWO PAGES.\nZERO LAG.\"",
            "\"WAIT... LOOK AT\nTHE HORIZON!\"",
            "\"LOW MEMORY ENGINE\nENGAGED.\"",
            "\"UNFOLD YOUR\nDEVICE TO SPREAD.\"",
            "\"CHAPTER ONE:\nTHE FOLD.\"",
            "TO BE CONTINUED\nIN .CBZ / .PDF"
        )
        val bubbleRect = RectF(
            topRect.left + width * 0.08f,
            topRect.bottom - height * 0.15f,
            topRect.right - width * 0.08f,
            topRect.bottom - height * 0.03f
        )
        val bubbleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(bubbleRect, width * 0.04f, width * 0.04f, bubbleFill)
        canvas.drawRoundRect(bubbleRect, width * 0.04f, width * 0.04f, borderPaint)

        val tail = Path().apply {
            moveTo(bubbleRect.centerX() - 24f, bubbleRect.bottom)
            lineTo(bubbleRect.centerX(), bubbleRect.bottom + 36f)
            lineTo(bubbleRect.centerX() + 24f, bubbleRect.bottom)
            close()
        }
        canvas.drawPath(tail, bubbleFill)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111318")
            textSize = width * 0.042f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val lines = captions[pageIndex % captions.size].split("\n")
        val lineHeight = textPaint.textSize * 1.3f
        val startY = bubbleRect.centerY() - ((lines.size - 1) * lineHeight) / 2f + textPaint.textSize * 0.35f
        lines.forEachIndexed { idx, line ->
            canvas.drawText(line, bubbleRect.centerX(), startY + idx * lineHeight, textPaint)
        }

        // Labels inside bottom panels
        val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = width * 0.036f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("PANEL ${pageIndex * 2 + 1}", leftPanel.centerX(), leftPanel.centerY(), subTextPaint)
        subTextPaint.color = Color.parseColor("#111318")
        canvas.drawText("PANEL ${pageIndex * 2 + 2}", rightPanel.centerX(), rightPanel.centerY(), subTextPaint)

        // Page number footer
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4A4F5C")
            textSize = width * 0.032f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("Page ${pageIndex + 1} / 8", width / 2f, height - margin * 0.5f, footerPaint)

        return bitmap
    }
}
