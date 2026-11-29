package com.ammu.namaz

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import org.json.JSONArray

class MainActivity : Activity() {
    class Bridge(private val c: Context) {
        @JavascriptInterface fun schedule(json: String) { Scheduler.save(c, json) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = mutableListOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(p.toTypedArray(), 1)
        val w = WebView(this)
        setContentView(w)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.settings.setGeolocationEnabled(true)
        w.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(o: String?, cb: GeolocationPermissions.Callback?) { cb?.invoke(o, true, false) }
        }
        w.addJavascriptInterface(Bridge(applicationContext), "Android")
        w.loadUrl("file:///android_asset/index.html")
    }
}

object Scheduler {
    fun save(c: Context, json: String) {
        c.getSharedPreferences("a", 0).edit().putString("s", json).apply()
        scheduleNext(c)
    }

    fun scheduleNext(c: Context) {
        val arr = try { JSONArray(c.getSharedPreferences("a", 0).getString("s", "[]")) } catch (e: Exception) { return }
        val now = System.currentTimeMillis()
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (k in 0 until arr.length()) {
            val e = arr.getJSONArray(k)
            val t = e.getLong(0)
            if (t > now + 1000) {
                val i = Intent(c, AdhanReceiver::class.java).putExtra("i", e.getInt(1))
                val pi = PendingIntent.getBroadcast(c, 1, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val show = PendingIntent.getActivity(c, 2, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                am.setAlarmClock(AlarmManager.AlarmClockInfo(t, show), pi)
                return
            }
        }
    }
}

class AdhanReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        c.startForegroundService(Intent(c, AdhanService::class.java).putExtra("i", intent.getIntExtra("i", 0)))
        Scheduler.scheduleNext(c)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) { Scheduler.scheduleNext(c) }
}

class AdhanService : Service() {
    private var mp: MediaPlayer? = null
    private val names = arrayOf("ফজর", "যুহর", "আসর", "মাগরিব", "ইশা")

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        val idx = (intent?.getIntExtra("i", 0) ?: 0).coerceIn(0, 4)
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel("adhan", "আজান", NotificationManager.IMPORTANCE_HIGH)
        ch.setSound(null, null)
        nm.createNotificationChannel(ch)
        val stop = PendingIntent.getService(this, 3, Intent(this, AdhanService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 4, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val act = Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_pause), "থামান", stop).build()
        val n = Notification.Builder(this, "adhan")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(names[idx] + " নামাজের আজান")
            .setContentText("নামাজের ওয়াক্ত হয়েছে")
            .setContentIntent(open)
            .addAction(act)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_ALARM)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(1, n)
        mp?.release()
        var file = "azan.mp3"
        if (idx == 0 && (assets.list("")?.contains("azan_fajr.mp3") == true)) file = "azan_fajr.mp3"
        mp = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            assets.openFd(file).use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            setWakeMode(this@AdhanService, PowerManager.PARTIAL_WAKE_LOCK)
            setOnCompletionListener { stopSelf() }
            prepare()
            start()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { mp?.release(); mp = null; super.onDestroy() }
}
