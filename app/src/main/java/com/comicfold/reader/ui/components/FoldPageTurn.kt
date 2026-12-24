package com.comicfold.reader.ui.components

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.comicfold.reader.data.CropBounds
import uniffi.foldcomic_ffi.FfiCurlFrame
import uniffi.foldcomic_ffi.FfiPageHalf
import uniffi.foldcomic_ffi.FfiPageRef
import uniffi.foldcomic_ffi.FfiPoint2D
import uniffi.foldcomic_ffi.FfiReaderSettings
import uniffi.foldcomic_ffi.FfiReadingDirection
import uniffi.foldcomic_ffi.FfiSpringOutcomeKind
import uniffi.foldcomic_ffi.FfiSpreadSlot
import uniffi.foldcomic_ffi.FoldCurlEngine
import uniffi.foldcomic_ffi.ffiZoomLevel
import kotlin.math.abs

data class PageRenderAsset(
    val bitmap: Bitmap,
    val crop: CropBounds = CropBounds.FULL
)

@Stable
class FoldCurlController(
    val engine: FoldCurlEngine = FoldCurlEngine()
) {
    var frameTick by mutableIntStateOf(0)
    var isDragging by mutableStateOf(false)
    var pageW by mutableFloatStateOf(400f)
    var pageH by mutableFloatStateOf(600f)
    var isDual by mutableStateOf(false)
    var direction by mutableStateOf(FfiReadingDirection.LTR)
    var slotIndex by mutableIntStateOf(0)
    var slotCount by mutableIntStateOf(1)

    fun triggerTurn(delta: Int, grabY: Float? = null): Boolean {
        if (engine.isBusy()) return false
        val started = engine.triggerAnimatedTurn(
            slotIndex = slotIndex.toUInt(),
            slotCount = slotCount.toUInt(),
            delta = delta,
            grabY = grabY,
            pageW = pageW,
            pageH = pageH,
            isDual = isDual,
            direction = direction
        )
        if (started) frameTick++
        return started
    }

    fun cancel() {
        engine.cancel()
        isDragging = false
        frameTick++
    }
}

/**
 * Interactive 2D spine-constrained page-curl reader view driven by Rust's FoldCurlEngine.
 * Renders flat_poly, rev_poly (revealed next spread), and flap_poly (reflected back-of-page)
 * using exact Sutherland-Hodgman polygons computed in foldcomic-core.
 */
