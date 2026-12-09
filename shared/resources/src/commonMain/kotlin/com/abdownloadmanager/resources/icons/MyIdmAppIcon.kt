package com.abdownloadmanager.resources.icons

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * MyIDM: our own app mark (D-038), the same drawing as `assets/myidm/myidm-mark.svg`:
 * three download streams merge into one arrow that lands in a tray. Coordinates are those of the 512 px SVG.
 */
val ABDMIcons.MyIdmAppIcon: ImageVector
    get() {
        _myIdmAppIcon?.let { return it }
        val brush = Brush.linearGradient(
            colorStops = arrayOf(
                0f to Color(0xFF10B981),
                1f to Color(0xFF0EA5E9),
            ),
            start = Offset(118f, 104f),
            end = Offset(394f, 432f),
        )
        return ImageVector.Builder(
            name = "MyIdmAppIcon",
            defaultWidth = 48.dp,
            defaultHeight = 48.dp,
            viewportWidth = 336f,
            viewportHeight = 336f,
        ).apply {
            group(translationX = -88f, translationY = -100f) {
                // the three streams
                path(fill = brush) {
                    pill(162f, 150f, 44f, 112f)
                    pill(234f, 104f, 44f, 158f)
                    pill(306f, 174f, 44f, 88f)
                }
                // the arrow head
                path(
                    fill = brush,
                    stroke = brush,
                    strokeLineWidth = 24f,
                    strokeLineJoin = StrokeJoin.Round,
                ) {
                    moveTo(132f, 236f)
                    horizontalLineTo(380f)
                    lineTo(256f, 352f)
                    close()
                }
                // the tray
                path(
                    stroke = brush,
                    strokeLineWidth = 40f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                ) {
                    moveTo(118f, 318f)
                    verticalLineTo(372f)
                    quadTo(118f, 412f, 158f, 412f)
                    horizontalLineTo(354f)
                    quadTo(394f, 412f, 394f, 372f)
                    verticalLineTo(318f)
                }
            }
        }.build().also { _myIdmAppIcon = it }
    }

/** A vertical rectangle with fully rounded ends. */
private fun PathBuilder.pill(x: Float, y: Float, w: Float, h: Float) {
    val r = w / 2
    moveTo(x, y + r)
    arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = x + w, y1 = y + r)
    lineTo(x + w, y + h - r)
    arcTo(r, r, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = x, y1 = y + h - r)
    close()
}

private var _myIdmAppIcon: ImageVector? = null
