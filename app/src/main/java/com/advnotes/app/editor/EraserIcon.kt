package com.advnotes.app.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** A plain rubber with its worn end filled in: the stock icons all look like a pen or a wand. */
internal val EraserIcon: ImageVector by lazy {
    val ink = SolidColor(Color.Black)   // replaced by the toolbar's tint
    ImageVector.Builder("Eraser", 24.dp, 24.dp, 24f, 24f)
        .path(fill = ink) {
            moveTo(8.7f, 7.8f); lineTo(15.2f, 14.3f); lineTo(11f, 18.5f); lineTo(9f, 18.5f); lineTo(4f, 13.5f); lineTo(4f, 12.5f); close()
        }
        .path(stroke = ink, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(13.5f, 3f); lineTo(20f, 9.5f); lineTo(11f, 18.5f); lineTo(9f, 18.5f); lineTo(4f, 13.5f); lineTo(4f, 12.5f); close()
            moveTo(4f, 21.5f); lineTo(20f, 21.5f)
        }
        .build()
}