@Composable
fun FoldPageTurnView(
    controller: FoldCurlController,
    currentSlot: FfiSpreadSlot?,
    destSlot: FfiSpreadSlot?,
    slotIndex: Int,
    slotCount: Int,
    isDual: Boolean,
    direction: FfiReadingDirection,
    settings: FfiReaderSettings,
    paperTexture: Bitmap?,
    resolvePage: (Int) -> PageRenderAsset?,
    onCommitSlot: (Int) -> Unit,
    onCenterTap: () -> Unit,
    onHapticTick: (Boolean) -> Unit,
    onPlayRustle: () -> Unit,
    modifier: Modifier = Modifier
) {
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    val targetZoom = remember { ffiZoomLevel().coerceAtLeast(1.8f) }

    // Keep controller synced with reader state
    controller.slotIndex = slotIndex
    controller.slotCount = slotCount
    controller.isDual = isDual
    controller.direction = direction

    // Compute fitted spread frame geometry inside viewport
    val baseAspect = 0.667f
    val fit = remember(viewSize, isDual) {
        if (viewSize.width == 0 || viewSize.height == 0) {
            SpreadFit(0f, 0f, 400f, 600f)
        } else {
            val vw = viewSize.width.toFloat()
            val vh = viewSize.height.toFloat()
            val targetRatio = if (isDual) baseAspect * 2f else baseAspect
            val fw: Float
            val fh: Float
            if (vw / vh > targetRatio) {
                fh = vh * 0.96f
                fw = fh * targetRatio
            } else {
                fw = vw * 0.98f
                fh = fw / targetRatio
            }
            val pw = if (isDual) fw * 0.5f else fw
            val ox = (vw - fw) * 0.5f
            val oy = (vh - fh) * 0.5f
            SpreadFit(ox, oy, pw, fh)
        }
    }
    controller.pageW = fit.pageW
    controller.pageH = fit.pageH

    // Reset zoom when slot changes
    LaunchedEffect(slotIndex) {
        zoomScale = 1f
        panOffset = Offset.Zero
    }

    // Damped spring animation loop synced to vsync
    LaunchedEffect(controller.frameTick) {
        if (!controller.engine.isBusy()) return@LaunchedEffect
        var lastNanos = 0L
        while (controller.engine.isBusy()) {
            withFrameNanos { nanos ->
                val dt = if (lastNanos == 0L) 0.016f
                else ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.032f)
                lastNanos = nanos

                val res = controller.engine.stepSpring(
                    dt = dt,
                    pageW = fit.pageW,
                    pageH = fit.pageH,
                    isDual = isDual,
                    direction = direction
                )
                if (res.crossedThreshold && settings.haptics) {
                    onHapticTick(true)
                }
                when (res.kind) {
                    FfiSpringOutcomeKind.COMMIT -> {
                        if (settings.soundEnabled) onPlayRustle()
                        onCommitSlot(res.destSlotIndex.toInt())
                    }
                    FfiSpringOutcomeKind.CANCELLED -> {
                        controller.isDragging = false
                    }
                    FfiSpringOutcomeKind.RUNNING -> Unit
                }
                controller.frameTick++
            }
        }
    }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextScale = (zoomScale * zoomChange).coerceIn(1f, 3.5f)
        zoomScale = nextScale
        if (nextScale > 1.01f) {
            val maxPanX = (viewSize.width * (nextScale - 1f)) * 0.5f
            val maxPanY = (viewSize.height * (nextScale - 1f)) * 0.5f
            panOffset = Offset(
                x = (panOffset.x + panChange.x).coerceIn(-maxPanX, maxPanX),
                y = (panOffset.y + panChange.y).coerceIn(-maxPanY, maxPanY)
            )
        } else {
            panOffset = Offset.Zero
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewSize = it }
            .then(
                if (zoomScale > 1.01f) Modifier.transformable(transformState)
                else Modifier
            )
            .pointerInput(slotIndex, slotCount, isDual, direction, settings.edgeTapTurn, zoomScale) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        if (zoomScale > 1.15f) {
                            zoomScale = 1f
                            panOffset = Offset.Zero
                        } else {
                            zoomScale = targetZoom
                            val cx = size.width * 0.5f
                            val cy = size.height * 0.5f
                            panOffset = Offset(
                                x = (cx - tapOffset.x) * (targetZoom - 1f) * 0.6f,
                                y = (cy - tapOffset.y) * (targetZoom - 1f) * 0.6f
                            )
                        }
                    },
                    onTap = { tapOffset ->
                        if (zoomScale > 1.15f) {
                            onCenterTap()
                            return@detectTapGestures
                        }
                        val frac = tapOffset.x / size.width.coerceAtLeast(1).toFloat()
                        if (settings.edgeTapTurn) {
                            val localY = (tapOffset.y - fit.originY).coerceIn(0f, fit.pageH)
                            when {
                                frac < 0.28f -> {
                                    val delta = if (direction == FfiReadingDirection.RTL) 1 else -1
                                    if (controller.triggerTurn(delta, localY) && settings.soundEnabled) {
                                        onPlayRustle()
                                    }
                                }
                                frac > 0.72f -> {
                                    val delta = if (direction == FfiReadingDirection.RTL) -1 else 1
                                    if (controller.triggerTurn(delta, localY) && settings.soundEnabled) {
                                        onPlayRustle()
                                    }
                                }
                                else -> onCenterTap()
                            }
                        } else {
                            onCenterTap()
                        }
                    }
                )
            }
            .pointerInput(slotIndex, slotCount, isDual, direction, fit, zoomScale) {
                if (zoomScale > 1.05f) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    var dragStarted = false
                    val startX = down.position.x
                    val startY = down.position.y

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (dragStarted) {
                                controller.isDragging = false
                                controller.engine.releaseDrag(fit.pageW, isDual, direction)
                                controller.frameTick++
                            }
                            break
                        }

                        // Yield to pinch zoom when 2+ pointers touch screen
                        if (event.changes.count { it.pressed } >= 2) {
                            if (dragStarted) {
                                controller.cancel()
                            }
                            break
                        }

                        val dx = change.position.x - startX
                        velocityTracker.addPosition(change.uptimeMillis, change.position)

                        if (!dragStarted && abs(dx) > 14f) {
                            val isDraggingLeft = dx < 0f
                            val delta = if (direction == FfiReadingDirection.RTL) {
                                if (isDraggingLeft) -1 else 1
                            } else {
                                if (isDraggingLeft) 1 else -1
                            }
                            val localY = (startY - fit.originY).coerceIn(0f, fit.pageH)
                            val ok = controller.engine.beginDrag(
                                slotIndex = slotIndex.toUInt(),
                                slotCount = slotCount.toUInt(),
                                delta = delta,
                                grabY = localY,
                                pageW = fit.pageW,
                                pageH = fit.pageH,
                                isDual = isDual,
                                direction = direction
                            )
                            if (ok) {
                                dragStarted = true
                                controller.isDragging = true
                                if (settings.haptics) onHapticTick(true)
                            } else {
                                break
                            }
                        }

                        if (dragStarted) {
                            change.consume()
                            val vel = velocityTracker.calculateVelocity()
                            val localTipX = change.position.x - fit.originX
                            val localTipY = change.position.y - fit.originY
                            val crossed = controller.engine.updateDrag(
                                tipX = localTipX,
                                tipY = localTipY,
                                velX = vel.x,
                                velY = vel.y,
                                pageW = fit.pageW,
                                pageH = fit.pageH,
                                isDual = isDual,
                                direction = direction
                            )
                            if (crossed && settings.haptics) {
                                onHapticTick(false)
                            }
                            controller.frameTick++
                        }
                    }
                }
            }
    ) {
        // Trigger recomposition cleanly on every spring/drag frame
        val tick = controller.frameTick
        val curlFrame = if (controller.engine.isBusy()) {
            controller.engine.computeFrame(fit.pageW, fit.pageH, isDual, direction)
        } else {
            null
        }
        val activeDest = if (curlFrame != null) destSlot else null

        val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
        val shadowPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
        val backPaperPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(232, 228, 218) } }
        val path = remember { Path() }
        val matrix = remember { Matrix() }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoomScale
                    scaleY = zoomScale
                    translationX = panOffset.x
                    translationY = panOffset.y
                }
        ) {
            // Read tick so Compose invalidates the Canvas each vsync frame
            if (tick < 0) return@Canvas
            val frameW = if (isDual) fit.pageW * 2f else fit.pageW
            val slot = currentSlot ?: return@Canvas

            drawIntoCanvas { composeCanvas ->
                val nc = composeCanvas.nativeCanvas
                nc.save()
                nc.translate(fit.originX, fit.originY)

                if (curlFrame == null) {
                    drawFullSlot(nc, slot, fit.pageW, fit.pageH, isDual, settings, resolvePage, paint)
                    if (isDual && settings.gutterShadow > 0f) {
                        drawGutterShadow(nc, fit.pageW, fit.pageH, settings.gutterShadow / 100f, shadowPaint)
                    }
                } else {
                    drawCurledFrame(
                        canvas = nc,
                        frame = curlFrame,
                        currentSlot = slot,
                        destSlot = activeDest,
                        pageW = fit.pageW,
                        pageH = fit.pageH,
                        frameW = frameW,
                        isDual = isDual,
                        settings = settings,
                        resolvePage = resolvePage,
                        bitmapPaint = paint,
                        shadowPaint = shadowPaint,
                        backPaperPaint = backPaperPaint,
                        path = path,
                        matrix = matrix
                    )
                }

                // Optional procedural paper grain texture generated by Rust
                if (settings.paperTexture && paperTexture != null && !paperTexture.isRecycled) {
                    val texPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = 42 }
                    val tileW = paperTexture.width
                    val tileH = paperTexture.height
                    var y = 0f
                    while (y < fit.pageH) {
                        var x = 0f
                        while (x < frameW) {
                            nc.drawBitmap(paperTexture, x, y, texPaint)
                            x += tileW
                        }
                        y += tileH
                    }
                }

                // Scoped warmth tint & brightness dimmer directly over page bounds
                if (settings.warmth > 0.01f) {
                    val alpha = (settings.warmth / 100f * 0.28f * 255f).toInt().coerceIn(0, 90)
                    shadowPaint.shader = null
                    shadowPaint.color = android.graphics.Color.argb(alpha, 255, 148, 42)
                    nc.drawRect(0f, 0f, frameW, fit.pageH, shadowPaint)
                }
                if (settings.brightness < 99.5f) {
                    val dimAlpha = ((100f - settings.brightness) / 100f * 0.72f * 255f)
                        .toInt()
                        .coerceIn(0, 200)
                    shadowPaint.shader = null
                    shadowPaint.color = android.graphics.Color.argb(dimAlpha, 0, 0, 0)
                    nc.drawRect(0f, 0f, frameW, fit.pageH, shadowPaint)
                }

                nc.restore()
            }
        }
    }
}

