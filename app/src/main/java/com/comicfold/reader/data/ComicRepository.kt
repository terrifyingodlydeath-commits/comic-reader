package com.comicfold.reader.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.foldcomic_ffi.FfiComicFormat
import uniffi.foldcomic_ffi.FfiPageMeta
import uniffi.foldcomic_ffi.FfiReadingDirection
import uniffi.foldcomic_ffi.FfiRgb
import uniffi.foldcomic_ffi.FoldComicArchive
import uniffi.foldcomic_ffi.FoldStateStore
import uniffi.foldcomic_ffi.ffiGeneratePaperTexture
import uniffi.foldcomic_ffi.ffiSampleId
import java.io.File
import java.io.FileOutputStream

/**
 * Android comic loader and persistence coordinator backed by the shared Rust core (UniFFI):
 *  - Built-in 4-page SVG sample comic (FOLDLINE #01 — Signal at Meridian) via Rust + resvg
 *  - .cbz / .zip archives and multi-image sets via Rust (natural sort, LRU cache, auto-crop)
 *  - .pdf documents via Android's native PdfRenderer
 *  - Persistent library history, bookmarks, read-later queue, stats & settings via Rust FoldStateStore
 */
class ComicRepository(private val context: Context) {

    val stateStore: FoldStateStore = FoldStateStore.load(
        File(context.filesDir, "foldcomic_state.json").absolutePath
    )

    private val comicsDir: File = File(context.filesDir, "comics").apply { mkdirs() }

    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val cacheSizeKb = (maxMemoryKb / 5).coerceAtLeast(16 * 1024)

    private val bitmapCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    private var activePdfPfd: ParcelFileDescriptor? = null
    private var activePdfRenderer: PdfRenderer? = null
    private var activePdfPath: String? = null
    private var sampleCoverBitmap: Bitmap? = null
    private var paperGrainBitmap: Bitmap? = null

    fun saveState() {
        runCatching { stateStore.save() }
    }

    suspend fun getPaperTexture(): Bitmap? = withContext(Dispatchers.IO) {
        paperGrainBitmap?.let { if (!it.isRecycled) return@withContext it }
        runCatching {
            ffiGeneratePaperTexture(128u).toBitmap().also { paperGrainBitmap = it }
        }.getOrNull()
    }

    suspend fun getSampleCover(): Bitmap? = withContext(Dispatchers.IO) {
        sampleCoverBitmap?.let { if (!it.isRecycled) return@withContext it }
        runCatching {
            val archive = FoldComicArchive.openSample(360u)
            archive.getPage(0u, 360u, false)?.toBitmap()?.also { sampleCoverBitmap = it }
        }.getOrNull()
    }

    suspend fun openSample(): OpenedComic = withContext(Dispatchers.IO) {
        closePdf()
        val archive = FoldComicArchive.openSample(960u)
        OpenedComic.Rust(archive)
    }

