package com.comicfold.reader.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.comicfold.reader.data.ComicBook
import com.comicfold.reader.data.ComicRepository
import com.comicfold.reader.ui.components.FoldPageTurnView
import kotlin.math.roundToInt

@Composable
fun ReaderScreen(
    book: ComicBook,
    repository: ComicRepository,
    autoDualPane: Boolean,
    onBack: () -> Unit
) {
    var currentPage by remember(book.id) { mutableIntStateOf(0) }
    var isDualPane by remember(autoDualPane) { mutableStateOf(autoDualPane) }
    var showChrome by remember { mutableStateOf(true) }
    var leftBitmap by remember(book.id) { mutableStateOf<Bitmap?>(null) }
    var rightBitmap by remember(book.id) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(book.id, currentPage, isDualPane) {
        isLoading = true
        leftBitmap = repository.loadPage(book, currentPage)
        rightBitmap = if (isDualPane) repository.loadPage(book, currentPage + 1) else null
        isLoading = false
        // Prefetch next spread into LruCache for instant fold turns
        val nextIdx = if (isDualPane) currentPage + 2 else currentPage + 1
        repository.loadPage(book, nextIdx)
    }

    val step = if (isDualPane) 2 else 1

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        FoldPageTurnView(
            leftBitmap = leftBitmap,
            rightBitmap = rightBitmap,
            isDualPane = isDualPane,
            isLoading = isLoading,
            onNextPage = {
                if (currentPage + step < book.pageCount) {
                    currentPage += step
                }
            },
            onPrevPage = {
                currentPage = (currentPage - step).coerceAtLeast(0)
            },
            onCenterTap = { showChrome = !showChrome }
        )

        // Top HUD overlay
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = Color(0xCC111318),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = book.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = if (isDualPane) "Dual-page spread" else "Single page",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = { isDualPane = !isDualPane }) {
                        Icon(
                            imageVector = if (isDualPane) Icons.Rounded.AutoStories else Icons.Rounded.Description,
                            contentDescription = "Toggle dual-page mode",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Bottom page scrubber HUD
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                color = Color(0xCC111318),
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val label = if (isDualPane && currentPage + 1 < book.pageCount) {
                            "Pages ${currentPage + 1}-${currentPage + 2} of ${book.pageCount}"
                        } else {
                            "Page ${currentPage + 1} of ${book.pageCount}"
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Tap edges or swipe",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = currentPage.toFloat(),
                        onValueChange = { currentPage = it.roundToInt().coerceIn(0, (book.pageCount - 1).coerceAtLeast(0)) },
                        valueRange = 0f..(book.pageCount - 1).coerceAtLeast(0).toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }
        }
    }
}