/**
 * Vertical Webtoon continuous scroll reader mode.
 */
@Composable
fun WebtoonReaderView(
    pageCount: Int,
    settings: FfiReaderSettings,
    resolvePage: (Int) -> PageRenderAsset?,
    onVisiblePageChanged: (Int) -> Unit,
    onCenterTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    LaunchedEffect(listState.firstVisibleItemIndex) {
        onVisiblePageChanged(listState.firstVisibleItemIndex)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onCenterTap() })
            }
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            itemsIndexed(List(pageCount) { it }) { _, pageIdx ->
                val asset = resolvePage(pageIdx)
                if (asset != null && !asset.bitmap.isRecycled) {
                    Image(
                        bitmap = asset.bitmap.asImageBitmap(),
                        contentDescription = "Page ${pageIdx + 1}",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                }
            }
        }

        // Scoped display warmth & brightness overlays
        if (settings.warmth > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFFF942A).copy(alpha = (settings.warmth / 100f) * 0.25f))
            )
        }
        if (settings.brightness < 99.5f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = ((100f - settings.brightness) / 100f) * 0.7f))
            )
        }
    }
}

private data class SpreadFit(
    val originX: Float,
    val originY: Float,
    val pageW: Float,
    val pageH: Float
)

private fun drawFullSlot(
    canvas: android.graphics.Canvas,
    slot: FfiSpreadSlot,
    pageW: Float,
    pageH: Float,
    isDual: Boolean,
    settings: FfiReaderSettings,
    resolvePage: (Int) -> PageRenderAsset?,
    paint: Paint
) {
    if (isDual) {
        slot.left?.let { drawPageRef(canvas, it, 0f, 0f, pageW, pageH, settings.autoCrop, resolvePage, paint) }
        slot.right?.let { drawPageRef(canvas, it, pageW, 0f, pageW, pageH, settings.autoCrop, resolvePage, paint) }
    } else {
        slot.left?.let { drawPageRef(canvas, it, 0f, 0f, pageW, pageH, settings.autoCrop, resolvePage, paint) }
    }
}

