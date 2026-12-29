package dev.kinbasco.karaoke.ui

import android.content.Context
import android.content.res.Configuration
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.PlayerView
import dev.kinbasco.karaoke.R
import dev.kinbasco.karaoke.domain.ItemState
import dev.kinbasco.karaoke.domain.QueueItem
import dev.kinbasco.karaoke.domain.UpdateNotice
import dev.kinbasco.karaoke.domain.YouTubeConfig
import dev.kinbasco.karaoke.net.NetUtil
import dev.kinbasco.karaoke.playback.HostClock
import dev.kinbasco.karaoke.room.HandoverUi
import dev.kinbasco.karaoke.room.Room
import dev.kinbasco.karaoke.room.RoomUiState
import dev.kinbasco.karaoke.service.RoomRuntime
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** "Next: …" shows for the last 20 s of a song (same on the Guest page, CUE_MS). */
private const val CUE_MS = 20_000L

/** How long the full screen button stays up over a playing song. */
private const val BUTTON_MS = 3_000L

private const val SHARE_APP = "Share the app"
private const val SHARE_TITLE = "Get the Kantropa app"
private const val ABOUT_TITLE = "About Kantropa"

/** What's open over the area under the video. Only one at a time. */
enum class PanelKind { NONE, SEARCH, INVITE, GUESTS, SETTINGS, SINGER, SHARE, ABOUT }

