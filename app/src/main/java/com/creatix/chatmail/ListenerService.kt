package com.creatix.chatmail

import android.app.*
import android.content.*
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*

/** خدمة شغالة في الخلفية (بإشعار ثابت صغير) بتفحص الوارد كل ٢٠ ثانية، فالكود بيوصل تقريبًا فورًا. */
class ListenerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("listener", getString(R.string.channel_listener), NotificationManager.IMPORTANCE_MIN))
        val n = NotificationCompat.Builder(this, "listener")
            .setSmallIcon(R.drawable.ic_rasl_mail_notification)
            .setContentTitle(getString(R.string.notif_service_title, getString(R.string.app_name)))
            .setContentText(getString(R.string.notif_service_text))
            .setOngoing(true).setPriority(NotificationCompat.PRIORITY_MIN).build()
        try { startForeground(77, n) } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        if (job?.isActive != true) job = scope.launch {
            while (isActive) {
                if (MailApi.signedIn(this@ListenerService)) {
                    for (a in MailApi.accounts(this@ListenerService)) {
                        try { if (DeviceTrust.loadLocal(this@ListenerService, a.uid)) notifyRequests(a.uid) } catch (_: Exception) { }
                        try { CheckWorker.notifyNew(this@ListenerService, a.uid, MailApi.inbox(this@ListenerService, a.uid, 2)) } catch (_: Exception) { }
                    }
                }
                delay(20_000)
            }
        }
        return START_STICKY
    }

    private suspend fun notifyRequests(uid: String) {
        val c = this
        val seen = MailApi.prefs(c).getStringSet("notified_reqs", emptySet()) ?: emptySet()
        val reqs = DeviceTrust.readDoc(c, uid).reqs
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("devices", getString(R.string.channel_devices), NotificationManager.IMPORTANCE_HIGH))
        var upd = seen.toMutableSet()
        for (r in reqs) {
            val key = uid + ":" + r.id + ":" + r.at
            if (key in seen) continue
            fun act(a: String, rc: Int): androidx.core.app.NotificationCompat.Action {
                val pi = PendingIntent.getBroadcast(c, rc + r.id.hashCode(), Intent(c, DeviceActionReceiver::class.java)
                    .putExtra("uid", uid).putExtra("id", r.id).putExtra("act", a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                return androidx.core.app.NotificationCompat.Action.Builder(0, if (a == "ok") getString(R.string.action_accept) else getString(R.string.action_reject), pi).setAuthenticationRequired(true).build()
            }
            val open = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            nm.notify(("dev" + r.id).hashCode(), NotificationCompat.Builder(c, "devices")
                .setSmallIcon(R.drawable.ic_rasl_mail_notification)
                .setContentTitle(getString(R.string.notif_new_device_title))
                .setContentText(r.name + " · رقم التأكيد " + DeviceTrust.checkCode(r.pub))
                .addAction(act("ok", 10)).addAction(act("no", 20))
                .setContentIntent(open).setAutoCancel(true).build())
            upd.add(key)
        }
        if (upd != seen) MailApi.prefs(c).edit().putStringSet("notified_reqs", upd).apply()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        fun start(c: Context) {
            if (!MailApi.signedIn(c)) return
            try { androidx.core.content.ContextCompat.startForegroundService(c, Intent(c, ListenerService::class.java)) } catch (_: Exception) { }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { ListenerService.start(c); CheckWorker.schedule(c) }
}

/** قبول/رفض طلب جهاز جديد من الإشعار (لازم الموبايل يكون مفتوح القفل). */
class DeviceActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val uid = i.getStringExtra("uid") ?: return; val id = i.getStringExtra("id") ?: return; val act = i.getStringExtra("act")
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val msg = try {
                DeviceTrust.loadLocal(c, uid)
                if (act == "ok") {
                    val r = DeviceTrust.readDoc(c, uid).reqs.firstOrNull { it.id == id } ?: throw Exception("الطلب مش موجود")
                    DeviceTrust.approve(c, uid, r); "اتقبل الجهاز الجديد"
                } else { DeviceTrust.reject(c, uid, id); "اتحذف الطلب" }
            } catch (e: Exception) { friendlyError(e, "فشل") }
            (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(("dev" + id).hashCode())
            android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_LONG).show() }
            pending.finish()
        }
    }
}
