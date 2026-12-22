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
import kotlinx.coroutines.launch
import com.creatix.chatmail.i18n.I18n
import com.creatix.chatmail.R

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
            AccentPrefs.load(c)
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("codes", I18n.s(R.string.channel_codes), NotificationManager.IMPORTANCE_HIGH))
            val pi = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val unlocked = MailApi.isUnlocked(uid)
            val copyPi = if (unlocked)
                PendingIntent.getBroadcast(c, 1, Intent(c, CopyReceiver::class.java).putExtra("uid", uid), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            else
                PendingIntent.getActivity(c, 2, Intent(c, MainActivity::class.java).putExtra("copy_uid", uid).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            fresh.take(3).forEachIndexed { i, m ->
                nm.notify((uid.hashCode() and 0xFFFF) * 10 + i, NotificationCompat.Builder(c, "codes")
                    .setSmallIcon(R.drawable.ic_rasl_mail_notification)
                    .setColor(AccentPrefs.argb)
                    .setContentTitle(if (m.code == MailApi.MASKED) I18n.s(R.string.notif_masked_code) else I18n.s(R.string.notif_new_code, m.code))
                    .setContentText(m.purpose.ifBlank { I18n.s(R.string.notif_code_fallback) } + " · " + (MailApi.accounts(c).firstOrNull { it.uid == uid }?.email ?: ""))
                    .addAction(0, if (unlocked) I18n.s(R.string.notif_copy_action) else I18n.s(R.string.notif_copy_open_action), copyPi)
                    .setContentIntent(pi).setAutoCancel(true).build())
            }
        }
    }
}

/** نسخ الكود: مسموح بس لو صندوق الوارد مفتوح بالـ PIN دلوقتي (الكود المشفر ما بيتفكش من غير المفتاح). */
object CopyHelper {
    suspend fun copyLatest(c: Context, uid: String): Boolean {
        if (!MailApi.isUnlocked(uid)) return false
        val m = MailApi.inbox(c, uid, 3).firstOrNull { !it.used && it.code != MailApi.MASKED } ?: return false
        val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText("code", m.code)
        clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        cm.setPrimaryClip(clip)
        return true
    }
}

class CopyReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val uid = i.getStringExtra("uid") ?: return
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val ok = try { CopyHelper.copyLatest(c, uid) } catch (_: Exception) { false }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(c, if (ok) I18n.s(R.string.code_copied) else I18n.s(R.string.open_app_pin_first), android.widget.Toast.LENGTH_LONG).show()
            }
            pending.finish()
        }
    }
}

object PendingCopy { @Volatile var uid: String? = null }
