package com.comicfold.reader.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Galaxy Z Fold-inspired 3D page-turn container supporting single-page
 * (phone) and dual-page spread (unfolded / tablet) layouts with dynamic
 * hinge shadow and perspective rotation.
 */
@Composable
fun FoldPageTurnView(
    leftBitmap: Bitmap?,
    rightBitmap: Bitmap?,
    isDualPane: Boolean,
    isLoading: Boolean,
    onNextPage: () -> Unit,
    onPrevPage: () -> Unit,
    onCenterTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }

    val animatedProgress by animateFloatAsState(
        targetValue = (dragOffsetPx / 420f).coerceIn(-1f, 1f),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "fold_turn_progress"
    )

    val turnAngle = animatedProgress * 55f
    val shadowAlpha = (abs(animatedProgress) * 0.55f).coerceIn(0f, 0.55f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0A0C10))
            .pointerInput(isDualPane) {
                detectTapGestures { offset ->
                    val fraction = offset.x / size.width.toFloat()
                    when {
                        fraction < 0.28f -> onPrevPage()
                        fraction > 0.72f -> onNextPage()
                        else -> onCenterTap()
                    }
                }
            }
            .pointerInput(isDualPane) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        when {
                            dragOffsetPx < -120f -> onNextPage()
                            dragOffsetPx > 120f -> onPrevPage()
                        }
                        dragOffsetPx = 0f
                    },
                    onDragCancel = { dragOffsetPx = 0f },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        dragOffsetPx = (dragOffsetPx + dragAmount).coerceIn(-460f, 460f)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        if (isDualPane) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        cameraDistance = 18f * density
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left page of the foldable spread
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(1f, 0.5f)
                            rotationY = if (animatedProgress > 0f) turnAngle else 0f
                            cameraDistance = 18f * density
                        }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.28f)),
                                    startX = size.width * 0.85f,
                                    endX = size.width
                                )
                            )
                            if (animatedProgress > 0f) {
                                drawRect(Color.Black.copy(alpha = shadowAlpha))
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ComicPageBitmap(leftBitmap, isLoading)
                }

                // Subtle physical hinge seam
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(Color.Black.copy(alpha = 0.8f))
                )

                // Right page of the foldable spread
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            rotationY = if (animatedProgress < 0f) turnAngle else 0f
                            cameraDistance = 18f * density
                        }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(Color.Black.copy(alpha = 0.28f), Color.Transparent),
                                    startX = 0f,
                                    endX = size.width * 0.15f
                                )
                            )
                            if (animatedProgress < 0f) {
                                drawRect(Color.Black.copy(alpha = shadowAlpha))
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ComicPageBitmap(rightBitmap, isLoading = false)
                }
            }
        } else {
            // Single-page portrait/cover-screen fold turn
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = if (animatedProgress < 0f) {
                            TransformOrigin(0f, 0.5f)
                        } else {
                            TransformOrigin(1f, 0.5f)
                        }
                        rotationY = turnAngle * 0.75f
                        cameraDistance = 16f * density
                    }
                    .drawWithContent {
                        drawContent()
                        if (shadowAlpha > 0.01f) {
                            drawRect(Color.Black.copy(alpha = shadowAlpha * 0.7f))
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                ComicPageBitmap(leftBitmap, isLoading)
            }
        }
    }
}

@Composable
private fun ComicPageBitmap(bitmap: Bitmap?, isLoading: Boolean) {
    when {
        bitmap != null && !bitmap.isRecycled -> {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Comic page",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
        isLoading -> {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
        else -> {
            Text(
                text = "End of issue",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