@Composable
fun StartScreen(config: YouTubeConfig, onStart: () -> Unit) {
    val context = LocalContext.current
    val installed = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    var dialog by rememberSaveable { mutableStateOf(PanelKind.NONE) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
        // Only this part scrolls, so the update notice can't push "Start a room" off a small or landscape screen.
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Bottom) {
            UpdateCard(installed, config.app)
            Image(painterResource(R.drawable.logo), "Kantropa", Modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(377f / 63f))
            Spacer(Modifier.height(20.dp))
            Text(fil("Isang speaker, buong tropa."), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Text(
                "Connect to Wi-Fi (or turn on your hotspot) and to your Bluetooth speaker, then start a room. Guests scan a QR code, with nothing to install.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Start a room", style = MaterialTheme.typography.titleMedium) }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { dialog = PanelKind.SHARE }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(SHARE_APP) }
        Spacer(Modifier.height(24.dp))
        // Opens About, without saying so on screen.
        Box(
            Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp).clip(CircleShape)
                .clickable(onClickLabel = "Open About", role = Role.Button) { dialog = PanelKind.ABOUT }.padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { Text("Version $installed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    val close = { dialog = PanelKind.NONE }
    when (dialog) {
        PanelKind.ABOUT -> InfoDialog(ABOUT_TITLE, close) { AboutContent(inRoom = false) }
        PanelKind.SHARE -> InfoDialog(SHARE_TITLE, close) { ShareContent(inRoom = false) }
        else -> Unit
    }
}

/** Tells the host about a newer version. "Later" hides it for 7 days, or until the next version. */
@Composable
private fun UpdateCard(installed: String, app: YouTubeConfig.AppVersions) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val prefs = remember { context.getSharedPreferences("updates", Context.MODE_PRIVATE) }
    var laterVersion by remember { mutableStateOf(prefs.getString("laterVersion", null)) }
    var laterAt by remember { mutableStateOf(if (prefs.contains("laterAt")) prefs.getLong("laterAt", 0) else null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // The app can stay in memory for days, so the 7 days are worked out again each time it comes to the front.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { now = System.currentTimeMillis() }
    val notice = UpdateNotice.of(installed, app, laterVersion, laterAt, now) ?: return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp)) {
            Text(
                when (notice) {
                    is UpdateNotice.Available -> "New version available. Want to update?"
                    UpdateNotice.Needed -> "Update needed"
                },
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when (notice) {
                    is UpdateNotice.Available -> "Version ${notice.version}. Opens GitHub to download it."
                    UpdateNotice.Needed -> "Songs may not load in this version. Opens GitHub to download the new one."
                },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            // Wraps, so large text can't push a button out of the card.
            FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (notice is UpdateNotice.Available) TextButton(onClick = {
                    now = System.currentTimeMillis() // or the saved time would be ahead of it, and the card would stay
                    laterAt = now
                    laterVersion = notice.version
                    prefs.edit().putString("laterVersion", notice.version).putLong("laterAt", now).apply()
                }) { Text("Later") }
                FilledTonalButton(onClick = { openLink(context, uri, RELEASES) }) { Text("Update now") }
            }
        }
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
fun RoomScreen(room: Room, onEnd: () -> Unit) {
    val s by room.ui.collectAsStateWithLifecycle()
    val endpoints by RoomRuntime.endpoints.collectAsStateWithLifecycle()
    // A new room opens on the QR code, since nobody has joined yet.
    var panel by rememberSaveable { mutableStateOf(if (s.members.isEmpty() && s.queue.isEmpty()) PanelKind.INVITE else PanelKind.NONE) }
    var singerFor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmEnd by rememberSaveable { mutableStateOf(false) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val follows = followsRotation()
    var hold by rememberSaveable { mutableStateOf(Hold.NONE) }
    val full = isFullScreen(hold, landscape, follows)
    fun setFull(on: Boolean) { hold = if (on) Hold.LANDSCAPE else if (follows) Hold.PORTRAIT else Hold.NONE }
    val snackbar = remember { SnackbarHostState() }
    // Held here so the queue keeps its place while full screen takes it out of the composition.
    val queueScroll = rememberLazyListState()
    val scope = rememberCoroutineScope()

    fun notify(text: String, action: String, onAction: () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(text, action, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) onAction()
        }
    }
    LaunchedEffect(s.message) {
        s.message?.let { snackbar.showSnackbar(it); room.clearMessage() }
    }

    // Gone once it has no button left: committed, with no other song to sing first.
    val card = s.handover?.takeIf { !it.committed || s.upcoming().isNotEmpty() }
    val close = { panel = PanelKind.NONE }
    var sheetGone by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(panel) { sheetGone = 0f }
    val dragged = { gone: Float -> sheetGone = gone }
    val topBar: @Composable () -> Unit = {
        TopBar(s, endpoints, onOpen = { panel = it }, onEnd = { confirmEnd = true })
    }
    val lower: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier) {
            // Only what's under the video: the lyrics stay sharp.
            Box(if (panel != PanelKind.NONE) Modifier.blur(10.dp) else Modifier) {
                RoomContent(
                    room, s, queueScroll,
                    onSettings = { panel = PanelKind.SETTINGS },
                    onAdd = { panel = PanelKind.SEARCH },
                    onSinger = { singerFor = it; panel = PanelKind.SINGER },
                    onRemove = { item -> if (room.hostRemove(item.id)) notify("Removed ${item.title}", "Undo") { room.hostRestore(item.id) } },
                )
            }
            if (panel != PanelKind.NONE) SheetScrim({ sheetGone }, close)
            else if (card != null) HandoverCard(room, s, card, Modifier.align(Alignment.BottomCenter))
        }
    }
    // Its own layer, because it can reach over the video. Messages are here too, to stay above it.
    val sheet: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize()) {
            when (panel) {
                PanelKind.NONE -> Unit
                PanelKind.SEARCH -> Panel("Add a song", close, fill = true, onDragged = dragged) {
                    SearchContent(s, onSearch = room::hostSearch) { r ->
                        room.hostAdd(r)?.let { id ->
                            notify("Added ${r.title}", "Set singer") {
                                setFull(false) // the message can still be up in full screen, where sheets don't show
                                singerFor = id
                                panel = PanelKind.SINGER
                            }
                        }
                    }
                }
                PanelKind.INVITE -> Panel("Invite guests", close, onDragged = dragged) { InviteContent(endpoints) }
                PanelKind.GUESTS -> Panel("In the room", close, onDragged = dragged) { GuestsContent(s) }
                PanelKind.SETTINGS -> Panel("Room settings", close, onDragged = dragged) { SettingsContent(room, s) }
                PanelKind.SHARE -> Panel(SHARE_TITLE, close, onDragged = dragged) { ShareContent(inRoom = true) }
                PanelKind.ABOUT -> Panel(ABOUT_TITLE, close, onDragged = dragged) { AboutContent(inRoom = true) }
                PanelKind.SINGER -> {
                    val item = s.queue.firstOrNull { it.id == singerFor }
                    if (item == null) LaunchedEffect(singerFor) { close() }
                    else Panel("Who's singing?", close, onDragged = dragged) { SingerContent(item, s) { room.hostSetSinger(item.id, it); close() } }
                }
            }
            val lift = if (panel == PanelKind.NONE && card == null) 84.dp else 8.dp // clear of "Add a song"
            SnackbarHost(snackbar, Modifier.align(if (card != null && panel == PanelKind.NONE) Alignment.TopCenter else Alignment.BottomCenter).padding(bottom = lift))
        }
    }

    // Only on a phone does the screen follow it. On a tablet the hold lasts until the button or Back.
    HoldOrientation(hold) { if (follows) hold = Hold.NONE }
    if (full) {
        HideSystemBars()
        BackHandler { setFull(false) }
    }
    RoomLayout(
        full = full,
        landscape = landscape,
        topBar = topBar,
        stage = {
            Stage(
                room, s, full, onFull = { on -> if (on) panel = PanelKind.NONE; setFull(on) },
                // A sheet that was open when the phone was turned waits, and is back once it's upright.
                onTap = if (panel != PanelKind.NONE && !full) ({ panel = PanelKind.NONE }) else null,
            ) {
                if (full) SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 8.dp))
            }
        },
        lower = { lower(Modifier.fillMaxSize()) },
        sheetOpen = panel != PanelKind.NONE,
        sheet = sheet,
    )

    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text("End the room?") },
            text = { Text("The music stops and everyone is disconnected. The queue is cleared.") },
            confirmButton = {
                Button(
                    onClick = { confirmEnd = false; onEnd() },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                ) { Text("End room") }
            },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("Keep singing") } },
        )
    }
}

