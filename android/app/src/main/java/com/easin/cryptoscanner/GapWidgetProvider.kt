package com.easin.cryptoscanner

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object WidgetSummary {
    fun save(context: Context, r: ScanResult, amount: Double, minNet: Double) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val body: String
        val best = r.legit.firstOrNull()
        body = if (best != null) {
            "🔥 ${best.coin}  net +" + String.format(Locale.US, "%.2f", best.netPct) +
            "%  ·  +$" + String.format(Locale.US, "%.2f", best.profitUsdt) + "\n" +
            "${best.buyEx} → ${best.sellEx} (${best.network})\n" +
            "শেষ scan $time · $${amount.toInt()}, net ≥ $minNet%" +
            if (r.legit.size > 1) " · আরও ${r.legit.size - 1}টা সুযোগ অ্যাপে" else ""
        } else {
            "এখন legit gap নেই\n" +
            "শেষ scan $time · $${amount.toInt()}, fee বাদে net ≥ $minNet%\n" +
            "${r.candidates}টা candidate যাচাই হয়েছে, সব fake/অকেজো বাদ"
        }
        context.getSharedPreferences("scanner", Context.MODE_PRIVATE).edit()
            .putString("widget_body", body)
            .putLong("widget_last_scan", System.currentTimeMillis())
            .apply()
    }

    fun saveMessage(context: Context, body: String) {
        context.getSharedPreferences("scanner", Context.MODE_PRIVATE).edit()
            .putString("widget_body", body).apply()
    }

    fun renderAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, GapWidgetProvider::class.java))
        for (id in ids) render(context, manager, id)
    }

    fun render(context: Context, manager: AppWidgetManager, widgetId: Int) {
        val prefs = context.getSharedPreferences("scanner", Context.MODE_PRIVATE)
        val layoutId = context.resources.getIdentifier(
            "widget_layout", "layout", context.packageName)
        val views = RemoteViews(context.packageName, layoutId)
        views.setTextViewText(context.resources.getIdentifier(
                "widget_body", "id", context.packageName),
            prefs.getString("widget_body", "Scan করতে ⟳ চাপ দাও, বা অ্যাপ খোলো।"))

        val openIntent = Intent(context, MainActivity::class.java)
        views.setOnClickPendingIntent(context.resources.getIdentifier(
            "widget_root", "id", context.packageName), PendingIntent.getActivity(
            context, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))

        val refreshIntent = Intent(context, GapWidgetProvider::class.java)
            .setAction(GapWidgetProvider.ACTION_REFRESH)
        views.setOnClickPendingIntent(context.resources.getIdentifier(
            "widget_refresh", "id", context.packageName), PendingIntent.getBroadcast(
            context, 1, refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))

        manager.updateAppWidget(widgetId, views)
    }
}

class GapWidgetProvider : AppWidgetProvider() {
    companion object {
        const val ACTION_REFRESH = "com.easin.cryptoscanner.WIDGET_REFRESH"
        @Volatile var scanning = false
    }

    override fun onEnabled(context: Context) {
        scheduleNext(context)
        startScan(context)
    }

    override fun onDisabled(context: Context) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarm.cancel(refreshPendingIntent(context))
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) WidgetSummary.render(context, manager, id)
        scheduleNext(context)
        val last = context.getSharedPreferences("scanner", Context.MODE_PRIVATE)
            .getLong("widget_last_scan", 0L)
        if (System.currentTimeMillis() - last > 55 * 1000L) {
            startScan(context)
        }
    }

    private fun refreshPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, GapWidgetProvider::class.java)
            .setAction(ACTION_REFRESH)
        return PendingIntent.getBroadcast(
            context, 2, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    // Realtime: next scan ~60s after the previous one. Android may delay
    // background alarms a little to save battery; manual ⟳ is instant.
    private fun scheduleNext(context: Context) {
        try {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + 60 * 1000L,
                refreshPendingIntent(context))
        } catch (e: Exception) { /* widget still refreshes manually */ }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) startScan(context)
    }

    private fun startScan(context: Context) {
        if (scanning) return
        scanning = true
        val pending = goAsync()
        val appContext = context.applicationContext
        WidgetSummary.saveMessage(appContext, "⏳ Scan চলছে… orderbook + deposit/withdraw যাচাই হচ্ছে")
        WidgetSummary.renderAll(appContext)
        Thread {
            try {
                val prefs = appContext.getSharedPreferences("scanner", Context.MODE_PRIVATE)
                val amount = prefs.getString("amount", "1000")?.toDoubleOrNull() ?: 1000.0
                val minNet = prefs.getString("min_net", "1.0")?.toDoubleOrNull() ?: 1.0
                val keys = ApiKeys(
                    prefs.getString("okx_key", "") ?: "",
                    prefs.getString("okx_secret", "") ?: "",
                    prefs.getString("okx_pass", "") ?: "",
                    prefs.getString("bybit_key", "") ?: "",
                    prefs.getString("bybit_secret", "") ?: "")
                val result = Scanner.scan(amount, minNet, keys) { }
                WidgetSummary.save(appContext, result, amount, minNet)
            } catch (e: Exception) {
                WidgetSummary.saveMessage(appContext,
                    "⚠ Scan ব্যর্থ: ${e.message}\nInternet যাচাই করে ⟳ আবার চাপ দাও।")
            } finally {
                scanning = false
                WidgetSummary.renderAll(appContext)
                scheduleNext(appContext)
                pending.finish()
            }
        }.start()
    }
}
