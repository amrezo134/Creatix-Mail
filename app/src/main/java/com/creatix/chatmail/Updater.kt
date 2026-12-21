package com.creatix.chatmail

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import com.creatix.chatmail.i18n.I18n
import com.creatix.chatmail.R

data class MailUpdate(val versionName: String, val apkUrl: String, val size: Long, val sha256: String, val notes: String)

/** تحديث من جوه التطبيق: بيقرا مانيفست آخر نسخة من ريبو التحميل العام، بينزّل الـ APK ويفتح مُثبّت النظام. */
object Updater {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private fun parts(v: String) = v.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    private fun newer(a: String, b: String): Boolean {
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) { val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }; if (p != q) return p > q }
        return false
    }
    fun installedName(c: Context): String = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0" } catch (_: Exception) { "0" }

    private fun prefs(c: Context) = c.getSharedPreferences("updater", Context.MODE_PRIVATE)
    /** النسخة اللي إحنا سلّمناها لمُثبّت النظام خلاص — مش بنعرضها تاني */
    private fun handedOff(c: Context, version: String) = prefs(c).getString("handed_off", "") == version
    private fun markHandedOff(c: Context, version: String) { prefs(c).edit().putString("handed_off", version).apply() }

    suspend fun check(c: Context): MailUpdate? = withContext(Dispatchers.IO) {
        try {
            // المانيفست العام (ريبو creatix-mail-downloads) — الريبو اللي فيه الكود بقى خاص
            val req = Request.Builder()
                .url("https://github.com/amrezo134/creatix-mail-downloads/releases/download/latest/latest.json")
                .header("Accept", "application/json").build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                val j = JSONObject(r.body?.string().orEmpty())
                val ver = j.optString("versionName").removePrefix("v")
                if (ver.isBlank() || !newer(ver, installedName(c))) return@withContext null
                // عرضنا النسخة دي وفتحنا المُثبّت خلاص: مش بنزعّج المستخدم بيها كل مرة
                if (handedOff(c, ver)) return@withContext null
                val url = j.optString("apkUrl")
                if (url.isBlank()) return@withContext null
                MailUpdate(ver, url, j.optLong("size"), j.optString("sha256"), j.optString("notes"))
            }
        } catch (_: Exception) { null }
    }

    fun canInstall(c: Context) = Build.VERSION.SDK_INT < 26 || c.packageManager.canRequestPackageInstalls()
    fun openInstallSettings(c: Context) {
        try { c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
    }
    private fun fileFor(c: Context, u: MailUpdate) = File(c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "CreatixMail-${u.versionName}.apk")

    fun startDownload(c: Context, u: MailUpdate): Long? = try {
        fileFor(c, u).delete()
        val rq = DownloadManager.Request(Uri.parse(u.apkUrl)).setTitle(c.getString(R.string.update_download_title, c.getString(R.string.app_name), u.versionName))
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(c, Environment.DIRECTORY_DOWNLOADS, fileFor(c, u).name)
        (c.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(rq)
    } catch (_: Exception) { null }

    suspend fun await(c: Context, id: Long): Boolean = withContext(Dispatchers.IO) {
        val dm = c.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        repeat(600) {
            dm.query(DownloadManager.Query().setFilterById(id))?.use { cur ->
                if (cur.moveToFirst()) when (cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                    DownloadManager.STATUS_SUCCESSFUL -> return@withContext true
                    DownloadManager.STATUS_FAILED -> return@withContext false
                }
            }
            delay(1000)
        }
        false
    }

    /**
     * الملف اللي DownloadManager نزّله فعلاً. مش بنفترض المسار: بنسأل مدير التحميل
     * عن مكان الملف، وبعدين نرجع للمسار المتوقع لو مفيش إجابة.
     */
    private fun downloadedFile(c: Context, id: Long, u: MailUpdate): File? {
        try {
            val dm = c.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.query(DownloadManager.Query().setFilterById(id))?.use { cur ->
                if (cur.moveToFirst()) {
                    val uri = cur.getString(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
                    if (!uri.isNullOrBlank()) {
                        val path = runCatching { Uri.parse(uri).path }.getOrNull()
                        val f = if (path.isNullOrBlank()) null else File(path)
                        if (f != null && f.exists() && f.length() > 0L) return f
                    }
                }
            }
        } catch (_: Exception) { }
        val expected = fileFor(c, u)
        return if (expected.exists() && expected.length() > 0L) expected else null
    }

    suspend fun finish(c: Context, u: MailUpdate, downloadId: Long): String? = withContext(Dispatchers.IO) {
        val f = downloadedFile(c, downloadId, u) ?: return@withContext I18n.s(R.string.file_isnt_there_after_downloading_try)
        // الحجم الأول: أرخص وأسرع فحص، وبيمسك التحميل الناقص
        if (u.size > 0 && f.length() != u.size) {
            val got = f.length()
            f.delete()
            return@withContext I18n.s(R.string.download_incomplete_bytes_try_again, got, u.size)
        }
        if (u.sha256.isNotBlank()) {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { i -> val b = ByteArray(65536); while (true) { val n = i.read(b); if (n <= 0) break; md.update(b, 0, n) } }
            if (!md.digest().joinToString("") { "%02x".format(it) }.equals(u.sha256, true)) {
                f.delete()
                return@withContext I18n.s(R.string.file_came_down_broken_checksum_mismatch)
            }
        }
        try {
            val uri = FileProvider.getUriForFile(c, c.packageName + ".fileprovider", f)
            c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            markHandedOff(c, u.versionName)
            null
        } catch (_: Exception) { I18n.s(R.string.cant_open_install_screen) }
    }
}

@Composable
fun UpdatePrompt() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = (c as? ComponentActivity)?.lifecycle
    var info by remember { mutableStateOf<MailUpdate?>(null) }
    var stage by remember { mutableStateOf("idle") }
    var err by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { info = Updater.check(c) }
    fun begin(u: MailUpdate) {
        scope.launch {
            stage = "downloading"
            val id = Updater.startDownload(c, u)
            if (id == null) { err = I18n.s(R.string.cant_start_download); stage = "error"; return@launch }
            if (!Updater.await(c, id)) { err = I18n.s(R.string.download_failed); stage = "error"; return@launch }
            val e = Updater.finish(c, u, id)
            if (e != null) { err = e; stage = "error" } else { info = null; stage = "idle" }
        }
    }
    DisposableEffect(stage) {
        val ob = LifecycleEventObserver { _, ev -> if (ev == Lifecycle.Event.ON_RESUME && stage == "perm") { val u = info; if (u != null && Updater.canInstall(c)) begin(u) } }
        lifecycle?.addObserver(ob); onDispose { lifecycle?.removeObserver(ob) }
    }
    val u = info ?: return
    when (stage) {
        "idle" -> AlertDialog(onDismissRequest = { info = null }, title = { Text(I18n.s(R.string.update_available, u.versionName)) },
            text = { Text(u.notes.trim().take(500) + (if (u.size > 0) I18n.s(R.string.n_nsize_1f_mb).format(u.size / 1048576.0) else "")) },
            confirmButton = { TextButton(onClick = { if (Updater.canInstall(c)) begin(u) else { stage = "perm"; Updater.openInstallSettings(c) } }) { Text(I18n.s(R.string.update_now)) } },
            dismissButton = { TextButton(onClick = { info = null }) { Text(I18n.s(R.string.later)) } })
        "perm" -> AlertDialog(onDismissRequest = { stage = "idle" }, title = { Text(I18n.s(R.string.one_permission_needed)) },
            text = { Text(I18n.s(R.string.turn_allow_source_come_back_download)) },
            confirmButton = { TextButton(onClick = { Updater.openInstallSettings(c) }) { Text(I18n.s(R.string.open_settings)) } },
            dismissButton = { TextButton(onClick = { stage = "idle" }) { Text(I18n.s(R.string.not_now)) } })
        "downloading" -> AlertDialog(onDismissRequest = { }, title = { Text(I18n.s(R.string.downloading_update)) },
            text = { Text(I18n.s(R.string.when_its_done_install_screen_opens_itself)) },
            confirmButton = { TextButton(onClick = { stage = "idle"; info = null }) { Text(I18n.s(R.string.ok)) } })
        else -> AlertDialog(onDismissRequest = { stage = "idle" }, title = { Text(I18n.s(R.string.update_didnt_finish)) }, text = { Text(err) },
            confirmButton = { TextButton(onClick = { begin(u) }) { Text(I18n.s(R.string.try_again_2)) } },
            dismissButton = { TextButton(onClick = { stage = "idle"; info = null }) { Text(I18n.s(R.string.close)) } })
    }
}
