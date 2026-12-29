package dev.kinbasco.karaoke.ui

import android.content.pm.ActivityInfo
import android.provider.Settings
import android.view.OrientationEventListener
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * On a phone, turning it sideways is full screen and turning it upright leaves it. The buttons turn the screen
 * themselves and hold it there, until the phone is turned the same way.
 */
enum class Hold { NONE, LANDSCAPE, PORTRAIT }

internal fun isFullScreen(hold: Hold, landscape: Boolean, followsRotation: Boolean): Boolean = when (hold) {
    Hold.LANDSCAPE -> true
    Hold.PORTRAIT -> false
    Hold.NONE -> landscape && followsRotation
}

/** Whether the phone is turned the way [hold] turned the screen. [degrees]: from [OrientationEventListener], -1 lying flat. */
internal fun heldLike(hold: Hold, degrees: Int): Boolean = when (hold) {
    Hold.LANDSCAPE -> degrees in 60..120 || degrees in 240..300
    Hold.PORTRAIT -> degrees in 0..30 || degrees >= 330
    Hold.NONE -> false
}

/** Not on tablets, where landscape is the normal way up, or in split screen, where half a phone is wider than it's tall. */
@Composable
internal fun followsRotation(): Boolean =
    LocalConfiguration.current.smallestScreenWidthDp < 600 && LocalActivity.current?.isInMultiWindowMode != true

/** Turns the screen as [hold] says. [onRelease]: the phone has been turned to match, so it can follow the phone again. */
@Composable
internal fun HoldOrientation(hold: Hold, onRelease: () -> Unit) {
    val activity = LocalActivity.current ?: return
    val release by rememberUpdatedState(onRelease)
    DisposableEffect(activity, hold) {
        activity.requestedOrientation = when (hold) {
            Hold.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Hold.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            Hold.NONE -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        val listener = object : OrientationEventListener(activity) {
            override fun onOrientationChanged(degrees: Int) {
                // With auto-rotate off, letting go would turn the screen straight back.
                val autoRotate = Settings.System.getInt(activity.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
                if (autoRotate && heldLike(hold, degrees)) release()
            }
        }
        if (hold != Hold.NONE) listener.enable()
        onDispose {
            listener.disable()
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

/** While shown, the status and navigation bars are hidden. A swipe from the edge shows them briefly. */
@Composable
internal fun HideSystemBars() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
