package com.caloriemate.ai

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate

fun Context.note(channel: String, title: String, text: String): Notification = NotificationCompat.Builder(this, channel).setSmallIcon(R.drawable.ic_note).setColor(0xFFA61C28.toInt())
    .setContentTitle(title).setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
    .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
fun Context.can(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
val Context.canCountSteps get() = Build.VERSION.SDK_INT < 29 || can(Manifest.permission.ACTIVITY_RECOGNITION)

data class Live(val walk: Long, val start: Long, val meters: Double = 0.0, val moving: Double = 0.0, val kcal: Double = 0.0, val speed: Double = 0.0, val fixed: Boolean = false, val gpsOff: Boolean = false)

/** Follows one walk from "start" to "stop", also with the screen off. */
class WalkService : Service(), LocationListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var tracker: Tracker
    private var wake: PowerManager.WakeLock? = null
    private var walk: Walk? = null
    private var ending = false
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == STOP) { finish(); return START_NOT_STICKY }
        if (walk != null || live.value != null) return START_NOT_STICKY
        try {
            ServiceCompat.startForeground(this, 1, note("walk", "হাঁটা চলছে", "GPS খুঁজছে"), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
            val now = System.currentTimeMillis(); tracker = Tracker(app.prefs.kg.takeIf { it > 0 } ?: 65.0); live.value = Live(0, now)
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "caloriemate:walk").apply { acquire(6 * 3600_000L) }
            scope.launch {
                val w = Walk(day = LocalDate.now().toString(), start = now); val row = withContext(Dispatchers.IO) { app.store.addWalk(w) }
                walk = w.copy(id = row); live.value = live.value?.copy(walk = row, gpsOff = !gps().isProviderEnabled(LocationManager.GPS_PROVIDER))
                try { gps().requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 0f, this@WalkService, Looper.getMainLooper()) } catch (e: Exception) { finish() }
            }
        } catch (e: Exception) { live.value = null; stopSelf() }
        return START_NOT_STICKY
    }
    private fun gps() = getSystemService(LocationManager::class.java)
    override fun onLocationChanged(l: Location) {
        val w = walk ?: return; if (ending) return
        // The fix's own clock, so a delayed batch does not look like a sprint.
        val kept = tracker.add(l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy else 20f, l.elapsedRealtimeNanos / 1_000_000)
        live.value = live.value?.copy(meters = tracker.meters, moving = tracker.movingSeconds, kcal = tracker.burned, speed = tracker.speed, fixed = true)
        if (!kept) return
        val lat = tracker.lat; val lon = tracker.lon
        val now = w.copy(seconds = tracker.movingSeconds.toLong(), meters = tracker.meters, kcal = tracker.burned); walk = now
        scope.launch(Dispatchers.IO) { app.store.addPoint(Point(walk = w.id, lat = lat, lon = lon)); app.store.progress(w.id, now.seconds, now.meters, now.kcal) }
        getSystemService(android.app.NotificationManager::class.java).notify(1, note("walk", "হাঁটা চলছে", "${km(now.meters)} · ${bn(now.kcal.toInt())} ক্যালরি"))
    }
    override fun onProviderDisabled(p: String) { live.value = live.value?.copy(gpsOff = true) }
    override fun onProviderEnabled(p: String) { live.value = live.value?.copy(gpsOff = false) }
    @Deprecated("needed below Android 10") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}

    private fun finish() {
        if (ending) return; ending = true
        gps().removeUpdates(this)
        val w = walk
        scope.launch {
            if (w != null) withContext(Dispatchers.IO) { app.store.close(w) }
            app.sync(5); live.value = null; stopSelf()
        }
    }
    override fun onDestroy() { runCatching { gps().removeUpdates(this) }; wake?.takeIf { it.isHeld }?.release(); if (!ending) live.value = null; scope.cancel(); super.onDestroy() }
    companion object {
        const val STOP = "stop"
        val live = MutableStateFlow<Live?>(null)
        fun start(c: Context) = ContextCompat.startForegroundService(c, Intent(c, WalkService::class.java))
        fun stop(c: Context) { c.startService(Intent(c, WalkService::class.java).setAction(STOP)) }
    }
}
/** A walk under 20 m is a slip of the finger and is dropped. */
suspend fun Store.close(w: Walk) { if (w.meters < 20) { dropWalk(w.id); dropPoints(w.id) } else change(w.day) { saveWalk(w.copy(done = true)) } }

