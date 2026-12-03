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
        nm.createNotificationChannel(NotificationChannel("listener", "استقبال الأكواد", NotificationManager.IMPORTANCE_MIN))
        val n = NotificationCompat.Builder(this, "listener")
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("Creatix Mail شغال")
            .setContentText("بيستنى أكواد التحقق")
            .setOngoing(true).setPriority(NotificationCompat.PRIORITY_MIN).build()
        try { startForeground(77, n) } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        if (job?.isActive != true) job = scope.launch {
            while (isActive) {
                if (MailApi.signedIn(this@ListenerService)) {
                    for (a in MailApi.accounts(this@ListenerService)) {
                        try { CheckWorker.notifyNew(this@ListenerService, a.uid, MailApi.inbox(this@ListenerService, a.uid, 2)) } catch (_: Exception) { }
                    }
                }
                delay(20_000)
            }
        }
        return START_STICKY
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
