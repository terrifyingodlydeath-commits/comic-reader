package com.comicfold.reader.data

import android.net.Uri

enum class ComicFormat(val label: String) {
    SAMPLE("Sample"),
    CBZ("CBZ"),
    PDF("PDF")
}

data class ComicBook(
    val id: String,
    val title: String,
    val subtitle: String,
    val format: ComicFormat,
    val pageCount: Int,
    val uri: Uri? = null
)

data class FoldPosture(
    val isDualPane: Boolean = false,
    val hingeBoundsPx: Int = 0
)
