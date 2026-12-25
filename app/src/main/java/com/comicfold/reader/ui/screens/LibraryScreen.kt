package com.comicfold.reader.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.comicfold.reader.data.toComposeColor
import com.comicfold.reader.ui.theme.AccentInk
import com.comicfold.reader.ui.theme.DangerRed
import com.comicfold.reader.ui.theme.EasePill
import com.comicfold.reader.ui.theme.EaseSpring
import com.comicfold.reader.ui.theme.GlassStrong
import com.comicfold.reader.ui.theme.OledBg
import com.comicfold.reader.ui.theme.RadiusLg
import com.comicfold.reader.ui.theme.RadiusMd
import com.comicfold.reader.ui.theme.RadiusPill
import com.comicfold.reader.ui.theme.RadiusSm
import com.comicfold.reader.ui.theme.StatusDone
import com.comicfold.reader.ui.theme.SurfaceBorder
import com.comicfold.reader.ui.theme.SurfaceBorderStrong
import com.comicfold.reader.ui.theme.SurfaceDark
import com.comicfold.reader.ui.theme.SurfaceElevated
import com.comicfold.reader.ui.theme.SurfaceHover
import com.comicfold.reader.ui.theme.TextDim
import com.comicfold.reader.ui.theme.TextMuted
import com.comicfold.reader.ui.theme.TextPrimary
import uniffi.foldcomic_ffi.FfiBookmark
import uniffi.foldcomic_ffi.FfiComicStatus
import uniffi.foldcomic_ffi.FfiHistoryEntry
import uniffi.foldcomic_ffi.FfiLibraryFilter
import uniffi.foldcomic_ffi.FfiReadingStats
import uniffi.foldcomic_ffi.FfiSortMode
import uniffi.foldcomic_ffi.ffiFormatDuration
import uniffi.foldcomic_ffi.ffiRelativeTime
import uniffi.foldcomic_ffi.ffiSampleId