/** Counts steps all day with the phone's own low-power counter. */
class StepService : Service(), SensorEventListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var on = false; private var sinceSync = 0
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        try { ServiceCompat.startForeground(this, 2, note("steps", "সারাদিনের কদম গোনা হচ্ছে", "সেটিংস থেকে বন্ধ করা যায়"), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0) } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        val m = getSystemService(SensorManager::class.java); val s = m.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        if (!app.prefs.countSteps || !canCountSteps || s == null) { stopSelf(); return START_NOT_STICKY }
        if (!on) on = m.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL, 30_000_000)
        return START_STICKY
    }
    override fun onSensorChanged(e: SensorEvent) {
        val raw = e.values[0].toLong()
        scope.launch {
            val last = app.prefs.lastRaw; app.prefs.lastRaw = raw
            val n = if (last < 0) 0 else if (raw >= last) raw - last else raw // the counter restarts with the phone
            if (n in 1..50_000) { app.store.change(LocalDate.now().toString()) { steps(LocalDate.now().toString(), n.toInt()) }; sinceSync += n.toInt(); if (sinceSync >= 500) { sinceSync = 0; app.sync(15) } }
        }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onDestroy() { getSystemService(SensorManager::class.java).unregisterListener(this); scope.cancel(); super.onDestroy() }
    companion object {
        fun has(c: Context) = c.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
        fun start(c: Context) { if (c.app.prefs.countSteps && c.canCountSteps) runCatching { ContextCompat.startForegroundService(c, Intent(c, StepService::class.java)) } }
        fun stop(c: Context) { c.stopService(Intent(c, StepService::class.java)); c.app.prefs.lastRaw = -1 }
    }
}
/** Also hears clock and time zone changes, because the nightly alarm is set for a moment, not for a wall clock. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { Reminder.plan(c); if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) { StepService.start(c); TalkService.start(c) } }
}

/** Asks at 23:30 about whatever the day still lacks. Silent when nothing is missing. */
class Reminder : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.app; val day = i.getStringExtra(DAY) ?: return; plan(c)
        if (!app.prefs.remind) return
        val wait = goAsync()
        app.scope.launch {
            try {
                val d = app.store.dayNow(day); val left = missing(app.store.foodList(day).map { it.meal }.toSet(), d?.water ?: 0, d?.sleep ?: 0)
                if (left.isNotEmpty()) show(c, day, left.joinToString(", ") { missingName(it) })
            } finally { wait.finish() }
        }
    }
    private fun show(c: Context, day: String, left: String) {
        val open = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java).putExtra(DAY, day), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = "$left। চাপলে লিখতে পারবেন।"
        c.getSystemService(android.app.NotificationManager::class.java).notify(3, NotificationCompat.Builder(c, "remind").setSmallIcon(R.drawable.ic_note).setColor(0xFFA61C28.toInt())
            .setContentTitle("আজকের হিসাবে বাকি আছে").setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build())
    }
    companion object {
        const val DAY = "day"
        fun plan(c: Context) {
            val at = nextAsk(java.time.LocalDateTime.now()); val m = c.getSystemService(AlarmManager::class.java)
            val go = PendingIntent.getBroadcast(c, 3, Intent(c, Reminder::class.java).putExtra(DAY, at.toLocalDate().toString()), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            if (!c.app.prefs.remind) { m.cancel(go); return }
            val ms = at.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            // Without the exact-alarm right the system may be some minutes late, which still does the job.
            if (Build.VERSION.SDK_INT < 31 || m.canScheduleExactAlarms()) m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, go) else m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, go)
        }
        fun allowed(c: Context) = androidx.core.app.NotificationManagerCompat.from(c).areNotificationsEnabled()
    }
}
