package com.sharedshoppinglists.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.RemoteViews
import com.sharedshoppinglists.app.R
import com.sharedshoppinglists.app.presentation.MainActivity

class ShoppingListWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        runAsync {
            for (appWidgetId in appWidgetIds) {
                updateAppWidget(context, appWidgetManager, appWidgetId)
            }
        }
    }

    /** Los broadcasts corren en el hilo principal: la DB se lee en otro hilo con goAsync(). */
    private fun runAsync(block: () -> Unit) {
        val pending = goAsync()
        Thread {
            try { block() } finally { pending.finish() }
        }.start()
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE) {
            val productId = intent.getStringExtra("product_id") ?: return
            runAsync {
                WidgetDataHelper.toggleProduct(context, productId)
                // Refresh all widgets (titulo con contador y lista)
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(android.content.ComponentName(context, ShoppingListWidget::class.java))
                ids.forEach { updateAppWidget(context, mgr, it) }
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        // Clean up config when widget is removed
        for (id in appWidgetIds) {
            WidgetConfigActivity.deleteWidgetConfig(context, id)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.sharedshoppinglists.app.TOGGLE_PRODUCT"

        /** Lee la DB: llamar siempre desde un hilo de fondo. */
        fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_shopping_list)

            // Set title with list name
            val listName = WidgetDataHelper.getListName(context, appWidgetId)
            val (pending, total) = WidgetDataHelper.getProductCount(context, appWidgetId)
            val countText = if (total > 0) " ($pending/$total)" else ""
            views.setTextViewText(R.id.widget_title, "🛒 $listName")

            // Title click opens app
            val openAppIntent = Intent(context, MainActivity::class.java)
            val openAppPending = PendingIntent.getActivity(context, appWidgetId, openAppIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_title, openAppPending)

            // Android 12+: la lista va directo en el RemoteViews; antes, por el servicio
            val useCollectionItems = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            if (useCollectionItems) {
                val builder = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
                WidgetDataHelper.getProducts(context, appWidgetId).forEach { p ->
                    builder.addItem(p.id.hashCode().toLong(), widgetItemViews(context, p))
                }
                views.setRemoteAdapter(R.id.widget_list, builder.build())
            } else {
                setServiceAdapter(context, views, appWidgetId)
            }
            views.setEmptyView(R.id.widget_list, R.id.widget_empty)

            // Set up toggle click template
            val toggleIntent = Intent(context, ShoppingListWidget::class.java).apply { action = ACTION_TOGGLE }
            val togglePending = PendingIntent.getBroadcast(context, appWidgetId, toggleIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            views.setPendingIntentTemplate(R.id.widget_list, togglePending)

            appWidgetManager.updateAppWidget(appWidgetId, views)
            if (!useCollectionItems) notifyServiceDataChanged(appWidgetManager, appWidgetId)
        }

        // Unica forma en Android 8-11 (la alternativa nueva es de la API 31)
        @Suppress("DEPRECATION")
        private fun setServiceAdapter(context: Context, views: RemoteViews, appWidgetId: Int) {
            val serviceIntent = Intent(context, ShoppingListWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            views.setRemoteAdapter(R.id.widget_list, serviceIntent)
        }

        @Suppress("DEPRECATION")
        private fun notifyServiceDataChanged(mgr: AppWidgetManager, appWidgetId: Int) =
            mgr.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_list)
    }
}
