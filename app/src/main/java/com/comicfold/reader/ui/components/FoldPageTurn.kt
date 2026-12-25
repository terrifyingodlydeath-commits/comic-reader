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
    var lastStepDelta by mutableIntStateOf(1)

    fun triggerTurn(delta: Int, grabY: Float? = null): Boolean {
        if (engine.isBusy()) return false
        lastStepDelta = if (delta >= 0) 1 else -1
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
                                controller.lastStepDelta = if (delta >= 0) 1 else -1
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

                // Subtle dark page frame backing matching v2.1 #101014
                shadowPaint.shader = null
                shadowPaint.color = android.graphics.Color.rgb(16, 16, 20)
                nc.drawRect(0f, 0f, frameW, fit.pageH, shadowPaint)

                if (curlFrame == null) {
                    drawFullSlot(nc, slot, fit.pageW, fit.pageH, isDual, settings, resolvePage, paint)
                    if (isDual && settings.gutterShadow > 0f) {
                        drawGutterShadow(nc, frameW, fit.pageH, settings.gutterShadow / 100f, shadowPaint)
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
                        stepDelta = controller.lastStepDelta,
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
    stepDelta: Int,
    settings: FfiReaderSettings,
    resolvePage: (Int) -> PageRenderAsset?,
    bitmapPaint: Paint,
    shadowPaint: Paint,
    backPaperPaint: Paint,
    path: Path,
    matrix: Matrix
) {
    val nx = frame.creaseNormal.x
    val ny = frame.creaseNormal.y
    val mx = frame.creaseMid.x
    val my = frame.creaseMid.y
    val progress = frame.progress.coerceIn(0f, 1f)
    val env = frame.env.coerceIn(0f, 1f)
    val maxDepth = frame.maxFlapDepth
    val blurOx = if (frame.hasMotionBlur) frame.blurOx else 0f
    val blurOy = if (frame.hasMotionBlur) frame.blurOy else 0f

    if (isDual) {
        val isRight = frame.isRightTurn
        val pageOriginX = if (isRight) pageW else 0f
        val curRef = if (isRight) currentSlot.right else currentSlot.left
        val underRef = if (isRight) destSlot?.right else destSlot?.left
        val backRef = if (isRight) destSlot?.left else destSlot?.right

        // 0. Draw stationary opposite page in dual-spread mode
        if (isRight) {
            currentSlot.left?.let { drawPageRef(canvas, it, 0f, 0f, pageW, pageH, settings.autoCrop, resolvePage, bitmapPaint) }
        } else {
            currentSlot.right?.let { drawPageRef(canvas, it, pageW, 0f, pageW, pageH, settings.autoCrop, resolvePage, bitmapPaint) }
        }

        // 1. Revealed underlying page in revPoly + cast shadow from crease
        if (frame.revPoly.size >= 3) {
            buildPath(path, frame.revPoly)
            canvas.save()
            canvas.clipPath(path)
            underRef?.let { drawPageRef(canvas, it, pageOriginX, 0f, pageW, pageH, settings.autoCrop, resolvePage, bitmapPaint) }
            val shW = (pageW * 0.24f * (1f - progress * 0.45f)).coerceAtLeast(18f)
            val shAlpha = (0.48f * kotlin.math.sin(progress * Math.PI.toFloat() * 0.92f) * 255f)
                .toInt().coerceIn(0, 160)
            shadowPaint.shader = LinearGradient(
                mx, my,
                mx + nx * shW, my + ny * shW,
                android.graphics.Color.argb(shAlpha, 0, 0, 0),
                android.graphics.Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, frameW, pageH, shadowPaint)
            canvas.restore()
        }

        // 2. Remaining flat portion of turning page in flatPoly + crease shading
        if (frame.flatPoly.size >= 3) {
            buildPath(path, frame.flatPoly)
            canvas.save()
            canvas.clipPath(path)
            curRef?.let { drawPageRef(canvas, it, pageOriginX, 0f, pageW, pageH, settings.autoCrop, resolvePage, bitmapPaint) }
            val curlShW = (pageW * 0.14f).coerceAtLeast(14f)
            val darkA = (0.18f * env * 255f).toInt().coerceIn(0, 80)
            val hiA = (0.14f * env * 255f).toInt().coerceIn(0, 60)
            shadowPaint.shader = LinearGradient(
                mx - nx * curlShW, my - ny * curlShW,
                mx, my,
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.argb(darkA, 0, 0, 0),
                    android.graphics.Color.argb(hiA, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, frameW, pageH, shadowPaint)
            canvas.restore()
        }

        // 3. Spine gutter shadow BENEATH the flying flap (fixes hinge shadow over page turn)
        if (settings.gutterShadow > 0f) {
            drawGutterShadow(canvas, frameW, pageH, (settings.gutterShadow / 100f) * 0.9f, shadowPaint)
        }

        // 4. Folded back-of-page flap (exact rigid 2D transform, zero mirroring)
        if (frame.flapPoly.size >= 3 && maxDepth > 0.5f) {
            buildPath(path, frame.flapPoly)

            // Two-layer soft cast shadow underneath the lifted flap
            val castDist = (pageW * 0.16f * env).coerceAtLeast(14f)
            shadowPaint.shader = null
            drawFlapCastShadow(canvas, path, -nx * castDist * 0.72f, -ny * castDist * 0.72f, 0.14f * env, shadowPaint)
            drawFlapCastShadow(canvas, path, -nx * castDist * 0.28f, -ny * castDist * 0.28f, 0.22f * env, shadowPaint)

            val refOriginX = if (isRight) pageW * 2f else pageW
            val a = -frame.r00
            val b = -frame.r10
            val c = frame.r01
            val d = frame.r11
            val e = mx + frame.r00 * (refOriginX - mx) + frame.r01 * (0f - my)
            val f = my + frame.r10 * (refOriginX - mx) + frame.r11 * (0f - my)
            matrix.reset()
            matrix.setValues(floatArrayOf(a, c, e, b, d, f, 0f, 0f, 1f))

            fun drawDualFlapPass(ox: Float, oy: Float, passAlpha: Float, withLighting: Boolean) {
                canvas.save()
                if (ox != 0f || oy != 0f) canvas.translate(ox, oy)
                canvas.clipPath(path)
                val layerNeeded = passAlpha < 0.999f
                val saveId = if (layerNeeded) {
                    canvas.saveLayerAlpha(0f, 0f, frameW, pageH, (passAlpha * 255f).toInt().coerceIn(0, 255))
                } else -1

                backPaperPaint.color = android.graphics.Color.rgb(232, 228, 218)
                canvas.drawPath(path, backPaperPaint)

                if (backRef != null) {
                    canvas.save()
                    canvas.concat(matrix)
                    drawPageRef(canvas, backRef, 0f, 0f, pageW, pageH, settings.autoCrop, resolvePage, bitmapPaint)
                    canvas.restore()
                }

                if (withLighting) {
                    val rollW = maxDepth.coerceAtMost((pageW * 0.3f).coerceAtLeast(24f))
                    shadowPaint.shader = LinearGradient(
                        mx - nx * rollW, my - ny * rollW,
                        mx, my,
                        intArrayOf(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.argb((0.18f * env * 255f).toInt().coerceIn(0, 80), 255, 255, 255),
                            android.graphics.Color.argb((0.16f * env * 255f).toInt().coerceIn(0, 80), 0, 0, 0),
                            android.graphics.Color.argb((0.34f * env * 255f).toInt().coerceIn(0, 120), 0, 0, 0)
                        ),
                        floatArrayOf(0f, 0.55f, 0.84f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(-frameW, -pageH, frameW * 2f, pageH * 2f, shadowPaint)
                }

                if (saveId >= 0) canvas.restoreToCount(saveId)
                canvas.restore()
            }

            if (frame.hasMotionBlur) {
                drawDualFlapPass(-blurOx * 0.9f, -blurOy * 0.9f, 0.08f, false)
                drawDualFlapPass(-blurOx * 0.45f, -blurOy * 0.45f, 0.15f, false)
            }
            drawDualFlapPass(0f, 0f, 1f, true)

            // Crisp paper-edge highlight along flap edges
            shadowPaint.shader = null
            shadowPaint.style = Paint.Style.STROKE
            shadowPaint.strokeWidth = 1.25f
            shadowPaint.color = android.graphics.Color.argb((0.32f * env * 255f).toInt().coerceIn(0, 120), 255, 255, 255)
            canvas.drawPath(path, shadowPaint)
            shadowPaint.style = Paint.Style.FILL
        }
    } else {
        // Single-page mode: arbitrary-angle peel + warm reverse paper + mirrored ink bleed-through
        val forward = stepDelta > 0
        val turningRef = if (forward) currentSlot.left else destSlot?.left
        val underRef = if (forward) destSlot?.left else currentSlot.left

        if (frame.revPoly.size >= 3) {
            buildPath(path, frame.revPoly)
            canvas.save()
            canvas.clipPath(path)
            underRef?.let { drawPageRef(canvas, it, 0f, 0f, pageW, pageH, settings.autoCrop, resolvePage, bitmapPaint) }
            val shW = (pageW * 0.26f * (1f - progress * 0.4f)).coerceAtLeast(20f)
            val shAlpha = (0.5f * kotlin.math.sin(progress * Math.PI.toFloat() * 0.9f) * 255f)
                .toInt().coerceIn(0, 160)
            shadowPaint.shader = LinearGradient(
                mx, my,
                mx + nx * shW, my + ny * shW,
                android.graphics.Color.argb(shAlpha, 0, 0, 0),
                android.graphics.Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, pageW, pageH, shadowPaint)
            canvas.restore()
        }

        if (frame.flatPoly.size >= 3) {
            buildPath(path, frame.flatPoly)
            canvas.save()
            canvas.clipPath(path)
            turningRef?.let { drawPageRef(canvas, it, 0f, 0f, pageW, pageH, settings.autoCrop, resolvePage, bitmapPaint) }
            canvas.restore()
        }

        if (frame.flapPoly.size >= 3 && maxDepth > 0.5f) {
            buildPath(path, frame.flapPoly)

            val castDist = (pageW * 0.16f * env).coerceAtLeast(14f)
            shadowPaint.shader = null
            drawFlapCastShadow(canvas, path, -nx * castDist * 0.72f, -ny * castDist * 0.72f, 0.14f * env, shadowPaint)
            drawFlapCastShadow(canvas, path, -nx * castDist * 0.28f, -ny * castDist * 0.28f, 0.22f * env, shadowPaint)

            // Reflection transform for mirrored ink bleed-through
            val te = mx - frame.r00 * mx - frame.r01 * my
            val tf = my - frame.r10 * mx - frame.r11 * my
            matrix.reset()
            matrix.setValues(floatArrayOf(frame.r00, frame.r01, te, frame.r10, frame.r11, tf, 0f, 0f, 1f))

            fun renderSingleFlapPass(ox: Float, oy: Float, passAlpha: Float, withLighting: Boolean) {
                canvas.save()
                if (ox != 0f || oy != 0f) canvas.translate(ox, oy)
                canvas.clipPath(path)
                val saveId = if (passAlpha < 0.999f) {
                    canvas.saveLayerAlpha(0f, 0f, pageW, pageH, (passAlpha * 255f).toInt().coerceIn(0, 255))
                } else -1

                // Warm paper gradient (#e6dfd1 -> #f0ebe0 -> #ccc3b2)
                shadowPaint.shader = LinearGradient(
                    mx - nx * maxDepth, my - ny * maxDepth,
                    mx, my,
                    intArrayOf(
                        android.graphics.Color.rgb(0xE6, 0xDF, 0xD1),
                        android.graphics.Color.rgb(0xF0, 0xEB, 0xE0),
                        android.graphics.Color.rgb(0xCC, 0xC3, 0xB2)
                    ),
                    floatArrayOf(0f, 0.65f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(-pageW, -pageH, pageW * 2f, pageH * 2f, shadowPaint)

                // Mirrored ink bleed-through (16% alpha)
                if (turningRef != null) {
                    val bleedSave = canvas.saveLayerAlpha(0f, 0f, pageW, pageH, (0.16f * 255f).toInt())
                    canvas.concat(matrix)
                    drawPageRef(canvas, turningRef, 0f, 0f, pageW, pageH, settings.autoCrop, resolvePage, bitmapPaint)
                    canvas.restoreToCount(bleedSave)
                }

                if (withLighting) {
                    val rollW = maxDepth.coerceAtMost((pageW * 0.26f).coerceAtLeast(22f))
                    shadowPaint.shader = LinearGradient(
                        mx - nx * rollW, my - ny * rollW,
                        mx, my,
                        intArrayOf(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.argb((0.28f * env * 255f).toInt().coerceIn(0, 100), 255, 255, 255),
                            android.graphics.Color.argb((0.25f * env * 255f).toInt().coerceIn(0, 100), 0, 0, 0)
                        ),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(-pageW, -pageH, pageW * 2f, pageH * 2f, shadowPaint)
                }

                if (saveId >= 0) canvas.restoreToCount(saveId)
                canvas.restore()
            }

            if (frame.hasMotionBlur) {
                renderSingleFlapPass(-blurOx * 0.85f, -blurOy * 0.85f, 0.12f, false)
                renderSingleFlapPass(-blurOx * 0.4f, -blurOy * 0.4f, 0.22f, false)
            }
            renderSingleFlapPass(0f, 0f, 1f, true)

            shadowPaint.shader = null
            shadowPaint.style = Paint.Style.STROKE
            shadowPaint.strokeWidth = 1.25f
            shadowPaint.color = android.graphics.Color.argb((0.36f * env * 255f).toInt().coerceIn(0, 130), 255, 255, 255)
            canvas.drawPath(path, shadowPaint)
            shadowPaint.style = Paint.Style.FILL
        }
    }
}

private fun drawFlapCastShadow(
    canvas: android.graphics.Canvas,
    path: Path,
    dx: Float,
    dy: Float,
    alpha: Float,
    paint: Paint
) {
    val a = (alpha * 255f).toInt().coerceIn(0, 120)
    if (a <= 0) return
    canvas.save()
    canvas.translate(dx, dy)
    paint.color = android.graphics.Color.argb(a, 0, 0, 0)
    canvas.drawPath(path, paint)
    canvas.restore()
}

private fun drawGutterShadow(
    canvas: android.graphics.Canvas,
    frameW: Float,
    frameH: Float,
    strength: Float,
    paint: Paint
) {
    if (strength <= 0f) return
    val spineX = frameW * 0.5f
    val span = (frameW * 0.055f).coerceAtLeast(18f)

    // Left page crease shadow
    paint.shader = LinearGradient(
        spineX - span, 0f,
        spineX, 0f,
        intArrayOf(
            android.graphics.Color.TRANSPARENT,
            android.graphics.Color.argb((0.16f * strength * 255f).toInt().coerceIn(0, 255), 0, 0, 0),
            android.graphics.Color.argb((0.46f * strength * 255f).toInt().coerceIn(0, 255), 0, 0, 0)
        ),
        floatArrayOf(0f, 0.75f, 1f),
        Shader.TileMode.CLAMP
    )
    canvas.drawRect(spineX - span, 0f, spineX, frameH, paint)

    // Right page crease shadow with subtle spine specular highlight
    paint.shader = LinearGradient(
        spineX, 0f,
        spineX + span, 0f,
        intArrayOf(
            android.graphics.Color.argb((0.42f * strength * 255f).toInt().coerceIn(0, 255), 0, 0, 0),
            android.graphics.Color.argb((0.06f * strength * 255f).toInt().coerceIn(0, 255), 255, 255, 255),
            android.graphics.Color.argb((0.08f * strength * 255f).toInt().coerceIn(0, 255), 0, 0, 0),
            android.graphics.Color.TRANSPARENT
        ),
        floatArrayOf(0f, 0.22f, 0.38f, 1f),
        Shader.TileMode.CLAMP
    )
    canvas.drawRect(spineX, 0f, spineX + span, frameH, paint)

    // Crisp 1px spine hairline
    paint.shader = null
    paint.color = android.graphics.Color.argb((0.38f * strength * 255f).toInt().coerceIn(0, 255), 0, 0, 0)
    canvas.drawRect(spineX - 0.5f, 0f, spineX + 0.5f, frameH, paint)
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
