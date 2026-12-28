package dev.kinbasco.karaoke.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.kinbasco.karaoke.domain.ItemState
import dev.kinbasco.karaoke.domain.QueueItem
import dev.kinbasco.karaoke.net.NetUtil
import dev.kinbasco.karaoke.protocol.SearchResultItem
import dev.kinbasco.karaoke.room.Room
import dev.kinbasco.karaoke.room.RoomUiState

/** Contents of the sheets that open under the video (see [Panel]). */

@Composable
fun SearchContent(s: RoomUiState, onSearch: (String) -> Unit, onAdd: (SearchResultItem) -> Unit) {
    var q by remember { mutableStateOf(s.search.query) }
    val focus = LocalFocusManager.current
    // Before a search: songs already sung in this room (still downloaded, so they start fast).
    val sung = s.queue.filter { it.state == ItemState.DONE }.asReversed().distinctBy { it.videoId }
        .map { SearchResultItem(it.videoId, it.title, it.channel, it.durationMs, it.thumbUrl.orEmpty()) }
    val searched = q.isNotBlank() && s.search.query.isNotBlank()
    val results = if (searched) s.search.results else if (q.isBlank()) sung else emptyList()
    OutlinedTextField(
        value = q, onValueChange = { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = CircleShape,
        placeholder = { Text("Song or artist") }, leadingIcon = { Icon(AppIcons.Find, null) },
        trailingIcon = { if (q.isNotEmpty()) TipIconButton(AppIcons.Close, "Clear search", { q = "" }) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { if (q.isNotBlank()) { onSearch(q.trim()); focus.clearFocus() } }),
    )
    Dim(
        when {
            s.search.loading -> "Searching…"
            searched && s.search.error != null -> s.search.error.orEmpty()
            searched && results.isEmpty() -> "No karaoke versions found. Try another title."
            searched -> "Karaoke versions"
            results.isNotEmpty() -> "Sung tonight"
            else -> "Search for a song and we'll find karaoke versions."
        },
        Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
    LazyColumn(contentPadding = PaddingValues(bottom = 72.dp)) {
        items(if (s.search.loading) emptyList() else results, key = { it.videoId }) { r ->
            val queued = s.queue.any { it.videoId == r.videoId && !it.state.finished }
            SongRow(r.title, "${if (queued) "Already in the queue" else r.channel} · ${fmt(r.durationMs)}") {
                TipIconButton(AppIcons.Plus, "Add to queue", { onAdd(r) }, look = ButtonLook.FILLED)
            }
        }
    }
}

/** QR + address (wifi-mode-mvp §3–4): Wi-Fi first, hotspot as fallback, isolation hint. */
@Composable
fun InviteContent(endpoints: List<NetUtil.Endpoint>) {
    val primary = endpoints.firstOrNull()
    if (primary == null) {
        Text("Connect to Wi-Fi or turn on your hotspot so guests can join. The QR code appears here.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
        return
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val qr = remember(primary.url) { qrBitmap(primary.url, 696).asImageBitmap() }
        Image(qr, "QR code to join the room", Modifier.size(232.dp).clip(RoundedCornerShape(14.dp)))
        Text(primary.url.removePrefix("http://").removeSuffix("/"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        endpoints.drop(1).firstOrNull { it.mode != primary.mode }?.let { Dim("Guests on your hotspot: ${it.url}") }
        Text(
            if (primary.mode == NetUtil.Mode.WIFI) "Guests join the same Wi-Fi, then scan. Page won't open? This Wi-Fi may block phones from reaching each other, so turn on your hotspot and have guests join it instead."
            else "Guests join your hotspot first, then scan.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun GuestsContent(s: RoomUiState) {
    if (s.members.isEmpty()) Dim("Nobody has joined yet.")
    s.members.forEach { m ->
        val waiting = s.queue.count { it.addedById == m.id && it.id != s.currentId && !it.state.finished }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) {
                Text(m.name.take(1).uppercase(), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(m.name, fontWeight = FontWeight.SemiBold)
                Dim(if (waiting == 0) "No songs waiting" else if (waiting == 1) "1 song waiting" else "$waiting songs waiting")
            }
        }
    }
}

@Composable
fun SettingsContent(room: Room, s: RoomUiState) {
    var bt by remember(s.btOffsetMs) { mutableFloatStateOf(s.btOffsetMs.toFloat()) }
    val shown = (bt / 10).toInt() * 10
    Row {
        Text("Bluetooth offset", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Text("$shown ms", fontWeight = FontWeight.SemiBold)
    }
    Slider(value = bt, onValueChange = { bt = it }, valueRange = -500f..500f, onValueChangeFinished = { room.setBtOffset(shown) })
    Dim("Raise it until the lyrics on guest screens match the speaker.")
    Spacer(Modifier.height(8.dp))
    SwitchRow("Guests can add songs", s.guestsCanAdd) { room.setPermissions(it, s.guestsCanControl, s.guestCap) }
    SwitchRow("Guests can pause and skip", s.guestsCanControl) { room.setPermissions(s.guestsCanAdd, it, s.guestCap) }
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Songs waiting per guest", Modifier.weight(1f))
        Box {
            FilledTonalButton(onClick = { open = true }) {
                Text(capText(s.guestCap))
                Spacer(Modifier.width(6.dp))
                Icon(AppIcons.Down, null, Modifier.size(18.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                listOf(3, 5, 10, null).forEach { cap ->
                    DropdownMenuItem(
                        text = { Text(capText(cap), color = if (cap == s.guestCap) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                        onClick = { open = false; room.setPermissions(s.guestsCanAdd, s.guestsCanControl, cap) },
                    )
                }
            }
        }
    }
}

private fun capText(cap: Int?) = cap?.toString() ?: "No limit"

@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(on, role = Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SingerContent(item: QueueItem, s: RoomUiState, onSave: (String) -> Unit) {
    var name by remember(item.id) { mutableStateOf(item.singer) }
    Dim(item.title, maxLines = 1)
    FlowRow(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf(item.addedBy) + s.members.map { it.name }).distinct().forEach { n -> SuggestionChip(onClick = { onSave(n) }, label = { Text(n) }) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = name, onValueChange = { name = it.take(32) }, label = { Text("Or type a name") }, singleLine = true, modifier = Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onSave(name) }),
        )
        Button(onClick = { onSave(name) }, modifier = Modifier.height(48.dp)) { Text("Save") }
    }
}
