package com.arish.admin

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.arish.admin.core.AdminException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Looks for new orders about every 15 minutes (the shortest interval Android allows). */
class OrderWatcher(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as ArishApp
        if (app.store.credentials == null || !app.store.notify) return@withContext Result.success()
        try {
            val orders = app.api.orders().orders
            val newest = orders.maxOfOrNull { it.id } ?: return@withContext Result.success()
            val seen = app.store.lastSeenOrder
            val fresh = orders.filter { it.id > seen }
            if (seen > 0 && fresh.isNotEmpty()) notify(fresh.size, fresh.take(5).joinToString("\n") { "${it.customer} · ${it.total} · ${it.booksSummary}" })
            app.store.lastSeenOrder = maxOf(seen, newest)
        } catch (e: AdminException.BadCredentials) {
            // Password was changed: stop trying, the app asks for it on next open.
            app.store.credentials = null
        } catch (_: Exception) {
            // Offline or site busy: the next run will catch up.
        }
        Result.success()
    }

    private fun notify(count: Int, lines: String) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, ArishApp.CHANNEL)
            .setSmallIcon(R.drawable.ic_notify).setColor(0xFF0C1C54.toInt())
            .setContentTitle(if (count == 1) "New order" else "$count new orders")
            .setContentText(lines.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open).setAutoCancel(true).build()
        NotificationManagerCompat.from(ctx).notify(1, n)
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<OrderWatcher>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("orders", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
