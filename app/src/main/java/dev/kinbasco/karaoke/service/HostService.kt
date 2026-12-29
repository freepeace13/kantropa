package dev.kinbasco.karaoke.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import dev.kinbasco.karaoke.KaraokeApp
import dev.kinbasco.karaoke.R
import dev.kinbasco.karaoke.media.MediaCache
import dev.kinbasco.karaoke.net.NetUtil
import dev.kinbasco.karaoke.net.NetworkMonitor
import dev.kinbasco.karaoke.room.Room
import dev.kinbasco.karaoke.server.RoomServer
import dev.kinbasco.karaoke.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The running room, shared between the service (owner) and the UI. */
object RoomRuntime {
    private val _room = MutableStateFlow<Room?>(null)
    val room: StateFlow<Room?> = _room
    internal fun set(r: Room?) { _room.value = r }

    /** Addresses Guests can use, Wi-Fi first (wifi-mode-mvp §3). Empty: mobile data only. */
    private val _endpoints = MutableStateFlow<List<NetUtil.Endpoint>>(emptyList())
    val endpoints: StateFlow<List<NetUtil.Endpoint>> = _endpoints
    internal fun setEndpoints(e: List<NetUtil.Endpoint>) { _endpoints.value = e }
}

/**
 * Foreground service that keeps the room alive while the screen is off or the app is in the
 * background: a partial wake lock, a low-latency Wi-Fi lock, and the embedded servers
 * (media-playback-search §9 "Host app sent to the background").
 */
class HostService : Service() {
    private var room: Room? = null
    private var server: RoomServer? = null
    private var monitor: NetworkMonitor? = null
    private var monitorJob: kotlinx.coroutines.Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        if (room == null) {
            val app = application as KaraokeApp
            val config = app.config
            config.checkIfOld()
            val r = Room(this, MediaCache.forRoom(cacheDir), config, app::songFailed)
            val s = RoomServer(r)
            s.start()
            room = r
            server = s
            RoomRuntime.set(r)
            acquireLocks()
            val m = NetworkMonitor(this).also { it.start() }
            monitor = m
            monitorJob = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                m.endpoints.collect { RoomRuntime.setEndpoints(it) }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        monitor?.stop()
        RoomRuntime.setEndpoints(emptyList())
        server?.stop()
        room?.close()
        RoomRuntime.set(null)
        room = null
        server = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun acquireLocks() {
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "karaoke:room").apply { setReferenceCounted(false); acquire() }
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(mode, "karaoke:room").apply { setReferenceCounted(false); acquire() }
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Karaoke room", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, HostService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Kantropa room is open")
            .setContentText("Guests on the same Wi-Fi or your hotspot can join")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "End room", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(NOTIF_ID, n)
    }

    companion object {
        private const val CHANNEL = "room"
        private const val NOTIF_ID = 1
        const val ACTION_STOP = "dev.kinbasco.karaoke.STOP"

        fun start(ctx: Context) { ctx.startForegroundService(Intent(ctx, HostService::class.java)) }
        fun stop(ctx: Context) { ctx.startService(Intent(ctx, HostService::class.java).setAction(ACTION_STOP)) }
    }
}
