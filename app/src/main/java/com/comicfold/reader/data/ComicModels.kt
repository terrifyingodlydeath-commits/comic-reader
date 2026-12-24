package com.comicfold.reader.data

import android.graphics.Bitmap
import android.graphics.Color
import uniffi.foldcomic_ffi.FfiComicFormat
import uniffi.foldcomic_ffi.FfiNormRect
import uniffi.foldcomic_ffi.FfiPageMeta
import uniffi.foldcomic_ffi.FfiRgb
import uniffi.foldcomic_ffi.FfiRgbaPage
import uniffi.foldcomic_ffi.FoldComicArchive

data class FoldPosture(
    val isDualPane: Boolean = false,
    val hingeBoundsPx: Int = 0
)

/**
 * Unified comic handle backed either by the shared Rust core (sample SVG, CBZ/ZIP, image sets)
 * or Android's hardware-accelerated PdfRenderer for PDF files.
 */
sealed class OpenedComic {
    abstract val id: String
    abstract val title: String
    abstract val format: FfiComicFormat
    abstract val sourcePath: String?
    abstract val accent: FfiRgb
    abstract val pages: List<FfiPageMeta>

    val pageCount: Int get() = pages.size

    data class Rust(
        val archive: FoldComicArchive
    ) : OpenedComic() {
        override val id: String = archive.id()
        override val title: String = archive.title()
        override val format: FfiComicFormat = archive.format()
        override val sourcePath: String? = archive.sourcePath()
        override val accent: FfiRgb = archive.accent()
        override val pages: List<FfiPageMeta> = archive.pages()
    }

    data class Pdf(
        override val id: String,
        override val title: String,
        override val sourcePath: String,
        override val accent: FfiRgb,
        override val pages: List<FfiPageMeta>
    ) : OpenedComic() {
        override val format: FfiComicFormat = FfiComicFormat.IMAGES
    }
}

data class CropBounds(
    val x: Float = 0f,
    val y: Float = 0f,
    val w: Float = 1f,
    val h: Float = 1f
) {
    companion object {
        val FULL = CropBounds()
        fun from(r: FfiNormRect) = CropBounds(r.x, r.y, r.w, r.h)
    }
}

fun FfiRgbaPage.toBitmap(): Bitmap {
    val w = width.toInt().coerceAtLeast(1)
    val h = height.toInt().coerceAtLeast(1)
    val count = w * h
    val argb = IntArray(count)
    val buf = pixels
    var src = 0
    for (i in 0 until count) {
        val r = buf[src].toInt() and 0xFF
        val g = buf[src + 1].toInt() and 0xFF
        val b = buf[src + 2].toInt() and 0xFF
        val a = buf[src + 3].toInt() and 0xFF
        argb[i] = Color.argb(a, r, g, b)
        src += 4
    }
    return Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
}

fun FfiRgb.toComposeColor(): androidx.compose.ui.graphics.Color {
    return androidx.compose.ui.graphics.Color(
        red = r.toInt() and 0xFF,
        green = g.toInt() and 0xFF,
        blue = b.toInt() and 0xFF
    )
}
