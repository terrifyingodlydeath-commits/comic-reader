package com.comicfold.reader.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.comicfold.reader.data.toComposeColor
import com.comicfold.reader.ui.theme.DangerRed
import com.comicfold.reader.ui.theme.OledBg
import com.comicfold.reader.ui.theme.StatusDone
import com.comicfold.reader.ui.theme.SurfaceBorder
import com.comicfold.reader.ui.theme.SurfaceDark
import com.comicfold.reader.ui.theme.SurfaceElevated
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

enum class HomeTab(val label: String) {
    LIBRARY("Library"),
    SAVED("Saved"),
    STATS("Stats")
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
    val accent = MaterialTheme.colorScheme.primary

    Scaffold(
        containerColor = OledBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = OledBg,
                    titleContentColor = TextPrimary
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(accent),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoStories,
                                contentDescription = null,
                                tint = Color(0xFF0A0A0C),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "FOLDCOMIC",
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.2.sp,
                            fontSize = 18.sp
                        )
                    }
                },
                actions = {
                    if (activeTab == HomeTab.LIBRARY) {
                        IconButton(onClick = {
                            searchOpen = !searchOpen
                            if (!searchOpen) onSearchChange("")
                        }) {
                            Icon(
                                imageVector = if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                                contentDescription = "Search",
                                tint = TextPrimary
                            )
                        }
                        IconButton(onClick = onSortCycle) {
                            Icon(
                                imageVector = Icons.Rounded.Sort,
                                contentDescription = "Sort",
                                tint = TextMuted
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = SurfaceDark,
                tonalElevation = 0.dp
            ) {
                NavigationBarItem(
                    selected = activeTab == HomeTab.LIBRARY,
                    onClick = { activeTab = HomeTab.LIBRARY },
                    icon = { Icon(Icons.Rounded.MenuBook, contentDescription = null) },
                    label = { Text("Library") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = accent,
                        selectedTextColor = accent,
                        indicatorColor = accent.copy(alpha = 0.14f),
                        unselectedIconColor = TextMuted,
                        unselectedTextColor = TextMuted
                    )
                )
                NavigationBarItem(
                    selected = activeTab == HomeTab.SAVED,
                    onClick = { activeTab = HomeTab.SAVED },
                    icon = { Icon(Icons.Rounded.Bookmark, contentDescription = null) },
                    label = { Text("Saved") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = accent,
                        selectedTextColor = accent,
                        indicatorColor = accent.copy(alpha = 0.14f),
                        unselectedIconColor = TextMuted,
                        unselectedTextColor = TextMuted
                    )
                )
                NavigationBarItem(
                    selected = activeTab == HomeTab.STATS,
                    onClick = { activeTab = HomeTab.STATS },
                    icon = { Icon(Icons.Rounded.QueryStats, contentDescription = null) },
                    label = { Text("Stats") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = accent,
                        selectedTextColor = accent,
                        indicatorColor = accent.copy(alpha = 0.14f),
                        unselectedIconColor = TextMuted,
                        unselectedTextColor = TextMuted
                    )
                )
            }
        },
        floatingActionButton = {
            if (activeTab == HomeTab.LIBRARY) {
                FloatingActionButton(
                    onClick = onPickFiles,
                    containerColor = accent,
                    contentColor = Color(0xFF0A0A0C),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Import comic")
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (errorMessage != null) {
                Surface(
                    color = Color(0xFF3A1618),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clickable(onClick = onDismissError)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = errorMessage,
                            color = Color(0xFFFFB4AB),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = Color(0xFFFFB4AB),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            when (activeTab) {
                HomeTab.LIBRARY -> {
                    AnimatedVisibility(visible = searchOpen) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = onSearchChange,
                            placeholder = { Text("Search comics...", color = TextDim) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = SurfaceElevated,
                                unfocusedContainerColor = SurfaceDark,
                                focusedBorderColor = accent,
                                unfocusedBorderColor = SurfaceBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                    }

                    // Filter pills + sort label
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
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
                                    shape = RoundedCornerShape(20.dp),
                                    color = if (selected) accent else SurfaceElevated,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .clickable { onFilterChange(mode) }
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) Color(0xFF0A0A0C) else TextMuted,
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
                        Text(
                            text = sortLabel,
                            color = TextDim,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onSortCycle)
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }

                    if (history.isEmpty()) {
                        EmptyState(
                            title = if (searchQuery.isNotBlank()) "No matches found" else "Your shelf is quiet",
                            subtitle = "Tap + to import .cbz, .zip, .pdf, or comic image files."
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(history, key = { it.id }) { entry ->
                                ComicHistoryCard(
                                    entry = entry,
                                    coverBitmap = if (entry.id == sampleId) sampleCover else null,
                                    inReadLater = entry.id in readLaterIds,
                                    onClick = { onOpenComic(entry, null) },
                                    onMore = { actionTarget = entry }
                                )
                            }
                            item { Spacer(modifier = Modifier.height(72.dp)) }
                        }
                    }
                }

                HomeTab.SAVED -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SegmentedPill(
                            label = "Bookmarks (${bookmarks.size})",
                            selected = savedShowBookmarks,
                            onClick = { savedShowBookmarks = true },
                            modifier = Modifier.weight(1f)
                        )
                        SegmentedPill(
                            label = "Read Later (${readLaterIds.size})",
                            selected = !savedShowBookmarks,
                            onClick = { savedShowBookmarks = false },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (savedShowBookmarks) {
                        if (bookmarks.isEmpty()) {
                            EmptyState(
                                title = "No bookmarks yet",
                                subtitle = "Tap the bookmark icon while reading to save your spot."
                            )
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(bookmarks, key = { "${it.comicId}:${it.pageIndex}" }) { bm ->
                                    val matching = allHistory.firstOrNull { it.id == bm.comicId }
                                    Surface(
                                        color = SurfaceDark,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .border(1.dp, SurfaceBorder, RoundedCornerShape(14.dp))
                                            .clip(RoundedCornerShape(14.dp))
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
                                            Icon(
                                                imageVector = Icons.Rounded.Bookmark,
                                                contentDescription = null,
                                                tint = accent,
                                                modifier = Modifier.size(22.dp)
                                            )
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
                                subtitle = "Use a comic's menu button to queue it for later."
                            )
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(queue, key = { it.id }) { entry ->
                                    ComicHistoryCard(
                                        entry = entry,
                                        coverBitmap = if (entry.id == sampleId) sampleCover else null,
                                        inReadLater = true,
                                        onClick = { onOpenComic(entry, null) },
                                        onMore = { actionTarget = entry }
                                    )
                                }
                            }
                        }
                    }
                }

                HomeTab.STATS -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            StatCard(
                                label = "Streak",
                                value = "${stats.streakDays}d",
                                icon = Icons.Rounded.LocalFireDepartment,
                                tint = accent,
                                modifier = Modifier.weight(1f)
                            )
                            StatCard(
                                label = "Time Read",
                                value = ffiFormatDuration(stats.totalReadingMs),
                                icon = Icons.Rounded.Schedule,
                                tint = Color(0xFF64B5F6),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            StatCard(
                                label = "Pages Turned",
                                value = stats.pagesRead.toString(),
                                icon = Icons.Rounded.MenuBook,
                                tint = StatusDone,
                                modifier = Modifier.weight(1f)
                            )
                            StatCard(
                                label = "Completed",
                                value = stats.completedCount.toString(),
                                icon = Icons.Rounded.AutoStories,
                                tint = Color(0xFFFFD54F),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            color = SurfaceDark,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, SurfaceBorder, RoundedCornerShape(14.dp))
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = "Shared Rust Core",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Powered by foldcomic-core via UniFFI — same spine-constrained page-curl physics, virtual spread planner, CBZ decoder, and auto-crop engine across Android, iOS, and Desktop.",
                                    color = TextMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        TextButton(
                            onClick = { confirmResetStats = true },
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text("Reset reading stats", color = DangerRed)
                        }
                    }
                }
            }
        }
    }

    // Comic action sheet
    actionTarget?.let { target ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { actionTarget = null },
            sheetState = sheetState,
            containerColor = SurfaceElevated,
            contentColor = TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text(
                    text = target.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(14.dp))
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
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (confirmResetStats) {
        AlertDialog(
            onDismissRequest = { confirmResetStats = false },
            containerColor = SurfaceElevated,
            title = { Text("Reset Stats?", color = TextPrimary) },
            text = { Text("Clears your streak, reading time, and pages turned.", color = TextMuted) },
            confirmButton = {
                TextButton(onClick = {
                    onResetStats()
                    confirmResetStats = false
                }) {
                    Text("Reset", color = DangerRed)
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
private fun ComicHistoryCard(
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
    val statusLabel = when (entry.status) {
        FfiComicStatus.DONE -> "Done"
        FfiComicStatus.READING -> "Reading"
        FfiComicStatus.UNREAD -> "Unread"
    }

    Surface(
        color = SurfaceDark,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, SurfaceBorder, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Cover thumbnail
            Box(
                modifier = Modifier
                    .width(64.dp)
                    .aspectRatio(0.67f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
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

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "$statusLabel · ${entry.format.name} · ${entry.pageCount}p",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (inReadLater) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.WatchLater,
                            contentDescription = "Queued",
                            tint = itemAccent,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = entry.title,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { entry.progress.coerceIn(0f, 1f) },
                    color = statusColor,
                    trackColor = SurfaceElevated,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (entry.openedOnce) {
                        "Page ${entry.lastPage.toInt() + 1} / ${entry.pageCount} · ${ffiRelativeTime(System.currentTimeMillis(), entry.lastReadAtMs)}"
                    } else {
                        "Ready to read"
                    },
                    color = TextDim,
                    fontSize = 11.sp
                )
            }

            IconButton(onClick = onMore) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Options",
                    tint = TextMuted
                )
            }
        }
    }
}

@Composable
private fun SegmentedPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        color = if (selected) accent else SurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) Color(0xFF0A0A0C) else TextMuted,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}

@Composable
private fun StatCard(
    label: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = SurfaceDark,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.border(1.dp, SurfaceBorder, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.height(10.dp))
            Text(text = value, color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Black)
            Text(text = label, color = TextMuted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = TextPrimary,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(14.dp))
        Text(text = label, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = subtitle, color = TextMuted, fontSize = 13.sp)
        }
    }
}
