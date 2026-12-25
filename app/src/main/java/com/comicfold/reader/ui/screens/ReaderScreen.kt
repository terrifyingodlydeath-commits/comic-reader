package com.comicfold.reader.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.comicfold.reader.data.AudioHaptics
import com.comicfold.reader.data.ComicRepository
import com.comicfold.reader.data.CropBounds
import com.comicfold.reader.data.OpenedComic
import com.comicfold.reader.ui.components.FoldCurlController
import com.comicfold.reader.ui.components.FoldPageTurnView
import com.comicfold.reader.ui.components.PageRenderAsset
import com.comicfold.reader.ui.components.WebtoonReaderView
import com.comicfold.reader.ui.theme.AccentInk
import com.comicfold.reader.ui.theme.EaseSpring
import com.comicfold.reader.ui.theme.GlassSurface
import com.comicfold.reader.ui.theme.OledBg
import com.comicfold.reader.ui.theme.RadiusLg
import com.comicfold.reader.ui.theme.RadiusPill
import com.comicfold.reader.ui.theme.SurfaceBorder
import com.comicfold.reader.ui.theme.SurfaceBorderStrong
import com.comicfold.reader.ui.theme.SurfaceElevated
import com.comicfold.reader.ui.theme.TextMuted
import com.comicfold.reader.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.foldcomic_ffi.FfiReaderSettings
import uniffi.foldcomic_ffi.FfiReadingDirection
import uniffi.foldcomic_ffi.FfiViewMode
import uniffi.foldcomic_ffi.ffiBuildVirtualSlots
import uniffi.foldcomic_ffi.ffiFindSlotForPage
import uniffi.foldcomic_ffi.ffiResolveEffectiveDual
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    comic: OpenedComic,
    repository: ComicRepository,
    audioHaptics: AudioHaptics,
    initialPage: Int,
    initialDirection: FfiReadingDirection,
    initialCoverOffset: Boolean,
    initialViewMode: FfiViewMode,
    initialSettings: FfiReaderSettings,
    foldDualPane: Boolean,
    volumeTurnTick: Int,
    onReaderStateChanged: (isOpen: Boolean, volumeTurn: Boolean, keepAwake: Boolean) -> Unit,
    onSettingsChanged: (FfiReaderSettings) -> Unit,
    onViewModeChanged: (FfiViewMode) -> Unit,
    onDirectionChanged: (FfiReadingDirection) -> Unit,
    onBack: () -> Unit
) {
    val config = LocalConfiguration.current
    var viewMode by remember { mutableStateOf(initialViewMode) }
    var direction by remember { mutableStateOf(initialDirection) }
    var coverOffset by remember { mutableStateOf(initialCoverOffset) }
    var settings by remember { mutableStateOf(initialSettings) }
    var showChrome by remember { mutableStateOf(true) }
    var showSettings by remember { mutableStateOf(false) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var jumpInput by remember { mutableStateOf("") }
    var paperTexture by remember { mutableStateOf<Bitmap?>(null) }
    var pillPulseCount by remember { mutableIntStateOf(0) }
    var inReadLater by remember(comic.id) {
        mutableStateOf(repository.stateStore.getReadLaterIds().contains(comic.id))
    }

    val curlController = remember { FoldCurlController() }
    val pageAssets = remember(comic.id, settings.contrastBoost) {
        mutableStateMapOf<Int, PageRenderAsset>()
    }

    val isWebtoon = viewMode == FfiViewMode.WEBTOON
    val effectiveDual = remember(viewMode, config.screenWidthDp, config.screenHeightDp, foldDualPane) {
        when (viewMode) {
            FfiViewMode.AUTO -> foldDualPane || ffiResolveEffectiveDual(
                viewMode = FfiViewMode.AUTO,
                viewportW = config.screenWidthDp.toFloat(),
                viewportH = config.screenHeightDp.toFloat()
            )
            FfiViewMode.DUAL -> true
            FfiViewMode.SINGLE, FfiViewMode.WEBTOON -> false
        }
    }

    val slots = remember(comic.id, effectiveDual, isWebtoon, direction, coverOffset) {
        ffiBuildVirtualSlots(
            pages = comic.pages,
            isDual = effectiveDual,
            isWebtoon = isWebtoon,
            direction = direction,
            coverOffset = coverOffset
        )
    }

    var slotIndex by remember(comic.id) {
        mutableIntStateOf(ffiFindSlotForPage(slots, initialPage.coerceAtLeast(0).toUInt()).toInt())
    }
    var lastPageIndex by remember(comic.id) { mutableIntStateOf(initialPage.coerceAtLeast(0)) }

    // Keep slotIndex synchronized when slots rebuild (e.g., fold/unfold or mode switch)
    LaunchedEffect(slots) {
        if (slots.isNotEmpty()) {
            slotIndex = ffiFindSlotForPage(slots, lastPageIndex.toUInt())
                .toInt()
                .coerceIn(0, slots.lastIndex)
        }
    }

    val currentSlot = slots.getOrNull(slotIndex)
    val currentPrimaryPage = currentSlot?.primaryPageIndex?.toInt() ?: lastPageIndex
    var isBookmarked by remember(comic.id, currentPrimaryPage) {
        mutableStateOf(repository.stateStore.hasBookmark(comic.id, currentPrimaryPage.toUInt()))
    }

    // Track session reading duration cleanly
    val sessionStartMs = remember(comic.id) { System.currentTimeMillis() }
    DisposableEffect(comic.id) {
        onReaderStateChanged(true, settings.volumeTurn, settings.keepAwake)
        onDispose {
            val elapsed = (System.currentTimeMillis() - sessionStartMs).coerceAtLeast(0L)
            repository.stateStore.addReadingDuration(elapsed.toULong())
            repository.saveState()
            onReaderStateChanged(false, false, false)
        }
    }

    LaunchedEffect(settings.volumeTurn, settings.keepAwake) {
        onReaderStateChanged(true, settings.volumeTurn, settings.keepAwake)
    }

    // Load paper grain texture from Rust if enabled
    LaunchedEffect(settings.paperTexture) {
        if (settings.paperTexture && paperTexture == null) {
            paperTexture = repository.getPaperTexture()
        }
    }

    // Persist page progress whenever slot changes
    LaunchedEffect(currentPrimaryPage, direction) {
        lastPageIndex = currentPrimaryPage
        repository.stateStore.recordPageProgress(comic.id, currentPrimaryPage.toUInt(), direction)
        repository.saveState()
    }

    // Match v2.1 (b761537): instant page jump on hardware volume keys (no curl animation lag)
    LaunchedEffect(volumeTurnTick) {
        if (volumeTurnTick > 0 && !isWebtoon && slots.isNotEmpty()) {
            val delta = if (volumeTurnTick % 2 == 1) 1 else -1
            curlController.cancel()
            slotIndex = (slotIndex + delta).coerceIn(0, slots.lastIndex)
            if (settings.haptics) audioHaptics.hapticTick(true)
        }
    }

    // Decode current, adjacent, and prefetched pages off the main thread
    LaunchedEffect(comic.id, slotIndex, slots, settings.contrastBoost, settings.autoCrop) {
        val targetIndices = mutableSetOf<Int>()
        for (offset in -1..2) {
            val s = slots.getOrNull(slotIndex + offset) ?: continue
            s.left?.let { targetIndices.add(it.pageIndex.toInt()) }
            s.right?.let { targetIndices.add(it.pageIndex.toInt()) }
        }
        val targetW = if (effectiveDual) 960 else 1200
        withContext(Dispatchers.IO) {
            for (idx in targetIndices) {
                if (pageAssets.containsKey(idx)) continue
                val bmp = repository.loadPage(comic, idx, targetW, settings.contrastBoost) ?: continue
                val crop = if (settings.autoCrop) repository.getCropBounds(comic, idx, 500) else CropBounds.FULL
                withContext(Dispatchers.Main) {
                    pageAssets[idx] = PageRenderAsset(bmp, crop)
                }
            }
        }
    }

    // Pre-resolve destination slot for the live curl animation
    val destSlot = remember(slots, curlController.frameTick) {
        if (curlController.engine.isBusy()) {
            slots.getOrNull(curlController.engine.destSlotIndex().toInt())
        } else {
            null
        }
    }

    val accent = MaterialTheme.colorScheme.primary
    val currentBgAsset = pageAssets[currentPrimaryPage]
    val modeKey = when {
        isWebtoon -> "webtoon"
        effectiveDual -> "dual"
        else -> "single"
    }

    val pillPulseScale by animateFloatAsState(
        targetValue = 1f,
        animationSpec = if (pillPulseCount > 0) {
            keyframes {
                durationMillis = 220
                1f at 0
                1.08f at 99
                1f at 220
            }
        } else {
            tween(1)
        },
        label = "modePillPulse"
    )

    Box(modifier = Modifier.fillMaxSize().background(OledBg)) {
        // Ambient blurred backdrop cross-fade matching v2.1 #bgCanvasA/#bgCanvasB
        AnimatedContent(
            targetState = currentBgAsset?.bitmap,
            transitionSpec = { fadeIn(tween(420)) togetherWith fadeOut(tween(420)) },
            label = "ambientBg",
            modifier = Modifier.fillMaxSize()
        ) { bmp ->
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.18f)
                )
            }
        }
        // Dark ambient scrim keeping OLED readability
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0x66000000), Color(0xE6000000))
                    )
                )
        )

        // Animated reading surface matching v2.1 modeEnterDual/Single/Webtoon
        AnimatedContent(
            targetState = modeKey,
            transitionSpec = {
                when (targetState) {
                    "webtoon" -> (slideInVertically(tween(260, easing = EaseSpring)) { 48 } + fadeIn(tween(220))) togetherWith
                        (slideOutVertically(tween(140)) { 24 } + fadeOut(tween(140)))
                    "dual" -> (scaleIn(tween(280, easing = EaseSpring), initialScale = 0.93f) + fadeIn(tween(220))) togetherWith
                        (scaleOut(tween(120), targetScale = 0.96f) + fadeOut(tween(120)))
                    else -> (scaleIn(tween(250, easing = EaseSpring), initialScale = 1.04f) + fadeIn(tween(200))) togetherWith
                        (scaleOut(tween(120), targetScale = 0.96f) + fadeOut(tween(120)))
                }
            },
            label = "readerModeTransition",
            modifier = Modifier.fillMaxSize()
        ) { mode ->
            if (mode == "webtoon") {
                LaunchedEffect(lastPageIndex, comic.id, settings.contrastBoost) {
                    val range = (lastPageIndex - 1).coerceAtLeast(0)..(lastPageIndex + 3).coerceAtMost(comic.pageCount - 1)
                    withContext(Dispatchers.IO) {
                        for (idx in range) {
                            if (pageAssets.containsKey(idx)) continue
                            val bmp = repository.loadPage(comic, idx, 1080, settings.contrastBoost) ?: continue
                            withContext(Dispatchers.Main) {
                                pageAssets[idx] = PageRenderAsset(bmp, CropBounds.FULL)
                            }
                        }
                    }
                }
                WebtoonReaderView(
                    pageCount = comic.pageCount,
                    settings = settings,
                    resolvePage = { pageAssets[it] },
                    onVisiblePageChanged = { lastPageIndex = it },
                    onCenterTap = { showChrome = !showChrome }
                )
            } else {
                FoldPageTurnView(
                    controller = curlController,
                    currentSlot = currentSlot,
                    destSlot = destSlot,
                    slotIndex = slotIndex,
                    slotCount = slots.size,
                    isDual = effectiveDual,
                    direction = direction,
                    settings = settings,
                    paperTexture = paperTexture,
                    resolvePage = { pageAssets[it] },
                    onCommitSlot = { dest ->
                        slotIndex = dest.coerceIn(0, (slots.size - 1).coerceAtLeast(0))
                    },
                    onCenterTap = { showChrome = !showChrome },
                    onHapticTick = { light -> audioHaptics.hapticTick(light) },
                    onPlayRustle = { audioHaptics.playPaperRustle() }
                )
            }
        }

        // Floating glass pill Top Bar matching v2.1 #readerTopBar
        AnimatedVisibility(
            visible = showChrome,
            enter = slideInVertically(tween(240, easing = EaseSpring)) { -it - 24 } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(200, easing = EaseSpring)) { -it - 24 } + fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp, start = 14.dp, end = 14.dp)
        ) {
            Surface(
                color = GlassSurface,
                shape = RoundedCornerShape(RadiusPill),
                modifier = Modifier
                    .widthIn(max = 580.dp)
                    .fillMaxWidth()
                    .shadow(16.dp, RoundedCornerShape(RadiusPill))
                    .border(1.dp, SurfaceBorderStrong, RoundedCornerShape(RadiusPill))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Library",
                            tint = TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = comic.title,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 6.dp)
                    )
                    IconButton(
                        onClick = {
                            val added = repository.stateStore.toggleBookmark(
                                comicId = comic.id,
                                comicTitle = comic.title,
                                pageIndex = currentPrimaryPage.toUInt()
                            )
                            repository.saveState()
                            isBookmarked = added
                            if (settings.haptics) audioHaptics.hapticTick(true)
                        },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                            contentDescription = "Bookmark page",
                            tint = if (isBookmarked) accent else TextPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = { showSettings = true },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Reader settings",
                            tint = TextPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }

        // Floating glass pill Bottom Controls Bar matching v2.1 #controlsBar
        AnimatedVisibility(
            visible = showChrome,
            enter = slideInVertically(tween(240, easing = EaseSpring)) { it + 24 } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(200, easing = EaseSpring)) { it + 24 } + fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp, start = 14.dp, end = 14.dp)
        ) {
            Surface(
                color = GlassSurface,
                shape = RoundedCornerShape(RadiusLg),
                modifier = Modifier
                    .widthIn(max = 580.dp)
                    .fillMaxWidth()
                    .shadow(18.dp, RoundedCornerShape(RadiusLg))
                    .border(1.dp, SurfaceBorderStrong, RoundedCornerShape(RadiusLg))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val maxSlot = (slots.size - 1).coerceAtLeast(1)
                        Slider(
                            value = slotIndex.coerceIn(0, maxSlot).toFloat(),
                            onValueChange = { v ->
                                curlController.cancel()
                                slotIndex = v.roundToInt().coerceIn(0, (slots.size - 1).coerceAtLeast(0))
                            },
                            valueRange = 0f..maxSlot.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = accent,
                                activeTrackColor = accent,
                                inactiveTrackColor = Color(0x33FFFFFF)
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        val label = if (isWebtoon) {
                            "${lastPageIndex + 1} / ${comic.pageCount}"
                        } else {
                            currentSlot?.label ?: "${lastPageIndex + 1} / ${comic.pageCount}"
                        }
                        Surface(
                            color = Color(0x18FFFFFF),
                            shape = RoundedCornerShape(RadiusPill),
                            modifier = Modifier
                                .clip(RoundedCornerShape(RadiusPill))
                                .clickable {
                                    jumpInput = (currentPrimaryPage + 1).toString()
                                    showJumpDialog = true
                                }
                        ) {
                            Text(
                                text = label,
                                color = TextPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = pillPulseScale
                                scaleY = pillPulseScale
                            },
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MiniPill(
                            text = when (viewMode) {
                                FfiViewMode.AUTO -> if (effectiveDual) "Dual" else "Single"
                                FfiViewMode.SINGLE -> "Single"
                                FfiViewMode.DUAL -> "Dual"
                                FfiViewMode.WEBTOON -> "Webtoon"
                            },
                            active = viewMode != FfiViewMode.AUTO,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val next = when (viewMode) {
                                    FfiViewMode.AUTO -> FfiViewMode.DUAL
                                    FfiViewMode.DUAL -> FfiViewMode.SINGLE
                                    FfiViewMode.SINGLE -> FfiViewMode.WEBTOON
                                    FfiViewMode.WEBTOON -> FfiViewMode.AUTO
                                }
                                viewMode = next
                                pillPulseCount++
                                onViewModeChanged(next)
                            }
                        )
                        if (effectiveDual) {
                            MiniPill(
                                text = "+1 Cover",
                                active = coverOffset,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    coverOffset = repository.stateStore.toggleCoverOffset(comic.id)
                                    repository.saveState()
                                    pillPulseCount++
                                }
                            )
                        }
                        MiniPill(
                            text = if (direction == FfiReadingDirection.RTL) "RTL" else "LTR",
                            active = direction == FfiReadingDirection.RTL,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val next = if (direction == FfiReadingDirection.LTR) {
                                    FfiReadingDirection.RTL
                                } else {
                                    FfiReadingDirection.LTR
                                }
                                direction = next
                                pillPulseCount++
                                onDirectionChanged(next)
                            }
                        )
                    }
                }
            }
        }
    }

    // Reader Settings Sheet matching v2.1 #settingsDrawer with sliding segmented controls
    if (showSettings) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            sheetState = sheetState,
            containerColor = SurfaceElevated,
            contentColor = TextPrimary,
            shape = RoundedCornerShape(topStart = RadiusLg, topEnd = RadiusLg)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 26.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Reader Settings",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(
                        onClick = { showSettings = false },
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0x14FFFFFF))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = TextMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                SheetGroupLabel("READING MODE")
                SlidingSegmentedControl(
                    labels = listOf("Single", "Dual", "Webtoon"),
                    selectedIndex = when (viewMode) {
                        FfiViewMode.SINGLE -> 0
                        FfiViewMode.DUAL -> 1
                        FfiViewMode.WEBTOON -> 2
                        FfiViewMode.AUTO -> if (effectiveDual) 1 else 0
                    },
                    accent = accent,
                    onSelect = { idx ->
                        val next = when (idx) {
                            0 -> FfiViewMode.SINGLE
                            1 -> FfiViewMode.DUAL
                            else -> FfiViewMode.WEBTOON
                        }
                        viewMode = next
                        pillPulseCount++
                        onViewModeChanged(next)
                    }
                )

                Spacer(modifier = Modifier.height(16.dp))
                SheetGroupLabel("DIRECTION & PAIRING")
                SlidingSegmentedControl(
                    labels = listOf("LTR (Comics)", "RTL (Manga)"),
                    selectedIndex = if (direction == FfiReadingDirection.RTL) 1 else 0,
                    accent = accent,
                    onSelect = { idx ->
                        val next = if (idx == 1) FfiReadingDirection.RTL else FfiReadingDirection.LTR
                        direction = next
                        pillPulseCount++
                        onDirectionChanged(next)
                    }
                )

                Spacer(modifier = Modifier.height(16.dp))
                SheetGroupLabel("DISPLAY & OLED")
                SettingSlider(
                    label = "Page Brightness",
                    valueText = "${settings.brightness.roundToInt()}%",
                    value = settings.brightness,
                    range = 30f..100f,
                    onChange = {
                        settings = settings.copy(brightness = it)
                        onSettingsChanged(settings)
                    }
                )
                SettingSlider(
                    label = "Warmth Filter",
                    valueText = "${settings.warmth.roundToInt()}%",
                    value = settings.warmth,
                    range = 0f..100f,
                    onChange = {
                        settings = settings.copy(warmth = it)
                        onSettingsChanged(settings)
                    }
                )
                SettingSlider(
                    label = "Gutter Shadow",
                    valueText = "${settings.gutterShadow.roundToInt()}%",
                    value = settings.gutterShadow,
                    range = 0f..100f,
                    onChange = {
                        settings = settings.copy(gutterShadow = it)
                        onSettingsChanged(settings)
                    }
                )

                SettingSwitch("OLED Manga Contrast Boost", settings.contrastBoost) {
                    settings = settings.copy(contrastBoost = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Auto-Crop White Margins", settings.autoCrop) {
                    settings = settings.copy(autoCrop = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Paper Texture", settings.paperTexture) {
                    settings = settings.copy(paperTexture = it)
                    onSettingsChanged(settings)
                }

                HorizontalDivider(color = SurfaceBorder, modifier = Modifier.padding(vertical = 10.dp))
                SheetGroupLabel("CONTROLS & HARDWARE")

                SettingSwitch("Edge Tap-to-Turn", settings.edgeTapTurn) {
                    settings = settings.copy(edgeTapTurn = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Volume Button Turn", settings.volumeTurn) {
                    settings = settings.copy(volumeTurn = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Haptic Feedback", settings.haptics) {
                    settings = settings.copy(haptics = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Page Flip Sound", settings.soundEnabled) {
                    settings = settings.copy(soundEnabled = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Keep Screen Awake", settings.keepAwake) {
                    settings = settings.copy(keepAwake = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Save to Read Later", inReadLater) {
                    val nowIn = repository.stateStore.toggleReadLater(comic.id)
                    repository.saveState()
                    inReadLater = nowIn
                }
            }
        }
    }

    if (showJumpDialog) {
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            containerColor = SurfaceElevated,
            title = { Text("Jump to Page", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = jumpInput,
                    onValueChange = { jumpInput = it.filter(Char::isDigit) },
                    label = { Text("1 – ${comic.pageCount}") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = (jumpInput.toIntOrNull() ?: 1).coerceIn(1, comic.pageCount) - 1
                    curlController.cancel()
                    slotIndex = ffiFindSlotForPage(slots, target.toUInt())
                        .toInt()
                        .coerceIn(0, (slots.size - 1).coerceAtLeast(0))
                    showJumpDialog = false
                }) {
                    Text("Go", color = accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showJumpDialog = false }) {
                    Text("Cancel", color = TextMuted)
                }
            }
        )
    }
}

@Composable
private fun SheetGroupLabel(text: String) {
    Text(
        text = text,
        color = TextMuted,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

@Composable
private fun MiniPill(
    text: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        color = if (active) accent.copy(alpha = 0.22f) else Color(0x14FFFFFF),
        shape = RoundedCornerShape(RadiusPill),
        modifier = modifier
            .border(
                1.dp,
                if (active) accent.copy(alpha = 0.65f) else SurfaceBorder,
                RoundedCornerShape(RadiusPill)
            )
            .clip(RoundedCornerShape(RadiusPill))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            color = if (active) accent else TextPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun SettingSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    Column(modifier = Modifier.padding(vertical = 3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, color = TextPrimary, fontSize = 13.5.sp)
            Text(text = valueText, color = accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = Color(0x28FFFFFF)
            )
        )
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = TextPrimary, fontSize = 13.5.sp)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AccentInk,
                checkedTrackColor = accent
            )
        )
    }
}
