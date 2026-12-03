package com.creatix.chatmail

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** بيفحص الوارد كل ١٥ دقيقة (أقل مدة يسمح بيها أندرويد) ويطلع إشعار لو فيه كود جديد. */
class CheckWorker(private val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (!MailApi.signedIn(ctx)) return Result.success()
        var failed = false
        for (a in MailApi.accounts(ctx)) {
            try { notifyNew(ctx, a.uid, MailApi.inbox(ctx, a.uid)) } catch (e: Exception) { failed = true }
        }
        return if (failed) Result.retry() else Result.success()
    }

    companion object {
        fun schedule(c: Context) {
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(
                "mail-check", ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<CheckWorker>(15, TimeUnit.MINUTES).build()
            )
        }

        /** بيطلع إشعار لأي كود أحدث من آخر واحد شفناه. */
        fun notifyNew(c: Context, uid: String, items: List<MailItem>) {
            val p = c.getSharedPreferences("mail", Context.MODE_PRIVATE)
            val last = p.getLong("lastSeenAt_$uid", -1L)
            val newest = items.maxOfOrNull { it.at } ?: return
            if (last < 0) { p.edit().putLong("lastSeenAt_$uid", newest).apply(); return }
            val fresh = items.filter { it.at > last && !it.used }
            if (fresh.isEmpty()) return
            p.edit().putLong("lastSeenAt_$uid", newest).apply()
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("codes", "أكواد التحقق", NotificationManager.IMPORTANCE_HIGH))
            val pi = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            fresh.take(3).forEachIndexed { i, m ->
                nm.notify((uid.hashCode() and 0xFFFF) * 10 + i, NotificationCompat.Builder(c, "codes")
                    .setSmallIcon(android.R.drawable.ic_dialog_email)
                    .setContentTitle(if (m.code == MailApi.MASKED) "وصلك كود جديد (افتح التطبيق بالـ PIN)" else "كود جديد: ${m.code}")
                    .setContentText(m.purpose.ifBlank { "كود تحقق من Chatapp" } + " · " + (MailApi.accounts(c).firstOrNull { it.uid == uid }?.email ?: ""))
                    .setContentIntent(pi).setAutoCancel(true).build())
            }
        }
    }
}