private fun drawPageRef(
    canvas: android.graphics.Canvas,
    ref: FfiPageRef,
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    autoCrop: Boolean,
    resolvePage: (Int) -> PageRenderAsset?,
    paint: Paint
) {
    val asset = resolvePage(ref.pageIndex.toInt()) ?: return
    val bmp = asset.bitmap
    if (bmp.isRecycled) return

    val bw = bmp.width.toFloat()
    val bh = bmp.height.toFloat()

    // Apply wide-spread half split + optional auto-crop normalized rect
    val baseSrc = when (ref.half) {
        FfiPageHalf.FULL -> RectF(0f, 0f, bw, bh)
        FfiPageHalf.LEFT -> RectF(0f, 0f, bw * 0.5f, bh)
        FfiPageHalf.RIGHT -> RectF(bw * 0.5f, 0f, bw, bh)
    }

    val crop = if (autoCrop && ref.half == FfiPageHalf.FULL) asset.crop else CropBounds.FULL
    val srcRect = Rect(
        (baseSrc.left + baseSrc.width() * crop.x).toInt().coerceIn(0, bmp.width - 1),
        (baseSrc.top + baseSrc.height() * crop.y).toInt().coerceIn(0, bmp.height - 1),
        (baseSrc.left + baseSrc.width() * (crop.x + crop.w)).toInt().coerceIn(1, bmp.width),
        (baseSrc.top + baseSrc.height() * (crop.y + crop.h)).toInt().coerceIn(1, bmp.height)
    )

    val srcAspect = srcRect.width().toFloat() / srcRect.height().coerceAtLeast(1).toFloat()
    val dstAspect = w / h.coerceAtLeast(1f)
    val dstRect = if (srcAspect > dstAspect) {
        val fh = w / srcAspect
        val dy = y + (h - fh) * 0.5f
        RectF(x, dy, x + w, dy + fh)
    } else {
        val fw = h * srcAspect
        val dx = x + (w - fw) * 0.5f
        RectF(dx, y, dx + fw, y + h)
    }

    canvas.drawBitmap(bmp, srcRect, dstRect, paint)
}

