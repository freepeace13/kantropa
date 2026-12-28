package dev.kinbasco.karaoke.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

enum class ButtonLook { PLAIN, TONAL, FILLED }

/** Icon button with its label as the screen-reader text and as a long-press tooltip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TipIconButton(
    icon: ImageVector, label: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, look: ButtonLook = ButtonLook.PLAIN,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        val content: @Composable () -> Unit = { Icon(icon, contentDescription = label) }
        when (look) {
            ButtonLook.PLAIN -> IconButton(onClick, modifier, enabled, content = content)
            ButtonLook.TONAL -> FilledTonalIconButton(onClick, modifier, enabled, content = content)
            ButtonLook.FILLED -> FilledIconButton(onClick, modifier, enabled, content = content)
        }
    }
}

/**
 * Bottom sheet inside the area under the video. Material's ModalBottomSheet opens in its own
 * window and dims the video, which must stay visible (media-playback-search §4.1).
 */
@Composable
fun BoxScope.Panel(title: String, onClose: () -> Unit, fill: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onClose)
    Box(
        Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close", onClick = onClose),
    )
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(if (fill) Modifier.fillMaxHeight() else Modifier),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = if (fill) 0.dp else 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TipIconButton(AppIcons.Close, "Close", onClose)
            }
            if (fill) content() else Column(Modifier.verticalScroll(rememberScrollState()), content = content)
        }
    }
}

/** One song: tile, two lines, and whatever goes at the end. */
@Composable
fun SongRow(title: String, detail: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(6.dp)) {
            Box(Modifier.size(64.dp, 36.dp), contentAlignment = Alignment.Center) {
                Icon(AppIcons.Mic, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            Dim(detail, maxLines = 1)
        }
        trailing()
    }
}

@Composable
fun Dim(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) = Text(
    text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = maxLines, overflow = TextOverflow.Ellipsis,
)

/** Marks Filipino text, so screen readers pronounce it as Filipino. */
fun fil(text: String) = AnnotatedString(text, SpanStyle(localeList = LocaleList("fil")))

fun fmt(ms: Long): String {
    val t = ms / 1000
    return "%d:%02d".format(t / 60, t % 60)
}

fun qrBitmap(text: String, size: Int): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2))
    val px = IntArray(size * size) { i -> if (m[i % size, i / size]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
}
