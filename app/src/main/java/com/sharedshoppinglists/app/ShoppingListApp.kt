package com.sharedshoppinglists.app

import android.app.Application
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.sharedshoppinglists.app.data.sync.OfflineSyncManager
import com.sharedshoppinglists.app.data.sync.SyncWorker
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidApp
class ShoppingListApp : Application() {

    @Inject
    lateinit var offlineSyncManager: OfflineSyncManager

    @Inject
    lateinit var database: com.sharedshoppinglists.app.data.local.AppDatabase

    @Inject
    lateinit var catalogClient: com.sharedshoppinglists.app.data.remote.SepaCatalogClient

    override fun onCreate() {
        super.onCreate()
        // Real-time sync when network comes back
        offlineSyncManager.startObserving(
            CoroutineScope(SupervisorJob() + Dispatchers.IO)
        )
        // Periodic background sync via WorkManager
        schedulePeriodicSync()
        com.sharedshoppinglists.app.data.alerts.PriceAlertWorker.schedule(this)
        // Tarjetas / Afinidad / Medios de pago -> Mis bancos y promos (una sola vez)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                com.sharedshoppinglists.app.data.local.PromoMigration.run(this@ShoppingListApp, database, catalogClient,
                    com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid)
            }
        }
    }

    private fun schedulePeriodicSync() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val syncRequest = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            SyncWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            syncRequest
        )
    }
}