enum class HomeTab(val label: String, val icon: ImageVector) {
    LIBRARY("Library", Icons.Rounded.MenuBook),
    SAVED("Saved", Icons.Rounded.Bookmark),
    STATS("Stats", Icons.Rounded.QueryStats)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    history: List<FfiHistoryEntry>,
    allHistory: List<FfiHistoryEntry>,
    bookmarks: List<FfiBookmark>,
    readLaterIds: Set<String>,
    stats: FfiReadingStats,
    filter: FfiLibraryFilter,
    sort: FfiSortMode,
    searchQuery: String,
    sampleCover: Bitmap?,
    errorMessage: String?,
    onDismissError: () -> Unit,
    onFilterChange: (FfiLibraryFilter) -> Unit,
    onSortCycle: () -> Unit,
    onSearchChange: (String) -> Unit,
    onOpenComic: (FfiHistoryEntry, Int?) -> Unit,
    onPickFiles: () -> Unit,
    onToggleReadLater: (String) -> Unit,
    onToggleCoverOffset: (String) -> Unit,
    onRemoveComic: (FfiHistoryEntry) -> Unit,
    onResetStats: () -> Unit
) {
    var activeTab by remember { mutableStateOf(HomeTab.LIBRARY) }
    var searchOpen by remember { mutableStateOf(false) }
    var savedShowBookmarks by remember { mutableStateOf(true) }
    var actionTarget by remember { mutableStateOf<FfiHistoryEntry?>(null) }
    var confirmResetStats by remember { mutableStateOf(false) }
    val sampleId = remember { ffiSampleId() }
    val accent by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.primary,
        animationSpec = tween(260, easing = EaseSpring),
        label = "libraryAccent"
    )
    val savedBadgeCount = bookmarks.size + readLaterIds.size

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(OledBg)
    ) {
        // Directional animated page container matching v2.1 pageEnterFromRight/Left
        AnimatedContent(
            targetState = activeTab,
            transitionSpec = {
                val forward = targetState.ordinal >= initialState.ordinal
                val offsetX = if (forward) 48 else -48
                (slideInHorizontally(tween(260, easing = EaseSpring)) { offsetX } +
                    fadeIn(tween(220, easing = EaseSpring))) togetherWith
                    (slideOutHorizontally(tween(190, easing = EaseSpring)) { -offsetX / 2 } +
                        fadeOut(tween(150)))
            },
            label = "homeTabTransition",
            modifier = Modifier.fillMaxSize()
        ) { tab ->
            when (tab) {
                HomeTab.LIBRARY -> {
                    val heroEntry = remember(allHistory, filter, searchQuery) {
                        if (filter == FfiLibraryFilter.ALL && searchQuery.isBlank()) {
                            allHistory.firstOrNull { it.openedOnce && it.status == FfiComicStatus.READING }
                                ?: allHistory.firstOrNull()
                        } else {
                            null
                        }
                    }

                    LibraryTabContent(
                        history = history,
                        heroEntry = heroEntry,
                        sampleId = sampleId,
                        sampleCover = sampleCover,
                        readLaterIds = readLaterIds,
                        filter = filter,
                        sort = sort,
                        searchOpen = searchOpen,
                        searchQuery = searchQuery,
                        accent = accent,
                        onToggleSearch = {
                            searchOpen = !searchOpen
                            if (!searchOpen) onSearchChange("")
                        },
                        onSearchChange = onSearchChange,
                        onFilterChange = onFilterChange,
                        onSortCycle = onSortCycle,
                        onOpenComic = onOpenComic,
                        onMore = { actionTarget = it }
                    )
                }

                HomeTab.SAVED -> {
                    SavedTabContent(
                        allHistory = allHistory,
                        bookmarks = bookmarks,
                        readLaterIds = readLaterIds,
                        sampleId = sampleId,
                        sampleCover = sampleCover,
                        showBookmarks = savedShowBookmarks,
                        accent = accent,
                        onSelectSubTab = { savedShowBookmarks = it },
                        onOpenComic = onOpenComic,
                        onMore = { actionTarget = it }
                    )
                }

                HomeTab.STATS -> {
                    StatsTabContent(
                        stats = stats,
                        allHistory = allHistory,
                        sampleId = sampleId,
                        sampleCover = sampleCover,
                        accent = accent,
                        onOpenComic = onOpenComic,
                        onRequestReset = { confirmResetStats = true }
                    )
                }
            }
        }

        // Floating toast error banner matching v2.1 #toastStack
        AnimatedVisibility(
            visible = errorMessage != null,
            enter = fadeIn(tween(200)) + slideInVertically(tween(240, easing = EaseSpring)) { -it / 2 },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 60.dp, start = 18.dp, end = 18.dp)
        ) {
            errorMessage?.let { msg ->
                Surface(
                    color = Color(0xEC221315),
                    shape = RoundedCornerShape(RadiusPill),
                    modifier = Modifier
                        .shadow(16.dp, RoundedCornerShape(RadiusPill))
                        .border(1.dp, DangerRed.copy(alpha = 0.6f), RoundedCornerShape(RadiusPill))
                        .clip(RoundedCornerShape(RadiusPill))
                        .clickable(onClick = onDismissError)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = msg,
                            color = Color(0xFFFFB4AE),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = Color(0xFFFFB4AE),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // Extended floating + Import FAB matching v2.1 #fabImportBtn
        AnimatedVisibility(
            visible = activeTab == HomeTab.LIBRARY,
            enter = fadeIn(tween(200)) + scaleIn(tween(240, easing = EaseSpring), initialScale = 0.76f),
            exit = fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 0.76f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 78.dp)
        ) {
            val fabInteraction = remember { MutableInteractionSource() }
            val pressed by fabInteraction.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed) 0.94f else 1f,
                animationSpec = tween(140, easing = EaseSpring),
                label = "fabScale"
            )
            Surface(
                color = accent,
                shape = RoundedCornerShape(RadiusPill),
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .shadow(
                        elevation = 14.dp,
                        shape = RoundedCornerShape(RadiusPill),
                        ambientColor = accent,
                        spotColor = accent
                    )
                    .clip(RoundedCornerShape(RadiusPill))
                    .clickable(
                        interactionSource = fabInteraction,
                        indication = null,
                        onClick = onPickFiles
                    )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Import comic",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Import",
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Centered floating glass pill dock with sliding indicator (#bottomDock)
        FloatingGlassDock(
            activeTab = activeTab,
            savedBadge = savedBadgeCount,
            accent = accent,
            onSelectTab = { activeTab = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp)
        )
    }

    // Cover action sheet matching v2.1 #coverActionSheet
    actionTarget?.let { target ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { actionTarget = null },
            sheetState = sheetState,
            containerColor = SurfaceElevated,
            contentColor = TextPrimary,
            shape = RoundedCornerShape(topStart = RadiusLg, topEnd = RadiusLg)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 16.dp)
                ) {
                    CoverThumbnail(
                        entry = target,
                        coverBitmap = if (target.id == sampleId) sampleCover else null,
                        modifier = Modifier
                            .width(46.dp)
                            .aspectRatio(0.67f)
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = target.title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = TextPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${target.format.name} · ${target.pageCount} pages",
                            fontSize = 12.sp,
                            color = TextMuted
                        )
                    }
                }

                SheetActionRow(
                    icon = if (target.id in readLaterIds) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                    label = if (target.id in readLaterIds) "Remove from Read Later" else "Add to Read Later",
                    onClick = {
                        onToggleReadLater(target.id)
                        actionTarget = null
                    }
                )
                SheetActionRow(
                    icon = Icons.Rounded.AutoStories,
                    label = "Dual-page cover offset (+1): ${if (target.coverOffset) "ON" else "OFF"}",
                    onClick = {
                        onToggleCoverOffset(target.id)
                        actionTarget = null
                    }
                )
                if (target.id != sampleId) {
                    SheetActionRow(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "Remove from library",
                        tint = DangerRed,
                        onClick = {
                            onRemoveComic(target)
                            actionTarget = null
                        }
                    )
                }
                Spacer(modifier = Modifier.height(18.dp))
            }
        }
    }

    if (confirmResetStats) {
        AlertDialog(
            onDismissRequest = { confirmResetStats = false },
            containerColor = SurfaceElevated,
            title = { Text("Reset Stats?", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("Clears your streak, reading time, and pages turned.", color = TextMuted) },
            confirmButton = {
                TextButton(onClick = {
                    onResetStats()
                    confirmResetStats = false
                }) {
                    Text("Reset", color = DangerRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetStats = false }) {
                    Text("Cancel", color = TextMuted)
                }
            }
        )
    }
}