private fun drawCurledFrame(
    canvas: android.graphics.Canvas,
    frame: FfiCurlFrame,
    currentSlot: FfiSpreadSlot,
    destSlot: FfiSpreadSlot?,
    pageW: Float,
    pageH: Float,
    frameW: Float,
    isDual: Boolean,
    settings: FfiReaderSettings,
    resolvePage: (Int) -> PageRenderAsset?,
    bitmapPaint: Paint,
    shadowPaint: Paint,
    backPaperPaint: Paint,
    path: Path,
    matrix: Matrix
) {
    // 1. Draw the stationary opposite page in dual-spread mode
    if (isDual) {
        if (frame.isRightTurn) {
            currentSlot.left?.let { drawPageRef(canvas, it, 0f, 0f, pageW, pageH, settings.autoCrop, resolvePage, bitmapPaint) }
        } else {
            currentSlot.right?.let { drawPageRef(canvas, it, pageW, 0f, pageW, pageH, settings.autoCrop, resolvePage, bitmapPaint) }
        }
    }

    // 2. Clip and draw the flat (unturned) portion of the turning page
    if (frame.flatPoly.size >= 3) {
        buildPath(path, frame.flatPoly)
        canvas.save()
        canvas.clipPath(path)
        drawFullSlot(canvas, currentSlot, pageW, pageH, isDual, settings, resolvePage, bitmapPaint)
        canvas.restore()
    }

    // 3. Clip and draw the revealed destination page underneath the crease
    if (frame.revPoly.size >= 3) {
        buildPath(path, frame.revPoly)
        canvas.save()
        canvas.clipPath(path)
        if (destSlot != null) {
            drawFullSlot(canvas, destSlot, pageW, pageH, isDual, settings, resolvePage, bitmapPaint)
        }
        // Crease cast shadow onto revealed page
        val nx = frame.creaseNormal.x
        val ny = frame.creaseNormal.y
        val mx = frame.creaseMid.x
        val my = frame.creaseMid.y
        val shadowLen = (frame.maxFlapDepth * 0.45f).coerceIn(18f, 110f)
        val alpha = (0.48f * (0.4f + 0.6f * frame.env) * 255f).toInt().coerceIn(0, 150)
        shadowPaint.shader = LinearGradient(
            mx, my,
            mx + nx * shadowLen, my + ny * shadowLen,
            android.graphics.Color.argb(alpha, 0, 0, 0),
            android.graphics.Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, frameW, pageH, shadowPaint)
        canvas.restore()
    }

    // 4. Draw folded flap (back of the turning page) with rigid reflection matrix from Rust
    if (frame.flapPoly.size >= 3) {
        buildPath(path, frame.flapPoly)
        canvas.save()
        canvas.clipPath(path)
        canvas.drawPath(path, backPaperPaint)

        // In dual-page mode, project the opposite page of the destination spread onto the flap back
        if (isDual && destSlot != null) {
            val backRef = if (frame.isRightTurn) destSlot.left else destSlot.right
            val backAsset = backRef?.let { resolvePage(it.pageIndex.toInt()) }
            if (backAsset != null && !backAsset.bitmap.isRecycled) {
                val bmp = backAsset.bitmap
                val refOriginX = if (frame.isRightTurn) pageW * 2f else pageW
                val mx = frame.creaseMid.x
                val my = frame.creaseMid.y
                val rx = refOriginX - mx
                val ry = -my

                // Compose reflection * horizontal flip relative to crease line
                val a = -frame.r00
                val b = -frame.r10
                val c = frame.r01
                val d = frame.r11
                val tx = mx + frame.r00 * rx + frame.r01 * ry
                val ty = my + frame.r10 * rx + frame.r11 * ry

                matrix.reset()
                matrix.setValues(
                    floatArrayOf(
                        a * (pageW / bmp.width.coerceAtLeast(1)), c * (pageH / bmp.height.coerceAtLeast(1)), tx,
                        b * (pageW / bmp.width.coerceAtLeast(1)), d * (pageH / bmp.height.coerceAtLeast(1)), ty,
                        0f, 0f, 1f
                    )
                )
                canvas.drawBitmap(bmp, matrix, bitmapPaint)
            }
        }

        // Paper highlight & curl shading gradient along fold normal
        val nx = frame.creaseNormal.x
        val ny = frame.creaseNormal.y
        val mx = frame.creaseMid.x
        val my = frame.creaseMid.y
        val depth = frame.maxFlapDepth.coerceAtLeast(24f)
        shadowPaint.shader = LinearGradient(
            mx, my,
            mx - nx * depth, my - ny * depth,
            intArrayOf(
                android.graphics.Color.argb(65, 0, 0, 0),
                android.graphics.Color.argb(42, 255, 255, 255),
                android.graphics.Color.argb(28, 0, 0, 0)
            ),
            floatArrayOf(0f, 0.25f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(path, shadowPaint)
        canvas.restore()
    }

    // 5. Center spine gutter shadow in dual mode
    if (isDual && settings.gutterShadow > 0f) {
        drawGutterShadow(canvas, pageW, pageH, settings.gutterShadow / 100f, shadowPaint)
    }
}

private fun drawGutterShadow(
    canvas: android.graphics.Canvas,
    spineX: Float,
    pageH: Float,
    intensity: Float,
    paint: Paint
) {
    val halfW = (spineX * 0.09f).coerceIn(14f, 46f)
    val a = (intensity * 0.45f * 255f).toInt().coerceIn(0, 140)
    paint.shader = LinearGradient(
        spineX - halfW, 0f,
        spineX + halfW, 0f,
        intArrayOf(
            android.graphics.Color.TRANSPARENT,
            android.graphics.Color.argb(a, 0, 0, 0),
            android.graphics.Color.TRANSPARENT
        ),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP
    )
    canvas.drawRect(spineX - halfW, 0f, spineX + halfW, pageH, paint)
}

private fun buildPath(path: Path, points: List<FfiPoint2D>) {
    path.reset()
    val first = points[0]
    path.moveTo(first.x, first.y)
    for (i in 1 until points.size) {
        path.lineTo(points[i].x, points[i].y)
    }
    path.close()
}
