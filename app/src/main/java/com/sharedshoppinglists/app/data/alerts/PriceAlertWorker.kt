package com.sharedshoppinglists.app.data.alerts

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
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
import com.sharedshoppinglists.app.R
import com.sharedshoppinglists.app.data.local.AppDatabase
import com.sharedshoppinglists.app.data.remote.SepaCatalogClientImpl
import com.sharedshoppinglists.app.presentation.MainActivity
import com.sharedshoppinglists.app.presentation.common.money
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Revisa los productos seguidos y avisa si alguno bajo de precio. El catalogo se actualiza 2 veces por dia. */
class PriceAlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val dao = AppDatabase.getInstance(applicationContext).priceWatchDao()
        val watches = dao.getAll()
        if (watches.isEmpty()) return Result.success()
        val client = SepaCatalogClientImpl(OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build())
        val products = client.getPrecios(watches.map { it.productId }) ?: return Result.retry()
        val current = products.associate { it.id to it.precio }

        val drops = PriceAlertRules.drops(watches, current)
        val now = System.currentTimeMillis()
        current.forEach { (id, price) -> if (price > 0) dao.updatePrice(id, price, now) }
        if (drops.isNotEmpty()) notify(drops)
        return Result.success()
    }

    private fun notify(drops: List<PriceDrop>) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Bajas de precio", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Avisos cuando baja un producto que seguís"
            })
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN, OPEN_PRICE_ALERTS)
        }
        val pending = PendingIntent.getActivity(ctx, 2001, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        fun line(d: PriceDrop) = "${d.watch.nombre} (${d.watch.cadena}): ${money(d.watch.lastPrice)} → ${money(d.newPrice)} (-${d.pct.toInt()}%)"
        val first = drops.first()
        val title = if (drops.size == 1) "Bajó de precio: ${first.watch.nombre}" else "Bajaron ${drops.size} productos que seguís"
        val text = if (drops.size == 1) "${first.watch.cadena}: ${money(first.watch.lastPrice)} → ${money(first.newPrice)} (-${first.pct.toInt()}%)"
                   else drops.take(2).joinToString(" · ") { "${it.watch.nombre} -${it.pct.toInt()}%" }
        val style = NotificationCompat.InboxStyle().also { st -> drops.take(6).forEach { st.addLine(line(it)) } }
        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(if (drops.size == 1) NotificationCompat.BigTextStyle().bigText(line(first)) else style)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) { }
    }

    companion object {
        const val WORK_NAME = "price_alerts"
        const val CHANNEL_ID = "price_alerts"
        const val NOTIFICATION_ID = 4201
        const val EXTRA_OPEN = "open_screen"
        const val OPEN_PRICE_ALERTS = "price_alerts"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<PriceAlertWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