@Composable
private fun LibraryTabContent(
    history: List<FfiHistoryEntry>,
    heroEntry: FfiHistoryEntry?,
    sampleId: String,
    sampleCover: Bitmap?,
    readLaterIds: Set<String>,
    filter: FfiLibraryFilter,
    sort: FfiSortMode,
    searchOpen: Boolean,
    searchQuery: String,
    accent: Color,
    onToggleSearch: () -> Unit,
    onSearchChange: (String) -> Unit,
    onFilterChange: (FfiLibraryFilter) -> Unit,
    onSortCycle: () -> Unit,
    onOpenComic: (FfiHistoryEntry, Int?) -> Unit,
    onMore: (FfiHistoryEntry) -> Unit
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 148.dp),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = 10.dp,
            bottom = 140.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Top header with folded-book brand mark + search button
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FoldComicBrandMark(accent = accent, modifier = Modifier.size(24.dp))
                    Text(
                        text = "FOLDCOMIC",
                        color = TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 2.2.sp,
                        fontSize = 16.sp
                    )
                }
                Surface(
                    color = if (searchOpen) accent.copy(alpha = 0.2f) else SurfaceElevated,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(38.dp)
                        .border(
                            1.dp,
                            if (searchOpen) accent.copy(alpha = 0.5f) else SurfaceBorder,
                            CircleShape
                        )
                        .clip(CircleShape)
                        .clickable(onClick = onToggleSearch)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = "Search library",
                            tint = if (searchOpen) accent else TextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Collapsible search input
        item(span = { GridItemSpan(maxLineSpan) }) {
            AnimatedVisibility(
                visible = searchOpen,
                enter = expandVertically(tween(220, easing = EaseSpring)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = { Text("Search comics & manga...", color = TextDim, fontSize = 13.5.sp) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(17.dp)
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear",
                                    tint = TextMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(RadiusPill),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = SurfaceElevated,
                        unfocusedContainerColor = SurfaceDark,
                        focusedBorderColor = accent.copy(alpha = 0.7f),
                        unfocusedBorderColor = SurfaceBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    )
                )
            }
        }

        // Filter chips + Sort pill
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    val filters = listOf(
                        FfiLibraryFilter.ALL to "All",
                        FfiLibraryFilter.READING to "Reading",
                        FfiLibraryFilter.UNREAD to "Unread",
                        FfiLibraryFilter.DONE to "Done"
                    )
                    items(filters) { (mode, label) ->
                        val selected = filter == mode
                        Surface(
                            shape = RoundedCornerShape(RadiusPill),
                            color = if (selected) accent else SurfaceElevated,
                            modifier = Modifier
                                .border(
                                    1.dp,
                                    if (selected) accent else SurfaceBorder,
                                    RoundedCornerShape(RadiusPill)
                                )
                                .clip(RoundedCornerShape(RadiusPill))
                                .clickable { onFilterChange(mode) }
                        ) {
                            Text(
                                text = label,
                                color = if (selected) Color.White else TextMuted,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                val sortLabel = when (sort) {
                    FfiSortMode.RECENT -> "Recent"
                    FfiSortMode.TITLE -> "A–Z"
                    FfiSortMode.PROGRESS -> "Progress"
                }
                Surface(
                    shape = RoundedCornerShape(RadiusPill),
                    color = SurfaceDark,
                    modifier = Modifier
                        .border(1.dp, SurfaceBorder, RoundedCornerShape(RadiusPill))
                        .clip(RoundedCornerShape(RadiusPill))
                        .clickable(onClick = onSortCycle)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sort,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = sortLabel,
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Hero "Continue Reading" card matching v2.1
        if (heroEntry != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "CONTINUE READING",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.1.sp
                    )
                    ContinueReadingHeroCard(
                        entry = heroEntry,
                        coverBitmap = if (heroEntry.id == sampleId) sampleCover else null,
                        onClick = { onOpenComic(heroEntry, null) },
                        onMore = { onMore(heroEntry) }
                    )
                }
            }
        }

        // My Library section header
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "MY LIBRARY",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.1.sp
                )
                Text(
                    text = "${history.size} ${if (history.size == 1) "title" else "titles"}",
                    color = TextDim,
                    fontSize = 11.5.sp
                )
            }
        }

        if (history.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState(
                    title = if (searchQuery.isNotBlank()) "No matches found" else "Your shelf is quiet",
                    subtitle = "Tap + Import to open .cbz, .zip, .pdf, or image files."
                )
            }
        } else {
            items(history, key = { it.id }) { entry ->
                ShelfComicCard(
                    entry = entry,
                    coverBitmap = if (entry.id == sampleId) sampleCover else null,
                    inReadLater = entry.id in readLaterIds,
                    onClick = { onOpenComic(entry, null) },
                    onMore = { onMore(entry) }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueReadingHeroCard(
    entry: FfiHistoryEntry,
    coverBitmap: Bitmap?,
    onClick: () -> Unit,
    onMore: () -> Unit
) {
    val itemAccent = entry.accent.toComposeColor()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = tween(160, easing = EaseSpring),
        label = "heroScale"
    )
    val borderColor by animateColorAsState(
        targetValue = if (pressed) itemAccent.copy(alpha = 0.65f) else SurfaceBorderStrong,
        animationSpec = tween(180),
        label = "heroBorder"
    )

    Surface(
        color = SurfaceDark,
        shape = RoundedCornerShape(RadiusMd),
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .border(1.dp, borderColor, RoundedCornerShape(RadiusMd))
            .clip(RoundedCornerShape(RadiusMd))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = onMore
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(itemAccent.copy(alpha = 0.14f), Color.Transparent)
                    )
                )
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CoverThumbnail(
                entry = entry,
                coverBitmap = coverBitmap,
                modifier = Modifier
                    .width(78.dp)
                    .aspectRatio(0.67f)
                    .shadow(10.dp, RoundedCornerShape(RadiusSm))
                    .clip(RoundedCornerShape(RadiusSm))
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (entry.openedOnce) "PICK UP WHERE YOU LEFT OFF" else "FEATURED ISSUE",
                    color = itemAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = entry.title,
                    color = TextPrimary,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (entry.openedOnce) {
                        "Page ${entry.lastPage.toInt() + 1} of ${entry.pageCount} · ${ffiRelativeTime(System.currentTimeMillis(), entry.lastReadAtMs)}"
                    } else {
                        "${entry.format.name} · ${entry.pageCount} pages"
                    },
                    color = TextMuted,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { entry.progress.coerceIn(0f, 1f) },
                    color = if (entry.status == FfiComicStatus.DONE) StatusDone else itemAccent,
                    trackColor = SurfaceElevated,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(RadiusPill))
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                color = itemAccent,
                shape = CircleShape,
                modifier = Modifier
                    .size(38.dp)
                    .clickable(onClick = onClick)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.AutoStories,
                        contentDescription = "Resume",
                        tint = AccentInk,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfComicCard(
    entry: FfiHistoryEntry,
    coverBitmap: Bitmap?,
    inReadLater: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit
) {
    val itemAccent = entry.accent.toComposeColor()
    val statusColor = when (entry.status) {
        FfiComicStatus.DONE -> StatusDone
        FfiComicStatus.READING -> itemAccent
        FfiComicStatus.UNREAD -> TextDim
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(150, easing = EaseSpring),
        label = "shelfScale"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(RadiusMd))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = onMore
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.67f)
                .clip(RoundedCornerShape(RadiusMd))
                .border(1.dp, SurfaceBorder, RoundedCornerShape(RadiusMd))
        ) {
            CoverThumbnail(
                entry = entry,
                coverBitmap = coverBitmap,
                modifier = Modifier.fillMaxSize()
            )
            // Subtle bottom scrim + progress bar overlay
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0xC0000000))
                        )
                    )
            )
            if (entry.openedOnce) {
                LinearProgressIndicator(
                    progress = { entry.progress.coerceIn(0f, 1f) },
                    color = statusColor,
                    trackColor = Color(0x55FFFFFF),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .height(3.5.dp)
                        .clip(RoundedCornerShape(RadiusPill))
                        .align(Alignment.BottomCenter)
                )
            }
            // Format & queued badge top-left
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Surface(
                    color = Color(0xB8000000),
                    shape = RoundedCornerShape(RadiusPill)
                ) {
                    Text(
                        text = entry.format.name,
                        color = TextPrimary,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
                if (inReadLater) {
                    Surface(
                        color = Color(0xB8000000),
                        shape = CircleShape,
                        modifier = Modifier.size(20.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.WatchLater,
                                contentDescription = "Queued",
                                tint = itemAccent,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
            // Overflow action pill top-right
            Surface(
                color = Color(0x99000000),
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onMore)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Options",
                        tint = TextPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = entry.title,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (entry.openedOnce) {
                    "p.${entry.lastPage.toInt() + 1} / ${entry.pageCount}"
                } else {
                    "${entry.pageCount} pages"
                },
                color = TextDim,
                fontSize = 11.5.sp
            )
        }
    }
}

@Composable
private fun SavedTabContent(
    allHistory: List<FfiHistoryEntry>,
    bookmarks: List<FfiBookmark>,
    readLaterIds: Set<String>,
    sampleId: String,
    sampleCover: Bitmap?,
    showBookmarks: Boolean,
    accent: Color,
    onSelectSubTab: (Boolean) -> Unit,
    onOpenComic: (FfiHistoryEntry, Int?) -> Unit,
    onMore: (FfiHistoryEntry) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 18.dp)
    ) {
        Text(
            text = "SAVED",
            color = TextPrimary,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 2.2.sp,
            fontSize = 16.sp,
            modifier = Modifier.padding(top = 18.dp, bottom = 14.dp)
        )

        // Sliding pill segmented control
        SlidingSegmentedControl(
            labels = listOf("Bookmarks (${bookmarks.size})", "Read Later (${readLaterIds.size})"),
            selectedIndex = if (showBookmarks) 0 else 1,
            accent = accent,
            onSelect = { onSelectSubTab(it == 0) }
        )

        Spacer(modifier = Modifier.height(14.dp))

        if (showBookmarks) {
            if (bookmarks.isEmpty()) {
                EmptyState(
                    title = "No bookmarks yet",
                    subtitle = "Tap the bookmark icon while reading to save your spot."
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 120.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(bookmarks, key = { "${it.comicId}:${it.pageIndex}" }) { bm ->
                        val matching = allHistory.firstOrNull { it.id == bm.comicId }
                        Surface(
                            color = SurfaceDark,
                            shape = RoundedCornerShape(RadiusMd),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, SurfaceBorder, RoundedCornerShape(RadiusMd))
                                .clip(RoundedCornerShape(RadiusMd))
                                .clickable {
                                    if (matching != null) {
                                        onOpenComic(matching, bm.pageIndex.toInt())
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = accent.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(RadiusSm),
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Bookmark,
                                            contentDescription = null,
                                            tint = accent,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = bm.comicTitle,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Page ${bm.pageIndex.toInt() + 1} · ${ffiRelativeTime(System.currentTimeMillis(), bm.createdAtMs)}",
                                        color = TextMuted,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val queue = allHistory.filter { it.id in readLaterIds }
            if (queue.isEmpty()) {
                EmptyState(
                    title = "Read Later queue is empty",
                    subtitle = "Long-press a comic cover or tap its menu to queue it."
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 120.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(queue, key = { it.id }) { entry ->
                        Surface(
                            color = SurfaceDark,
                            shape = RoundedCornerShape(RadiusMd),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, SurfaceBorder, RoundedCornerShape(RadiusMd))
                                .clip(RoundedCornerShape(RadiusMd))
                                .clickable { onOpenComic(entry, null) }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CoverThumbnail(
                                    entry = entry,
                                    coverBitmap = if (entry.id == sampleId) sampleCover else null,
                                    modifier = Modifier
                                        .width(50.dp)
                                        .aspectRatio(0.67f)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.title,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = "${entry.format.name} · ${entry.pageCount} pages",
                                        color = TextMuted,
                                        fontSize = 12.sp
                                    )
                                }
                                IconButton(onClick = { onMore(entry) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "Options",
                                        tint = TextMuted
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsTabContent(
    stats: FfiReadingStats,
    allHistory: List<FfiHistoryEntry>,
    sampleId: String,
    sampleCover: Bitmap?,
    accent: Color,
    onOpenComic: (FfiHistoryEntry, Int?) -> Unit,
    onRequestReset: () -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = 18.dp,
            bottom = 120.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        item {
            Text(
                text = "STATS",
                color = TextPrimary,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 2.2.sp,
                fontSize = 16.sp,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        // 2x2 stat grid matching v2.1 (accent highlight on Time Read)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatCard(
                    label = "Time Read",
                    value = ffiFormatDuration(stats.totalReadingMs),
                    highlighted = true,
                    accent = accent,
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    label = "Pages Turned",
                    value = stats.pagesRead.toString(),
                    highlighted = false,
                    accent = accent,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatCard(
                    label = "Completed",
                    value = stats.completedCount.toString(),
                    highlighted = false,
                    accent = accent,
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    label = "Day Streak",
                    value = "${stats.streakDays}d",
                    highlighted = false,
                    accent = accent,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Text(
                text = "SHELF PROGRESS",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.1.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        items(allHistory, key = { it.id }) { entry ->
            val itemAccent = entry.accent.toComposeColor()
            val statusColor = if (entry.status == FfiComicStatus.DONE) StatusDone else itemAccent
            Surface(
                color = SurfaceDark,
                shape = RoundedCornerShape(RadiusMd),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SurfaceBorder, RoundedCornerShape(RadiusMd))
                    .clip(RoundedCornerShape(RadiusMd))
                    .clickable { onOpenComic(entry, null) }
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverThumbnail(
                        entry = entry,
                        coverBitmap = if (entry.id == sampleId) sampleCover else null,
                        modifier = Modifier
                            .width(40.dp)
                            .aspectRatio(0.67f)
                            .clip(RoundedCornerShape(6.dp))
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = entry.title,
                                color = TextPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${(entry.progress * 100f).toInt()}%",
                                color = statusColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { entry.progress.coerceIn(0f, 1f) },
                            color = statusColor,
                            trackColor = SurfaceElevated,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(RadiusPill))
                        )
                    }
                }
            }
        }

        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                TextButton(onClick = onRequestReset) {
                    Text("Reset reading stats", color = DangerRed, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun FloatingGlassDock(
    activeTab: HomeTab,
    savedBadge: Int,
    accent: Color,
    onSelectTab: (HomeTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val tabs = HomeTab.entries
    val selectedIndex = tabs.indexOf(activeTab).coerceAtLeast(0)

    Surface(
        color = GlassStrong,
        shape = RoundedCornerShape(RadiusPill),
        modifier = modifier
            .shadow(20.dp, RoundedCornerShape(RadiusPill))
            .border(1.dp, SurfaceBorderStrong, RoundedCornerShape(RadiusPill))
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .width(318.dp)
                .height(54.dp)
                .padding(6.dp)
        ) {
            val tabWidth = maxWidth / tabs.size
            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * selectedIndex,
                animationSpec = tween(280, easing = EasePill),
                label = "dockIndicatorOffset"
            )

            // Sliding translucent pill indicator (#dockIndicator)
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(RadiusPill))
                    .background(accent.copy(alpha = 0.22f))
                    .border(1.dp, accent.copy(alpha = 0.34f), RoundedCornerShape(RadiusPill))
            )

            Row(modifier = Modifier.fillMaxSize()) {
                tabs.forEach { tab ->
                    val selected = tab == activeTab
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1f else 0.96f,
                        animationSpec = if (selected) {
                            keyframes {
                                durationMillis = 280
                                0.84f at 0
                                1.12f at 154
                                1f at 280
                            }
                        } else {
                            tween(180)
                        },
                        label = "dockIconPop_${tab.name}"
                    )
                    val tint by animateColorAsState(
                        targetValue = if (selected) accent else TextMuted,
                        animationSpec = tween(200),
                        label = "dockTint_${tab.name}"
                    )

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(RadiusPill))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelectTab(tab) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = tint,
                            modifier = Modifier
                                .size(17.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tab.label,
                            color = tint,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        if (tab == HomeTab.SAVED && savedBadge > 0) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(RadiusPill))
                                    .background(accent)
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = savedBadge.toString(),
                                    color = Color.White,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SlidingSegmentedControl(
    labels: List<String>,
    selectedIndex: Int,
    accent: Color,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = SurfaceDark,
        shape = RoundedCornerShape(RadiusPill),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, SurfaceBorder, RoundedCornerShape(RadiusPill))
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .padding(4.dp)
        ) {
            val segWidth = maxWidth / labels.size.coerceAtLeast(1)
            val offsetX by animateDpAsState(
                targetValue = segWidth * selectedIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0)),
                animationSpec = tween(260, easing = EasePill),
                label = "segIndicator"
            )
            Box(
                modifier = Modifier
                    .offset(x = offsetX)
                    .width(segWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(RadiusPill))
                    .background(accent)
            )
            Row(modifier = Modifier.fillMaxSize()) {
                labels.forEachIndexed { idx, label ->
                    val active = idx == selectedIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(RadiusPill))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(idx) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (active) Color.White else TextMuted,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FoldComicBrandMark(accent: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val left = Path().apply {
            moveTo(w * 0.10f, h * 0.23f)
            lineTo(w * 0.47f, h * 0.17f)
            lineTo(w * 0.47f, h * 0.83f)
            lineTo(w * 0.10f, h * 0.77f)
            close()
        }
        val right = Path().apply {
            moveTo(w * 0.90f, h * 0.23f)
            lineTo(w * 0.53f, h * 0.17f)
            lineTo(w * 0.53f, h * 0.83f)
            lineTo(w * 0.90f, h * 0.77f)
            close()
        }
        drawPath(left, color = accent)
        drawPath(right, color = TextPrimary.copy(alpha = 0.55f))
    }
}

@Composable
private fun CoverThumbnail(
    entry: FfiHistoryEntry,
    coverBitmap: Bitmap?,
    modifier: Modifier = Modifier
) {
    val itemAccent = entry.accent.toComposeColor()
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                colors = listOf(itemAccent.copy(alpha = 0.85f), Color(0xFF151722))
            )
        ),
        contentAlignment = Alignment.Center
    ) {
        if (coverBitmap != null && !coverBitmap.isRecycled) {
            Image(
                bitmap = coverBitmap.asImageBitmap(),
                contentDescription = entry.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.MenuBook,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

@Composable
private fun StatCard(
    label: String,
    value: String,
    highlighted: Boolean,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (highlighted) accent.copy(alpha = 0.12f) else SurfaceDark,
        shape = RoundedCornerShape(RadiusMd),
        modifier = modifier.border(
            1.dp,
            if (highlighted) accent.copy(alpha = 0.36f) else SurfaceBorder,
            RoundedCornerShape(RadiusMd)
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = value,
                color = if (highlighted) accent else TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                color = TextMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = TextPrimary,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusSm))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(14.dp))
        Text(text = label, color = tint, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            color = SurfaceHover,
            shape = CircleShape,
            modifier = Modifier.size(56.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.AutoStories,
                    contentDescription = null,
                    tint = TextDim,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(text = title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            color = TextMuted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center
        )
    }
}