/** The video's height while the keyboard is up: [minLower] is kept for the sheet, as long as the video gets [minStage]. */
internal fun stageHeight(ideal: Int, space: Int, minLower: Int, minStage: Int): Int =
    minOf(ideal, maxOf(space - minLower, minStage)).coerceIn(0, space)

/** How far a sheet can reach up over the video: the top half stays clear, for the lyrics. */
internal fun sheetOverlap(stageHeight: Int, landscape: Boolean, keyboard: Boolean): Int = if (landscape || keyboard) 0 else stageHeight / 2

/**
 * Top bar, video, and everything else: stacked in portrait, video beside the rest in landscape, only the video in
 * full screen. The video keeps its place in the composition in all three, so its surface survives the change and
 * the song plays on. Moving it between a Row and a Column would create a new surface.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoomLayout(
    full: Boolean, landscape: Boolean, topBar: @Composable () -> Unit, stage: @Composable () -> Unit, lower: @Composable () -> Unit,
    sheetOpen: Boolean, sheet: @Composable () -> Unit,
) {
    // On a small phone the keyboard leaves almost nothing under the video. So the top bar goes and the video shrinks.
    val keyboard = WindowInsets.isImeVisible && !full
    Layout(
        contents = listOf({ if (!full && !keyboard) topBar() }, stage, { if (!full) lower() }, { if (!full) sheet() }),
        modifier = Modifier.fillMaxSize().then(if (full) Modifier.background(Color.Black) else Modifier.safeDrawingPadding()),
    ) { (topBars, stages, lowers, sheets), constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val top = topBars.map { it.measure(Constraints(minWidth = w, maxWidth = w, maxHeight = h)) }
        val y = top.maxOfOrNull { it.height } ?: 0
        val rest = (h - y).coerceAtLeast(0)
        val stageW = if (landscape && !full) w / 2 else w
        val ideal = (stageW * 9 / 16).coerceAtMost(rest)
        val stageH = when {
            full -> h
            keyboard && !landscape -> stageHeight(ideal, rest, minLower = 200.dp.roundToPx(), minStage = 80.dp.roundToPx())
            else -> ideal
        }
        val video = stages.map { it.measure(Constraints.fixed(stageW, stageH)) }
        val lowerSize = if (landscape) Constraints.fixed(w - stageW, rest) else Constraints.fixed(w, rest - stageH)
        val under = lowers.map { it.measure(lowerSize) }
        val overlap = if (sheetOpen) sheetOverlap(stageH, landscape, keyboard) else 0 // or messages would cover the video
        val over = sheets.map { it.measure(Constraints.fixed(lowerSize.maxWidth, lowerSize.maxHeight + overlap)) }
        layout(w, h) {
            top.forEach { it.placeRelative(0, 0) }
            video.forEach { it.placeRelative(0, y) }
            under.forEach { if (landscape) it.placeRelative(stageW, y) else it.placeRelative(0, y + stageH) }
            over.forEach { if (landscape) it.placeRelative(stageW, y) else it.placeRelative(0, y + stageH - overlap) }
        }
    }
}

@Composable
private fun TopBar(s: RoomUiState, endpoints: List<NetUtil.Endpoint>, onOpen: (PanelKind) -> Unit, onEnd: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Room ${s.roomCode}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            when (endpoints.firstOrNull()?.mode) {
                NetUtil.Mode.WIFI -> Dim("On Wi-Fi")
                NetUtil.Mode.HOTSPOT -> Dim("On your hotspot")
                null -> Text("Not on Wi-Fi: guests can't join", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, maxLines = 1)
            }
        }
        TextButton(onClick = { onOpen(PanelKind.GUESTS) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
            Icon(AppIcons.People, "Guests")
            Spacer(Modifier.width(6.dp))
            Text("${s.members.size}")
        }
        TipIconButton(AppIcons.Qr, "Invite guests", { onOpen(PanelKind.INVITE) })
        Box {
            TipIconButton(AppIcons.More, "More options", { menu = true })
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Room settings") }, onClick = { menu = false; onOpen(PanelKind.SETTINGS) })
                DropdownMenuItem(text = { Text(SHARE_APP) }, onClick = { menu = false; onOpen(PanelKind.SHARE) })
                DropdownMenuItem(text = { Text("About") }, onClick = { menu = false; onOpen(PanelKind.ABOUT) })
                DropdownMenuItem(text = { Text("End room", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; onEnd() })
            }
        }
    }
}

// ------------------------------------------------------------ video, "Next" cue and countdown

/** Seconds until a [HostClock] time, updated while shown. Null while on hold. */
@Composable
private fun secondsUntil(startsAtMs: Double?): Int? {
    if (startsAtMs == null) return null
    fun left() = ceil((startsAtMs - HostClock.now()) / 1000).toInt()
    var secs by remember(startsAtMs) { mutableIntStateOf(left()) }
    LaunchedEffect(startsAtMs) { while (true) { secs = left(); delay(200) } }
    return secs
}

