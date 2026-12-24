package com.comicfold.reader.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewStream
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
import com.comicfold.reader.ui.theme.SurfaceBorder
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

    // Handle hardware volume-key turns passed down from MainActivity
    LaunchedEffect(volumeTurnTick) {
        if (volumeTurnTick > 0 && !isWebtoon) {
            val delta = if (volumeTurnTick % 2 == 1) 1 else -1
            if (curlController.triggerTurn(delta) && settings.soundEnabled) {
                audioHaptics.playPaperRustle()
            }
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

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (isWebtoon) {
            // Ensure pages decode eagerly as user scrolls in Webtoon mode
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

        // Top glass HUD overlay
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = Color(0xD8111216),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = comic.title,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = if (isWebtoon) {
                            "Webtoon · ${lastPageIndex + 1} / ${comic.pageCount}"
                        } else {
                            currentSlot?.label ?: "${lastPageIndex + 1} / ${comic.pageCount}"
                        }
                        Text(
                            text = sub,
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    IconButton(onClick = {
                        val next = when (viewMode) {
                            FfiViewMode.AUTO -> FfiViewMode.DUAL
                            FfiViewMode.DUAL -> FfiViewMode.SINGLE
                            FfiViewMode.SINGLE -> FfiViewMode.WEBTOON
                            FfiViewMode.WEBTOON -> FfiViewMode.AUTO
                        }
                        viewMode = next
                        onViewModeChanged(next)
                    }) {
                        Icon(
                            imageVector = when (viewMode) {
                                FfiViewMode.WEBTOON -> Icons.Rounded.ViewStream
                                FfiViewMode.SINGLE -> Icons.Rounded.Description
                                else -> Icons.Rounded.AutoStories
                            },
                            contentDescription = "View mode",
                            tint = TextPrimary
                        )
                    }
                    IconButton(onClick = {
                        val added = repository.stateStore.toggleBookmark(
                            comicId = comic.id,
                            comicTitle = comic.title,
                            pageIndex = currentPrimaryPage.toUInt()
                        )
                        repository.saveState()
                        isBookmarked = added
                        if (settings.haptics) audioHaptics.hapticTick(true)
                    }) {
                        Icon(
                            imageVector = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                            contentDescription = "Bookmark",
                            tint = if (isBookmarked) accent else TextPrimary
                        )
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Settings",
                            tint = TextPrimary
                        )
                    }
                }
            }
        }

        // Bottom glass scrubber HUD
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                color = Color(0xD8111216),
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val label = if (isWebtoon) {
                            "${lastPageIndex + 1} / ${comic.pageCount}"
                        } else {
                            currentSlot?.label ?: "${lastPageIndex + 1} / ${comic.pageCount}"
                        }
                        Text(
                            text = label,
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    jumpInput = (currentPrimaryPage + 1).toString()
                                    showJumpDialog = true
                                }
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MiniPill(
                                text = if (direction == FfiReadingDirection.RTL) "RTL" else "LTR",
                                active = direction == FfiReadingDirection.RTL,
                                onClick = {
                                    val next = if (direction == FfiReadingDirection.LTR) {
                                        FfiReadingDirection.RTL
                                    } else {
                                        FfiReadingDirection.LTR
                                    }
                                    direction = next
                                    onDirectionChanged(next)
                                }
                            )
                            if (effectiveDual) {
                                MiniPill(
                                    text = "+1 Cover",
                                    active = coverOffset,
                                    onClick = {
                                        coverOffset = repository.stateStore.toggleCoverOffset(comic.id)
                                        repository.saveState()
                                    }
                                )
                            }
                            MiniPill(
                                text = when (viewMode) {
                                    FfiViewMode.AUTO -> "Auto"
                                    FfiViewMode.SINGLE -> "Single"
                                    FfiViewMode.DUAL -> "Dual"
                                    FfiViewMode.WEBTOON -> "Webtoon"
                                },
                                active = false,
                                onClick = { showSettings = true }
                            )
                        }
                    }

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
                            inactiveTrackColor = SurfaceElevated
                        )
                    )
                }
            }
        }
    }

    // Reader Settings Sheet
    if (showSettings) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            sheetState = sheetState,
            containerColor = SurfaceElevated,
            contentColor = TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = "Reader Settings",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(14.dp))

                SettingSlider(
                    label = "Brightness",
                    valueText = "${settings.brightness.roundToInt()}%",
                    value = settings.brightness,
                    range = 30f..100f,
                    onChange = {
                        settings = settings.copy(brightness = it)
                        onSettingsChanged(settings)
                    }
                )
                SettingSlider(
                    label = "Warmth (Paper Tint)",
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

                HorizontalDivider(color = SurfaceBorder, modifier = Modifier.padding(vertical = 8.dp))

                SettingSwitch("OLED Contrast Boost", settings.contrastBoost) {
                    settings = settings.copy(contrastBoost = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Auto-Crop White Margins", settings.autoCrop) {
                    settings = settings.copy(autoCrop = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Paper Grain Texture", settings.paperTexture) {
                    settings = settings.copy(paperTexture = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Paper Rustle Sound", settings.soundEnabled) {
                    settings = settings.copy(soundEnabled = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Edge-Tap Page Turn", settings.edgeTapTurn) {
                    settings = settings.copy(edgeTapTurn = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Volume Keys Turn Pages", settings.volumeTurn) {
                    settings = settings.copy(volumeTurn = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Haptic Feedback", settings.haptics) {
                    settings = settings.copy(haptics = it)
                    onSettingsChanged(settings)
                }
                SettingSwitch("Keep Screen Awake", settings.keepAwake) {
                    settings = settings.copy(keepAwake = it)
                    onSettingsChanged(settings)
                }
            }
        }
    }

    if (showJumpDialog) {
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            containerColor = SurfaceElevated,
            title = { Text("Jump to Page", color = TextPrimary) },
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
                    Text("Go", color = accent)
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
private fun MiniPill(text: String, active: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        color = if (active) accent.copy(alpha = 0.22f) else SurfaceElevated,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .border(
                1.dp,
                if (active) accent else SurfaceBorder,
                RoundedCornerShape(10.dp)
            )
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            color = if (active) accent else TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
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
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, color = TextPrimary, fontSize = 14.sp)
            Text(text = valueText, color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent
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
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = TextPrimary, fontSize = 14.sp)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0A0A0C),
                checkedTrackColor = accent
            )
        )
    }
}
