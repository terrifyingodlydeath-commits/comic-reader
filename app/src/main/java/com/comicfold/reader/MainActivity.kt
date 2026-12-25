package com.comicfold.reader

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.comicfold.reader.data.AudioHaptics
import com.comicfold.reader.data.ComicRepository
import com.comicfold.reader.data.OpenedComic
import com.comicfold.reader.data.toComposeColor
import com.comicfold.reader.ui.screens.LibraryScreen
import com.comicfold.reader.ui.screens.ReaderScreen
import com.comicfold.reader.ui.theme.DefaultAccent
import com.comicfold.reader.ui.theme.EaseSpring
import com.comicfold.reader.ui.theme.FoldComicTheme
import kotlinx.coroutines.launch
import uniffi.foldcomic_ffi.FfiLibraryFilter
import uniffi.foldcomic_ffi.FfiSortMode

class MainActivity : ComponentActivity() {

    private lateinit var repository: ComicRepository
    private lateinit var audioHaptics: AudioHaptics

    @Volatile
    private var isReaderOpen: Boolean = false
    @Volatile
    private var isVolumeTurnEnabled: Boolean = true
    private var volumeTurnTick by mutableIntStateOf(0)
    private var foldDualPane by mutableStateOf(false)

    private var onFilesImported: ((List<Uri>) -> Unit)? = null

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK || result.data == null) return@registerForActivityResult
        val data = result.data!!
        val uris = mutableListOf<Uri>()
        val clip = data.clipData
        if (clip != null && clip.itemCount > 0) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { uris.add(it) }
            }
        } else {
            data.data?.let { uris.add(it) }
        }
        if (uris.isNotEmpty()) {
            onFilesImported?.invoke(uris)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK)
        )

        repository = ComicRepository(applicationContext)
        audioHaptics = AudioHaptics(applicationContext).also { it.prewarm() }

        // Observe foldable hinge/posture changes via Jetpack WindowManager
        lifecycleScope.launch {
            WindowInfoTracker.getOrCreate(this@MainActivity)
                .windowLayoutInfo(this@MainActivity)
                .collect { layoutInfo ->
                    val folding = layoutInfo.displayFeatures
                        .filterIsInstance<FoldingFeature>()
                        .firstOrNull()
                    foldDualPane = folding != null && folding.state == FoldingFeature.State.FLAT
                }
        }

        setContent {
            val scope = rememberCoroutineScope()
            var activeComic by remember { mutableStateOf<OpenedComic?>(null) }
            var activeInitialPage by remember { mutableIntStateOf(0) }
            var activeCoverOffset by remember { mutableStateOf(false) }
            var sampleCover by remember { mutableStateOf<Bitmap?>(null) }
            var errorMessage by remember { mutableStateOf<String?>(null) }

            var filter by remember { mutableStateOf(FfiLibraryFilter.ALL) }
            var sort by remember { mutableStateOf(FfiSortMode.RECENT) }
            var searchQuery by remember { mutableStateOf("") }
            var stateVersion by remember { mutableIntStateOf(0) }

            LaunchedEffect(Unit) {
                sampleCover = repository.getSampleCover()
            }

            val refreshState = { stateVersion++ }

            val allHistory = remember(stateVersion) {
                repository.stateStore.filteredHistory(FfiLibraryFilter.ALL, "", FfiSortMode.RECENT)
            }
            val filteredHistory = remember(stateVersion, filter, searchQuery, sort) {
                repository.stateStore.filteredHistory(filter, searchQuery, sort)
            }
            val bookmarks = remember(stateVersion) {
                repository.stateStore.getBookmarks()
            }
            val readLaterIds = remember(stateVersion) {
                repository.stateStore.getReadLaterIds().toSet()
            }
            val stats = remember(stateVersion) {
                repository.stateStore.getStats()
            }
            val settings = remember(stateVersion) {
                repository.stateStore.getSettings()
            }
            val viewMode = remember(stateVersion) {
                repository.stateStore.getViewMode()
            }
            val direction = remember(stateVersion) {
                repository.stateStore.getDirection()
            }

            onFilesImported = { uris ->
                scope.launch {
                    repository.importUris(uris)
                        .onSuccess { opened ->
                            errorMessage = null
                            activeInitialPage = 0
                            activeCoverOffset = false
                            activeComic = opened
                            refreshState()
                        }
                        .onFailure { err ->
                            errorMessage = err.message ?: "Failed to import comic."
                        }
                }
            }

            val targetAccent = activeComic?.accent?.toComposeColor() ?: DefaultAccent
            val accentColor by animateColorAsState(
                targetValue = targetAccent,
                animationSpec = tween(260, easing = EaseSpring),
                label = "appAccent"
            )

            FoldComicTheme(accent = accentColor) {
                AnimatedContent(
                    targetState = activeComic,
                    transitionSpec = {
                        if (targetState != null) {
                            (fadeIn(tween(240, easing = EaseSpring)) +
                                scaleIn(tween(280, easing = EaseSpring), initialScale = 0.96f)) togetherWith
                                fadeOut(tween(180))
                        } else {
                            fadeIn(tween(200)) togetherWith
                                (fadeOut(tween(180)) +
                                    scaleOut(tween(180, easing = EaseSpring), targetScale = 0.94f))
                        }
                    },
                    label = "libraryReaderTransition"
                ) { comic ->
                if (comic == null) {
                    LibraryScreen(
                        history = filteredHistory,
                        allHistory = allHistory,
                        bookmarks = bookmarks,
                        readLaterIds = readLaterIds,
                        stats = stats,
                        filter = filter,
                        sort = sort,
                        searchQuery = searchQuery,
                        sampleCover = sampleCover,
                        errorMessage = errorMessage,
                        onDismissError = { errorMessage = null },
                        onFilterChange = { filter = it },
                        onSortCycle = {
                            sort = when (sort) {
                                FfiSortMode.RECENT -> FfiSortMode.TITLE
                                FfiSortMode.TITLE -> FfiSortMode.PROGRESS
                                FfiSortMode.PROGRESS -> FfiSortMode.RECENT
                            }
                        },
                        onSearchChange = { searchQuery = it },
                        onOpenComic = { entry, jumpPage ->
                            scope.launch {
                                repository.openSavedPath(entry.id, entry.sourcePath)
                                    .onSuccess { opened ->
                                        errorMessage = null
                                        activeInitialPage = jumpPage ?: entry.lastPage.toInt()
                                        activeCoverOffset = entry.coverOffset
                                        activeComic = opened
                                    }
                                    .onFailure { err ->
                                        errorMessage = err.message ?: "Unable to open comic."
                                    }
                            }
                        },
                        onPickFiles = { launchComicPicker() },
                        onToggleReadLater = { id ->
                            repository.stateStore.toggleReadLater(id)
                            repository.saveState()
                            refreshState()
                        },
                        onToggleCoverOffset = { id ->
                            repository.stateStore.toggleCoverOffset(id)
                            repository.saveState()
                            refreshState()
                        },
                        onRemoveComic = { entry ->
                            repository.stateStore.removeHistoryEntry(entry.id)
                            repository.deleteLocalFileIfManaged(entry.sourcePath)
                            repository.saveState()
                            refreshState()
                        },
                        onResetStats = {
                            repository.stateStore.resetStats()
                            repository.saveState()
                            refreshState()
                        }
                    )
                } else {
                    ReaderScreen(
                        comic = comic,
                        repository = repository,
                        audioHaptics = audioHaptics,
                        initialPage = activeInitialPage,
                        initialDirection = direction,
                        initialCoverOffset = activeCoverOffset,
                        initialViewMode = viewMode,
                        initialSettings = settings,
                        foldDualPane = foldDualPane,
                        volumeTurnTick = volumeTurnTick,
                        onReaderStateChanged = { open, volumeTurn, keepAwake ->
                            isReaderOpen = open
                            isVolumeTurnEnabled = volumeTurn
                            runOnUiThread {
                                if (keepAwake) {
                                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                } else {
                                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                }
                            }
                        },
                        onSettingsChanged = { updated ->
                            repository.stateStore.updateSettings(updated)
                            repository.saveState()
                        },
                        onViewModeChanged = { next ->
                            repository.stateStore.setViewMode(next)
                            repository.saveState()
                        },
                        onDirectionChanged = { next ->
                            repository.stateStore.setDirection(next)
                            repository.saveState()
                        },
                        onBack = {
                            activeComic = null
                            volumeTurnTick = 0
                            refreshState()
                        }
                    )
                }
                }
            }
        }
    }

    private fun launchComicPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf(
                    "application/vnd.comicbook+zip",
                    "application/zip",
                    "application/pdf",
                    "image/jpeg",
                    "image/png",
                    "image/webp"
                )
            )
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        runCatching {
            filePickerLauncher.launch(Intent.createChooser(intent, "Open .cbz, .pdf, or images"))
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isReaderOpen && isVolumeTurnEnabled) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    // Odd tick = forward (+1)
                    volumeTurnTick = if (volumeTurnTick % 2 == 1) volumeTurnTick + 2 else volumeTurnTick + 1
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    // Even non-zero tick = backward (-1)
                    volumeTurnTick = if (volumeTurnTick % 2 == 0) volumeTurnTick + 2 else volumeTurnTick + 1
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (isReaderOpen && isVolumeTurnEnabled &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        if (::repository.isInitialized) {
            repository.saveState()
            repository.closePdf()
        }
        super.onDestroy()
    }
}