private fun RoomUiState.current(): QueueItem? = queue.firstOrNull { it.id == currentId }
private fun RoomUiState.upcoming(): List<QueueItem> = queue.filter { it.id != currentId && !it.state.finished }

/** Whether a screen reader such as TalkBack is exploring by touch. */
@Composable
private fun touchExploration(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var on by remember { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        manager.addTouchExplorationStateChangeListener(listener)
        on = manager.isTouchExplorationEnabled
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return on
}

@Composable
private fun Stage(
    room: Room, s: RoomUiState, full: Boolean, onFull: (Boolean) -> Unit,
    onTap: (() -> Unit)?, // closes the open sheet: the video is outside it
    overlay: @Composable BoxScope.() -> Unit,
) {
    val cur = s.current()
    val next = s.upcoming().firstOrNull()
    val left = s.durationMs - s.positionMs
    // The button would cover lyrics, so while a song plays it shows only for a moment: at first, and after a tap.
    val playing = s.status == "PLAYING" && s.handover == null && cur != null
    var taps by remember { mutableIntStateOf(0) }
    var justShown by remember { mutableStateOf(true) }
    // With a screen reader it stays up, and Android's "Time to take action" setting can lengthen the moment.
    val exploring = touchExploration()
    val accessibility = LocalAccessibilityManager.current
    var focused by remember { mutableStateOf(false) } // by keyboard or D-pad: don't take it from under them
    LaunchedEffect(playing, full, taps, exploring, focused) {
        justShown = true
        if (playing && !exploring && !focused) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(BUTTON_MS, containsIcons = true, containsControls = true) ?: BUTTON_MS)
            justShown = false
        }
    }
    // In full screen only the black background runs under the camera cutout: the video, text and buttons stay clear.
    val clear = if (full) Modifier.safeDrawingPadding() else Modifier
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx -> PlayerView(ctx).apply { useController = false; player = room.player.exo } },
            onRelease = { it.player = null },
            // Outside full screen the cutout is already padded for, so this adds nothing.
            modifier = Modifier.displayCutoutPadding().fillMaxSize(),
        )
        val h = s.handover
        if (h != null && cur != null) {
            val secs = secondsUntil(h.startsAtMs)
            Cover(clear) {
                Text("Pass the mic to ${cur.singer}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(cur.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        secs == null -> "Waiting for you to start"
                        secs > 0 -> "Starts in $secs"
                        cur.state == ItemState.READY -> "Starting…"
                        else -> "Preparing ${cur.progress}%"
                    },
                )
                // The card with these buttons is under the video, so full screen needs its own.
                // Once the countdown is committed there's nothing left to press.
                if (full && !h.committed) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = room::startNow) { Text("Start now") }
                    FilledTonalButton(onClick = { if (secs == null) room.resumeHandover() else room.holdHandover() }) { Text(if (secs == null) "Resume" else "Wait") }
                }
            }
        } else if (cur == null) {
            Cover(clear) {
                Text(fil("Walang gustong kumanta? Himala."), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text("Add a song to get going.")
            }
        } else if (next != null && s.durationMs > 0 && left in 1..CUE_MS) {
            Surface(
                color = Color(0xE80B0C12), contentColor = Color.White, shape = RoundedCornerShape(10.dp),
                modifier = Modifier.align(Alignment.TopStart).then(clear).padding(12.dp).widthIn(max = 300.dp),
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text("Next: ${next.title}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Singer: ${next.singer} · in ${(left + 999) / 1000}s", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        // Only there while the button is hidden, so it's never a second, unnamed thing to focus beside it.
        // Drawn over the "Next" cue, so a tap there counts too.
        if (onTap != null) {
            Box(Modifier.fillMaxSize().semantics { contentDescription = "Video" }.clickable(interactionSource = null, indication = null, onClickLabel = "Close", onClick = onTap))
        } else if (playing && !justShown) {
            Box(Modifier.fillMaxSize().semantics { contentDescription = "Video" }.clickable(interactionSource = null, indication = null, onClickLabel = "Show the full screen button") { justShown = true; taps++ })
        }
        // Enter on "Video" removes that target, so hand its focus to the button. Does nothing after a touch.
        val buttonFocus = remember { FocusRequester() }
        LaunchedEffect(taps) { if (taps > 0) buttonFocus.requestFocus() }
        if (!playing || justShown) Box(Modifier.align(if (full) Alignment.TopEnd else Alignment.BottomEnd).then(clear).padding(if (full) 12.dp else 4.dp).onFocusChanged { focused = it.hasFocus }) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                TipIconButton(
                    if (full) AppIcons.Close else AppIcons.Full, if (full) "Exit full screen" else "Full screen", { onFull(!full) },
                    Modifier.focusRequester(buttonFocus).background(Color(0x990B0C12), CircleShape),
                )
            }
        }
        overlay()
    }
}

