package dev.kinbasco.karaoke.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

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

/** Whether letting go of a sheet dragged [offset] px down closes it. [velocity]: px/s, positive is down. */
internal fun dragCloses(offset: Float, height: Float, velocity: Float, flingVelocity: Float): Boolean = when {
    offset <= 0f || velocity < -flingVelocity -> false
    else -> velocity > flingVelocity || offset > height * 0.25f
}

/** How far a sheet is dragged down, and what happens when it's let go. */
private class SheetDrag(private val scope: CoroutineScope, private val flingVelocity: Float, private val onClose: () -> Unit) {
    val offset = Animatable(0f)
    var height by mutableIntStateOf(0)

    /** Moves the sheet by [dy], never above its place. Returns the part it used. */
    fun moveBy(dy: Float): Float {
        val from = offset.value
        val to = (from + dy).coerceAtLeast(0f)
        if (to != from) scope.launch(start = CoroutineStart.UNDISPATCHED) { offset.snapTo(to) }
        return to - from
    }

    suspend fun letGo(velocity: Float) {
        if (dragCloses(offset.value, height.toFloat(), velocity, flingVelocity)) {
            offset.animateTo(height.toFloat(), initialVelocity = velocity.coerceAtLeast(0f))
            onClose()
        } else offset.animateTo(0f)
    }

    /** Lists inside the sheet scroll first. Only a finger moves the sheet, not a list still rolling after a fling. */
    val nested = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource) =
            if (source == NestedScrollSource.UserInput && available.y < 0 && offset.value > 0) Offset(0f, moveBy(available.y)) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
            if (source == NestedScrollSource.UserInput && available.y > 0) Offset(0f, moveBy(available.y)) else Offset.Zero

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (offset.value <= 0f) return Velocity.Zero
            letGo(available.y)
            return available
        }
    }
}

/**
 * Bottom sheet that can slide over the lower half of the video. Material's ModalBottomSheet opens in its own
 * window and dims the whole video, which must stay readable (media-playback-search §4.1).
 * Closes with Back, the button, a tap outside ([SheetScrim] and the video), or a drag down.
 * [onDragged]: how far down it is, from 0 (open) to 1 (gone).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.Panel(
    title: String, onClose: () -> Unit, fill: Boolean = false, onDragged: (Float) -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onClose)
    val cramped = WindowInsets.isImeVisible && LocalConfiguration.current.run { orientation == Configuration.ORIENTATION_LANDSCAPE && screenHeightDp < 480 }
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onClose)
    val flingVelocity = with(LocalDensity.current) { 500.dp.toPx() }
    val drag = remember(flingVelocity) { SheetDrag(scope, flingVelocity) { close() } }
    val dragged by rememberUpdatedState(onDragged)
    LaunchedEffect(drag) {
        snapshotFlow { if (drag.height > 0) (drag.offset.value / drag.height).coerceIn(0f, 1f) else 0f }.collect { dragged(it) }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(if (fill) Modifier.fillMaxHeight() else Modifier)
            .onSizeChanged { drag.height = it.height }
            .offset { IntOffset(0, drag.offset.value.roundToInt()) }
            .nestedScroll(drag.nested)
            .draggable(rememberDraggableState { drag.moveBy(it) }, Orientation.Vertical, onDragStopped = { drag.letGo(it) }),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = if (fill) 0.dp else 20.dp)) {
            // Shows that it can be dragged. The Close button does the same for screen readers.
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).size(32.dp, 4.dp).background(MaterialTheme.colorScheme.outline, CircleShape))
            // In a low, wide window (split screen) with the keyboard up, there's room for the text field or this, not both.
            if (!cramped) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TipIconButton(AppIcons.Close, "Close", onClose)
            }
            if (fill) content() else Column(Modifier.verticalScroll(rememberScrollState()), content = content)
        }
    }
}

/** Dims what's behind a [Panel] and closes it. [gone]: from 0 to 1, as the sheet is dragged away. */
@Composable
fun SheetScrim(gone: () -> Float, onClose: () -> Unit) = Box(
    Modifier.fillMaxSize().graphicsLayer { alpha = 1f - gone() }
        .background(Color.Black.copy(alpha = if (CAN_BLUR) 0.4f else 0.6f))
        .clickable(interactionSource = null, indication = null, onClickLabel = "Close", onClick = onClose),
)

/** Android 12 and newer. Older versions ignore Modifier.blur, so sheets dim more there. */
internal val CAN_BLUR = Build.VERSION.SDK_INT >= 31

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
