package dev.kinbasco.karaoke.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.kinbasco.karaoke.KaraokeApp
import dev.kinbasco.karaoke.domain.DebugReport
import dev.kinbasco.karaoke.domain.VersionLine
import dev.kinbasco.karaoke.net.NetUtil
import kotlinx.coroutines.delay

/** About, Share the app and feedback: a dialog on the start screen, a [Panel] in a room, so the video stays visible. */

internal const val RELEASES = "https://github.com/freepeace13/kantropa/releases/latest"
private const val DOWNLOAD_PAGE = "https://freepeace13.github.io/kantropa/"
private const val EMAIL = "freepeace13@gmail.com"

/** How long About waits for a check before it offers Update anyway. */
private const val CHECK_MS = 6_000L

private enum class AboutView { INFO, FEEDBACK, LICENSES }

@Composable
fun AboutContent(inRoom: Boolean) {
    var view by rememberSaveable { mutableStateOf(AboutView.INFO) }
    val context = LocalContext.current
    val app = context.applicationContext as KaraokeApp
    val config by app.config.config.collectAsStateWithLifecycle()
    val status by app.config.status.collectAsStateWithLifecycle()
    val songError by app.lastSongError.collectAsStateWithLifecycle()

    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = SystemClock.elapsedRealtime() } }
    // Coming back from Android's Wi-Fi settings, or after hours away.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { now = SystemClock.elapsedRealtime() }
    // Waiting from the start, so Update doesn't flash before the check begins.
    var asked by remember { mutableStateOf(false) }
    var gaveUp by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        app.config.checkIfOld()
        asked = true
        delay(CHECK_MS)
        gaveUp = true
    }

    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    val installed = info.versionName.orEmpty()
    val network = remember(now) {
        when (NetUtil.endpoints(context).firstOrNull()?.mode) {
            NetUtil.Mode.WIFI -> "Wi-Fi"
            NetUtil.Mode.HOTSPOT -> "hotspot"
            null -> "none"
        }
    }
    val report = DebugReport(
        installed, PackageInfoCompat.getLongVersionCode(info), config.revision, status.source, status.validAt,
        Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, network, songError, now,
    )
    val back = { view = AboutView.INFO }
    when (view) {
        AboutView.INFO -> Info(
            VersionLine.of(installed, config.app.latest, status.validAt, now, !gaveUp && (!asked || status.checking), inRoom),
            report, onFeedback = { view = AboutView.FEEDBACK }, onLicenses = { view = AboutView.LICENSES },
        )
        AboutView.FEEDBACK -> SubView("Send feedback", back) { Feedback(report) }
        AboutView.LICENSES -> SubView("Open-source licenses", back) { Licenses() }
    }
}

@Composable
private fun Info(version: VersionLine, report: DebugReport, onFeedback: () -> Unit, onLicenses: () -> Unit) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxWidth()) {
        Text(version.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        when (version.below) {
            VersionLine.Below.UPDATE -> FilledTonalButton(onClick = { openLink(context, uri, RELEASES) }, Modifier.padding(top = 8.dp)) { Text("Update") }
            VersionLine.Below.AFTER_ROOM -> Dim("Update after this room.")
            VersionLine.Below.NOTHING -> Unit
        }
        Spacer(Modifier.height(8.dp))
        report.fields().forEach { (label, value) ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
                Dim(label)
                Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(onClick = {
            copy(context, "Kantropa debug info", report.text())
            // Newer Android versions show their own message.
            if (Build.VERSION.SDK_INT < 33) toast(context, "Copied")
        }, Modifier.fillMaxWidth()) { Text("Copy info") }
        FilledTonalButton(onFeedback, Modifier.fillMaxWidth()) { Text("Send feedback") }
        TextButton(onLicenses, Modifier.fillMaxWidth()) { Text("Open-source licenses") }
        Dim("Not affiliated with YouTube or Google.", Modifier.padding(top = 4.dp))
    }
}

/** Replaces About in place: another window would cover the video. */
@Composable
private fun SubView(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    // About may have been scrolled down, and the scroll position is shared.
    val top = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) { top.bringIntoView() }
    Column(Modifier.fillMaxWidth()) {
        TextButton(onBack, Modifier.bringIntoViewRequester(top)) { Text("Back") }
        Text(
            title, Modifier.padding(bottom = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
        )
        content()
    }
}

/** Nothing is sent from here: the mail app or GitHub's page does that, once the person taps send. */
@Composable
private fun Feedback(report: DebugReport) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    Dim("Both start with your phone's debug info, so the problem is easier to find.")
    Spacer(Modifier.height(8.dp))
    FilledTonalButton(onClick = { sendEmail(context, report) }, Modifier.fillMaxWidth()) { Text("Email") }
    FilledTonalButton(onClick = { openLink(context, uri, report.issueUrl(), shown = DebugReport.ISSUES) }, Modifier.fillMaxWidth()) { Text("GitHub issue") }
    Dim("Issues are public. GitHub receives the debug info when the page opens.")
}

@Composable
private fun Licenses() {
    val context = LocalContext.current
    listOf("NOTICE.txt", "Apache-2.0.txt").forEach { name ->
        val text = remember { context.assets.open("licenses/$name").bufferedReader().use { it.readText() } }
        Text(text, Modifier.padding(bottom = 24.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun ShareContent(inRoom: Boolean) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Above the code: under it, a small screen would hide it from a guest about to scan.
        if (inRoom) Text("To join this room, use Invite guests.", textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
        val qr = remember { qrBitmap(DOWNLOAD_PAGE, 696).asImageBitmap() }
        Image(qr, "QR code to download the Kantropa app", Modifier.size(if (inRoom) 216.dp else 232.dp).clip(RoundedCornerShape(14.dp)))
        Text("For Android phones that will host. Guests don't need it.", textAlign = TextAlign.Center)
        FilledTonalButton(onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Get Kantropa, karaoke for the whole tropa: $DOWNLOAD_PAGE")
            context.startActivity(Intent.createChooser(send, null))
        }) { Text("Share link") }
    }
}

/** For the start screen only. A room uses [Panel]. */
@Composable
fun InfoDialog(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), content = content) },
        confirmButton = { TextButton(onClose) { Text("Close") } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow, // like Panel; the default hides the tonal buttons
    )
}

/** [shown]: the address to show if no browser opens, when [address] is too long to type. */
internal fun openLink(context: Context, uri: UriHandler, address: String, shown: String = address) {
    // Throws if the phone has no browser.
    runCatching { uri.openUri(address) }.onFailure { toast(context, "Couldn't open $shown") }
}

private fun sendEmail(context: Context, report: DebugReport) {
    val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        .putExtra(Intent.EXTRA_EMAIL, arrayOf(EMAIL))
        .putExtra(Intent.EXTRA_SUBJECT, report.feedbackSubject())
        .putExtra(Intent.EXTRA_TEXT, report.feedbackBody())
    try {
        context.startActivity(mail)
    } catch (e: ActivityNotFoundException) {
        copy(context, "Email address", EMAIL)
        toast(context, "No mail app found. Copied $EMAIL")
    }
}

private fun copy(context: Context, label: String, text: String) =
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