@Composable
private fun Cover(clear: Modifier, content: @Composable () -> Unit) {
    Surface(color = Color(0xF00B0C12), contentColor = Color.White, modifier = Modifier.fillMaxSize()) {
        Column(
            clear.padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) { content() }
    }
}

@Composable
private fun HandoverCard(room: Room, s: RoomUiState, h: HandoverUi, modifier: Modifier) {
    val cur = s.current() ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), shadowElevation = 8.dp, modifier = modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Is ${cur.singer} ready?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!h.committed) {
                val held = h.startsAtMs == null
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = room::startNow, modifier = Modifier.weight(1f).height(48.dp)) { Text("Start now") }
                    FilledTonalButton(onClick = { if (held) room.resumeHandover() else room.holdHandover() }, modifier = Modifier.weight(1f).height(48.dp)) {
                        Text(if (held) "Resume" else "Wait")
                    }
                }
            }
            if (s.upcoming().isNotEmpty()) {
                TextButton(onClick = room::singLater, modifier = Modifier.fillMaxWidth()) { Text("Not here? Sing after the next song") }
            }
        }
    }
}

// ------------------------------------------------------------ now playing and queue

@Composable
private fun RoomContent(
    room: Room, s: RoomUiState, queueScroll: LazyListState, onSettings: () -> Unit, onAdd: () -> Unit, onSinger: (String) -> Unit, onRemove: (QueueItem) -> Unit,
) {
    val cur = s.current()
    val playing = s.status == "PLAYING" || s.status == "BUFFERING"
    Box(Modifier.fillMaxSize()) {
        Column {
            LinearProgressIndicator(
                progress = { if (s.durationMs > 0 && s.status != "IDLE") (s.positionMs.toFloat() / s.durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(), trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, drawStopIndicator = {},
            )
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cur?.title ?: "Nothing playing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (cur != null) Dim("Singing: ${cur.singer}", Modifier.clickable(onClickLabel = "Change singer") { onSinger(cur.id) }, maxLines = 1)
                }
                if (s.status != "IDLE") Dim("${fmt(s.positionMs)} / ${fmt(s.durationMs)}")
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
            ) {
                TipIconButton(AppIcons.Sound, "Sound sync and room settings", onSettings, look = ButtonLook.TONAL)
                TipIconButton(
                    if (playing) AppIcons.Pause else AppIcons.Play, if (playing) "Pause" else "Play",
                    { room.control(if (playing) "PAUSE" else "PLAY") }, Modifier.size(60.dp), enabled = cur != null, look = ButtonLook.FILLED,
                )
                TipIconButton(AppIcons.Skip, "Skip song", { room.control("SKIP") }, enabled = cur != null, look = ButtonLook.TONAL)
            }
            HorizontalDivider()
            QueueList(s, queueScroll, onSinger, onRemove)
        }
        ExtendedFloatingActionButton(
            onClick = onAdd, icon = { Icon(AppIcons.Plus, null) }, text = { Text("Add a song", fontWeight = FontWeight.Bold) },
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueList(s: RoomUiState, scroll: LazyListState, onSinger: (String) -> Unit, onRemove: (QueueItem) -> Unit) {
    val list = s.upcoming()
    // When each song starts: what's left now, plus a countdown and a song length for every one before it.
    var wait = if (s.status == "IDLE") s.current()?.durationMs ?: 0L else (s.durationMs - s.positionMs).coerceAtLeast(0)
    val waits = list.map { q -> wait += Room.HANDOVER_MS; val w = wait; wait += q.durationMs; q.id to w }.toMap()
    LazyColumn(state = scroll, contentPadding = PaddingValues(start = 16.dp, end = 8.dp, bottom = 88.dp)) {
        item(key = "title") {
            Row(Modifier.padding(top = 12.dp, bottom = 4.dp)) {
                Text("Up next", fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Dim(if (list.isEmpty()) "" else if (list.size == 1) "1 song" else "${list.size} songs")
            }
        }
        if (list.isEmpty()) item(key = "empty") { Dim("Nothing waiting. Tap Add a song.", Modifier.padding(vertical = 12.dp)) }
        items(list, key = { it.id }) { q ->
            // Never confirmed: the row goes when the queue changes, so Undo brings back a fresh one.
            val swipe = rememberSwipeToDismissBoxState(confirmValueChange = { if (it == SwipeToDismissBoxValue.EndToStart) onRemove(q); false })
            SwipeToDismissBox(
                state = swipe,
                enableDismissFromStartToEnd = false,
                backgroundContent = {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.onError, RoundedCornerShape(12.dp)).padding(end = 16.dp), contentAlignment = Alignment.CenterEnd) {
                        Icon(AppIcons.Bin, null, tint = MaterialTheme.colorScheme.error)
                    }
                },
            ) {
                val min = ((waits[q.id] ?: 0L) / 60_000.0).roundToInt()
                val whenText = when {
                    q.state == ItemState.DOWNLOADING -> "Preparing ${q.progress}%"
                    min < 1 -> "in under a minute"
                    else -> "in about $min min"
                }
                SongRow(
                    q.title, "${q.singer} · $whenText",
                    Modifier.background(MaterialTheme.colorScheme.surface).clickable(onClickLabel = "Change singer") { onSinger(q.id) },
                ) { TipIconButton(AppIcons.Bin, "Remove", { onRemove(q) }) }
            }
        }
    }
}
