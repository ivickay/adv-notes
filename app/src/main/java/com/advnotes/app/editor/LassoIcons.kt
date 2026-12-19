package com.advnotes.app.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

private fun lines(name: String, width: Float = 2f, draw: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .path(stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = draw)
        .build()

/** A dashed rectangle: the lasso that drags out a box. */
internal val RectLassoIcon: ImageVector by lazy {
    lines("RectLasso") {
        moveTo(3f, 8f); lineTo(3f, 5f); lineTo(6f, 5f)
        moveTo(10.5f, 5f); lineTo(13.5f, 5f)
        moveTo(18f, 5f); lineTo(21f, 5f); lineTo(21f, 8f)
        moveTo(21f, 11.2f); lineTo(21f, 12.8f)
        moveTo(21f, 16f); lineTo(21f, 19f); lineTo(18f, 19f)
        moveTo(13.5f, 19f); lineTo(10.5f, 19f)
        moveTo(6f, 19f); lineTo(3f, 19f); lineTo(3f, 16f)
        moveTo(3f, 12.8f); lineTo(3f, 11.2f)
    }
}

/** A hand-drawn loop with its tail: the freehand lasso. */
internal val FreeLassoIcon: ImageVector by lazy {
    lines("FreeLasso") {
        moveTo(9.5f, 15.6f)
        curveTo(5.2f, 15.2f, 2.6f, 12.6f, 3f, 9.6f)
        curveTo(3.5f, 5.8f, 8f, 3.6f, 13f, 4f)
        curveTo(18f, 4.4f, 21.4f, 7f, 21f, 10.4f)
        curveTo(20.6f, 13.6f, 16.8f, 15.8f, 12.4f, 15.8f)
        curveTo(10f, 15.8f, 8.6f, 16.6f, 8.8f, 18f)
        curveTo(9f, 19.4f, 11f, 19.4f, 11.2f, 17.8f)
        curveTo(11.4f, 16f, 9f, 14.6f, 7.4f, 15.6f)
        curveTo(5.6f, 16.8f, 6.4f, 19.6f, 5f, 20.8f)
    }
}

/** Two boxes side by side, and one above the other: what the split view turns into. */
internal val SideBySideIcon: ImageVector by lazy { lines("SideBySide") { box(3f, 4f, 10.2f, 20f); box(13.8f, 4f, 21f, 20f) } }
internal val StackedIcon: ImageVector by lazy { lines("Stacked") { box(3.5f, 3f, 20.5f, 10.2f); box(3.5f, 13.8f, 20.5f, 21f) } }

private fun PathBuilder.box(l: Float, t: Float, r: Float, b: Float) { moveTo(l, t); lineTo(r, t); lineTo(r, b); lineTo(l, b); close() }
