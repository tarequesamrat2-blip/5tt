package com.example.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R

interface AlertNotifier {
    fun notifyMarketAlert(title: String, message: String, alertId: Int)
}

class AndroidAlertNotifier(context: Context) : AlertNotifier {
    private val appContext = context.applicationContext

    init {
        ensureChannel()
    }

    private fun ensureChannel() {
        try {
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Market & Price Alerts",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Real-time watchlist price targets and market condition alerts."
                }
                nm.createNotificationChannel(channel)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to initialize notification channel: ${e.message}")
        }
    }

    override fun notifyMarketAlert(title: String, message: String, alertId: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        try {
            val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(appContext).notify(alertId, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification blocked by OS permission: ${e.message}")
        } catch (e: Exception) {
            Log.w(TAG, "Notification dispatch failed: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "AndroidAlertNotifier"
        private const val CHANNEL_ID = "nexus_market_alerts"
    }
}
