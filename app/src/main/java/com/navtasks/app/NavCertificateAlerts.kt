package com.navtasks.app

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** One global daily alarm, not associated with any vessel or task key. */
internal object NavCertificateAlerts {
    private const val CHANNEL = "navtasks-certificates"
    private fun alarm(c: Context) = PendingIntent.getBroadcast(c, 78121,
        Intent(c, CertificateAlarmReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun reschedule(c: Context, settings: NavSettings = NavSettings(c)) {
        val manager = c.getSystemService(AlarmManager::class.java)
        val pending = alarm(c)
        manager.cancel(pending)
        if (!settings.notificationsEnabled) return
        val docs = runCatching { CertificateStore(c).read().documents }.getOrNull() ?: return
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val dates = docs.flatMap { d ->
            d.expiry?.let { listOf(it) + d.reminders.map { lead -> it.minusDays(lead.toLong()) } }.orEmpty()
        }.distinct().filter { it >= today }.sorted()
        val next = dates.map { it.atTime(settings.reminderHour, settings.reminderMinute) }
            .firstOrNull { it > now } ?: return
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (manager.canScheduleExactAlarms()) {
            runCatching { manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending) }
                .onFailure { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending) }
        } else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }
    fun receive(c: Context) {
        val settings = NavSettings(c)
        try {
            val day = LocalDate.now()
            if (!settings.notificationsEnabled ||
                (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) return
            val count = CertificateStore(c).read().documents.count { certDueOn(it, day) }
            val prefs = c.getSharedPreferences("navtasks-certificate-alerts", Context.MODE_PRIVATE)
            if (count == 0 || prefs.getString("lastDay", "") == day.toString()) return
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "NavTasks certificates", NotificationManager.IMPORTANCE_DEFAULT))
            val lang = settings.language
            val pi = PendingIntent.getActivity(c, 78122, Intent(c, MainActivity::class.java)
                .putExtra("openCertificates", true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            nm.notify(78123, Notification.Builder(c, CHANNEL)
                .setSmallIcon(NavNotifications.smallIconForManufacturer(Build.MANUFACTURER))
                .setContentTitle(localized("Мои сертификаты", "My certificates", lang))
                .setContentText(localized("Проверьте сроки документов: ", "Check document expiry: ", lang) + count)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(pi).setAutoCancel(true).build())
            prefs.edit().putString("lastDay", day.toString()).apply()
        } finally { reschedule(c, settings) }
    }
}
class CertificateAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { NavCertificateAlerts.receive(context) }
    }
}
