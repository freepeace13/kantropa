package dev.kinbasco.karaoke.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The Guest page's icon set, drawn here so the app needs no icon library. */
object AppIcons {
    val Play = icon("Play", Line("M7 4.5v15l12 -7.5z", filled = true))
    val Pause = icon("Pause", Line("M8 5v14M16 5v14", width = 4f))
    val Skip = icon("Skip", Line("M5 5v14l10 -7z", filled = true), Line("M19 5v14"))
    val Qr = icon("Qr", Line("M4 4h6v6h-6zM14 4h6v6h-6zM4 14h6v6h-6zM14 14h2v2M20 14v2M14 20h2M19 19h1v1"))
    val More = icon("More", Line("M12 5v0.01M12 12v0.01M12 19v0.01", width = 3.5f))
    val Find = icon("Find", Line("M4.5 11a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0 -13 0M16 16l4.5 4.5"))
    val Plus = icon("Plus", Line("M12 5v14M5 12h14"))
    val Close = icon("Close", Line("M6 6l12 12M18 6l-12 12"))
    val Bin = icon("Bin", Line("M4 7h16M9 7v-3h6v3M6 7l1 13h10l1 -13M10 11v5M14 11v5"))
    val Sound = icon("Sound", Line("M4 9v6h4l5 4v-14l-5 4zM17 9a4 4 0 0 1 0 6"))
    val People = icon("People", Line("M5.5 8a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0M3 20c0 -4 2.5 -6 6 -6s6 2 6 6M16 5a3.5 3.5 0 0 1 0 6.5M18 14.5c2 0.8 3 2.7 3 5.5"))
    val Mic = icon("Mic", Line("M9 6a3 3 0 0 1 6 0v5a3 3 0 0 1 -6 0zM5 11a7 7 0 0 0 14 0M12 18v3"))
    val Full = icon("Full", Line("M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5"))
    val Down = icon("Down", Line("M6 9l6 6l6 -6"))

    private class Line(val path: String, val width: Float = 2f, val filled: Boolean = false)

    private fun icon(name: String, vararg lines: Line): ImageVector {
        val ink = SolidColor(Color.Black) // Icon() tints it
        val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        for (l in lines) {
            b.addPath(
                pathData = addPathNodes(l.path),
                fill = if (l.filled) ink else null,
                stroke = ink,
                strokeLineWidth = l.width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return b.build()
    }
}