    suspend fun openSavedPath(id: String, path: String?): Result<OpenedComic> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (id == ffiSampleId() || path.isNullOrBlank()) {
                    return@runCatching openSample()
                }
                val file = File(path)
                require(file.exists()) { "Comic file was moved or deleted." }
                if (file.extension.equals("pdf", ignoreCase = true)) {
                    openPdfFile(file, file.nameWithoutExtension, id)
                } else {
                    closePdf()
                    val archive = FoldComicArchive.openPath(file.absolutePath)
                    OpenedComic.Rust(archive)
                }
            }
        }

    suspend fun importUris(uris: List<Uri>): Result<OpenedComic> = withContext(Dispatchers.IO) {
        runCatching {
            require(uris.isNotEmpty()) { "No files selected." }

            if (uris.size == 1) {
                val uri = uris[0]
                val displayName = queryDisplayName(uri) ?: "Comic"
                val ext = displayName.substringAfterLast('.', "").lowercase()
                val safeName = sanitizeFilename(displayName.substringBeforeLast('.'))
                val targetFile = File(comicsDir, "${safeName}_${System.currentTimeMillis()}.$ext")
                copyUriToFile(uri, targetFile)

                val opened = if (ext == "pdf") {
                    openPdfFile(targetFile, displayName.substringBeforeLast('.'), "pdf:${targetFile.absolutePath}")
                } else {
                    closePdf()
                    val archive = FoldComicArchive.openPath(targetFile.absolutePath)
                    OpenedComic.Rust(archive)
                }
                registerOpenedComic(opened)
                return@runCatching opened
            } else {
                // Multi-image import bundled into an app-local directory
                val folderName = "images_${System.currentTimeMillis()}"
                val dir = File(comicsDir, folderName).apply { mkdirs() }
                val paths = mutableListOf<String>()
                uris.forEachIndexed { idx, uri ->
                    val name = queryDisplayName(uri) ?: "page_${idx + 1}.jpg"
                    val dest = File(dir, sanitizeFilename(name))
                    copyUriToFile(uri, dest)
                    paths.add(dest.absolutePath)
                }
                closePdf()
                val firstTitle = queryDisplayName(uris[0])?.substringBeforeLast('.') ?: "Imported Images"
                val archive = FoldComicArchive.openImageFiles(paths.sorted(), firstTitle)
                val opened = OpenedComic.Rust(archive)
                registerOpenedComic(opened)
                return@runCatching opened
            }
        }
    }

    private fun registerOpenedComic(comic: OpenedComic) {
        val dir = stateStore.getDirection()
        stateStore.upsertComicEntry(
            id = comic.id,
            title = comic.title,
            format = comic.format,
            pageCount = comic.pageCount.toUInt(),
            sourcePath = comic.sourcePath,
            accent = comic.accent,
            direction = dir,
            coverOffset = false
        )
        saveState()
    }

    private fun openPdfFile(file: File, title: String, id: String): OpenedComic.Pdf {
        closePdf()
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        val metas = mutableListOf<FfiPageMeta>()
        for (i in 0 until renderer.pageCount) {
            renderer.openPage(i).use { page ->
                val w = page.width.coerceAtLeast(1)
                val h = page.height.coerceAtLeast(1)
                metas.add(
                    FfiPageMeta(
                        index = i.toUInt(),
                        width = w.toUInt(),
                        height = h.toUInt(),
                        isWide = w.toFloat() > h.toFloat() * 1.12f
                    )
                )
            }
        }
        activePdfPfd = pfd
        activePdfRenderer = renderer
        activePdfPath = file.absolutePath
        return OpenedComic.Pdf(
            id = id,
            title = title,
            sourcePath = file.absolutePath,
            accent = FfiRgb(232u, 106u, 72u),
            pages = metas
        )
    }

    suspend fun loadPage(
        comic: OpenedComic,
        pageIndex: Int,
        targetWidthPx: Int = 1080,
        contrastBoost: Boolean = false
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (pageIndex < 0 || pageIndex >= comic.pageCount) return@withContext null
        val key = "${comic.id}:$pageIndex:$targetWidthPx:$contrastBoost"
        bitmapCache.get(key)?.let { if (!it.isRecycled) return@withContext it }

        val bmp = when (comic) {
            is OpenedComic.Rust -> {
                comic.archive
                    .getPage(pageIndex.toUInt(), targetWidthPx.toUInt(), contrastBoost)
                    ?.toBitmap()
            }
            is OpenedComic.Pdf -> renderPdfPage(pageIndex, targetWidthPx)
        }
        if (bmp != null) {
            bitmapCache.put(key, bmp)
        }
        bmp
    }

    suspend fun getCropBounds(
        comic: OpenedComic,
        pageIndex: Int,
        targetWidthPx: Int = 600
    ): CropBounds = withContext(Dispatchers.IO) {
        when (comic) {
            is OpenedComic.Rust -> CropBounds.from(
                comic.archive.getCropBox(pageIndex.toUInt(), targetWidthPx.toUInt())
            )
            is OpenedComic.Pdf -> CropBounds.FULL
        }
    }

    private fun renderPdfPage(pageIndex: Int, targetWidthPx: Int): Bitmap? {
        val renderer = activePdfRenderer ?: return null
        return synchronized(renderer) {
            if (pageIndex < 0 || pageIndex >= renderer.pageCount) return null
            renderer.openPage(pageIndex).use { page ->
                val scale = targetWidthPx.toFloat() / page.width.coerceAtLeast(1)
                val height = (page.height * scale).toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(targetWidthPx, height, Bitmap.Config.ARGB_8888)
                Canvas(bitmap).drawColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        }
    }

    fun deleteLocalFileIfManaged(sourcePath: String?) {
        if (sourcePath.isNullOrBlank()) return
        runCatching {
            val f = File(sourcePath)
            if (f.canonicalPath.startsWith(comicsDir.canonicalPath)) {
                if (f.parentFile?.canonicalPath?.startsWith(comicsDir.canonicalPath) == true &&
                    f.parentFile != comicsDir
                ) {
                    f.parentFile?.deleteRecursively()
                } else {
                    f.delete()
                }
            }
        }
    }

    fun closePdf() {
        runCatching { activePdfRenderer?.close() }
        activePdfRenderer = null
        runCatching { activePdfPfd?.close() }
        activePdfPfd = null
        activePdfPath = null
    }

    private fun copyUriToFile(uri: Uri, dest: File) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        } ?: error("Unable to read selected file.")
    }

    private fun queryDisplayName(uri: Uri): String? {
        return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIdx != -1 && cursor.moveToFirst()) cursor.getString(nameIdx) else null
        }
    }

    private fun sanitizeFilename(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('_')
        return cleaned.ifEmpty { "comic" }.take(64)
    }
}
