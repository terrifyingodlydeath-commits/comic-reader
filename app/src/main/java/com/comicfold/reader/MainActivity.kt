package com.comicfold.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.comicfold.reader.data.ComicBook
import com.comicfold.reader.data.ComicRepository
import com.comicfold.reader.ui.screens.LibraryScreen
import com.comicfold.reader.ui.screens.ReaderScreen
import com.comicfold.reader.ui.theme.ComicFoldTheme
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var repository: ComicRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        repository = ComicRepository(applicationContext)

        setContent {
            ComicFoldTheme {
                val scope = rememberCoroutineScope()
                val config = LocalConfiguration.current
                var hasFoldingFeature by remember { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    WindowInfoTracker.getOrCreate(this@MainActivity)
                        .windowLayoutInfo(this@MainActivity)
                        .collectLatest { info ->
                            hasFoldingFeature = info.displayFeatures
                                .filterIsInstance<FoldingFeature>()
                                .isNotEmpty()
                        }
                }

                // Automatically switch to dual-page spread when unfolded or on wide screens
                val autoDualPane = hasFoldingFeature || config.screenWidthDp >= 600

                val sampleBook = remember { repository.builtInSampleComic() }
                var comics by remember { mutableStateOf(listOf(sampleBook)) }
                var activeComic by remember { mutableStateOf<ComicBook?>(null) }
                var errorMessage by remember { mutableStateOf<String?>(null) }

                val openDocumentLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        scope.launch {
                            errorMessage = null
                            repository.openUri(uri)
                                .onSuccess { loaded ->
                                    comics = listOf(loaded) + comics.filterNot { it.id == loaded.id }
                                    activeComic = loaded
                                }
                                .onFailure { err ->
                                    errorMessage = err.message ?: "Failed to open comic file."
                                }
                        }
                    }
                }

                val current = activeComic
                if (current == null) {
                    LibraryScreen(
                        comics = comics,
                        errorMessage = errorMessage,
                        onOpenComic = { book -> activeComic = book },
                        onPickFile = {
                            openDocumentLauncher.launch(
                                arrayOf(
                                    "application/pdf",
                                    "application/vnd.comicbook+zip",
                                    "application/zip",
                                    "application/octet-stream"
                                )
                            )
                        }
                    )
                } else {
                    ReaderScreen(
                        book = current,
                        repository = repository,
                        autoDualPane = autoDualPane,
                        onBack = { activeComic = null }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::repository.isInitialized) {
            repository.closeActive()
        }
    }
}
