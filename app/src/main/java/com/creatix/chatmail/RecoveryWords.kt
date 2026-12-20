package com.creatix.chatmail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * كلمات الاسترجاع: شاشة تعرض الكلمات الحالية بترتيب جديد؟ لا — الشاشة دي بتعمل كلمات جديدة.
 *
 * شروط الأمان:
 * - الجهاز لازم يكون موثوق (مفتاحه مسجّل محليًا)، والمفتاح لازم يكون مفتوح في الذاكرة.
 * - لو أي شرط مش متحقق، الشاشة بترفض وبتشرح السبب، ومش بتعمل أي حاجة نص-نص.
 * - الكلمات القديمة بتبطل بمجرد ما الكلمات الجديدة تتكتب: mailPrivEnc بيتبدّل في نفس العملية.
 */
@Composable
fun RecoveryWordsScreen(uid: String, onBack: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val trusted = remember { DeviceTrust.loadLocal(c, uid) }
    val unlocked = remember { MailApi.privateKeyBytes(uid) != null }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var phrase by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }

    val saveWordsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val words = phrase
        if (uri != null && words != null) {
            try {
                c.contentResolver.openOutputStream(uri)?.use { out ->
                    val header = c.getString(R.string.recovery_file_header)
                    out.write((header + "\n\n" + words + "\n").toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(c, "اتحفظ الملف", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(c, "مقدرناش نحفظ الملف", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        RaslHeader(subtitle = "كلمات الاسترجاع")
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            if (!trusted || !unlocked) {
                Text("مش هينفع نعمل كلمات جديدة من هنا", fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (!trusted) "الجهاز ده مش موثوق على الحساب. افتح التطبيق على جهازك الأصلي ووافق على الجهاز ده الأول."
                    else "مفتاحك مقفول دلوقتي. افتح التطبيق على جهازك الموثوق (بكلمات الاسترجاع) وبعدين جرّب تاني.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("رجوع") }
                return@Column
            }

            val ph = phrase
            if (ph == null) {
                Text("كلمات استرجاع جديدة", fontSize = 20.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "لما تعمل كلمات جديدة، الكلمات القديمة بتبطل خلاص ومش هتشتغل تاني. الكلمات الجديدة هي الطريقة الوحيدة ترجع بيها لو ضاعت كل أجهزتك.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                error?.let { Spacer(Modifier.height(8.dp)); Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                Spacer(Modifier.height(16.dp))
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            try {
                                val fresh = DeviceTrust.newPhrase(c)
                                DeviceTrust.setRecovery(c, uid, fresh)
                                phrase = fresh
                            } catch (e: Exception) {
                                error = friendlyError(e, "مقدرناش نعمل كلمات جديدة، والكلمات القديمة زي ما هي")
                            }
                            busy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy) "ثواني..." else "اعمل كلمات جديدة") }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("إلغاء") }
            } else {
                Text("كلمات الاسترجاع بتاعتك", fontSize = 20.sp)
                Text(
                    "اكتبها أو احفظها في مكان آمن. دي الطريقة الوحيدة ترجع بيها لو ضاعت كل أجهزتك، ومش هتتعرض تاني. الكلمات القديمة بقت مش شغالة.",
                    style = MaterialTheme.typography.bodySmall
                )
                Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text(ph, Modifier.padding(16.dp), fontSize = 18.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("recovery", ph))
                        Toast.makeText(c, "اتنسخت", Toast.LENGTH_SHORT).show()
                    }) { Text("نسخ") }
                    OutlinedButton(onClick = {
                        val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(android.content.Intent.EXTRA_SUBJECT, c.getString(R.string.share_recovery_subject, c.getString(R.string.app_name)))
                            .putExtra(android.content.Intent.EXTRA_TEXT, c.getString(R.string.share_recovery_text, c.getString(R.string.app_name), uid) + ":\n" + ph)
                        c.startActivity(android.content.Intent.createChooser(i, "حفظ ككلمات / ملف").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("حفظ / مشاركة") }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { saveWordsLauncher.launch("rasl-recovery.txt") },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("تحميل ملف txt") }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(saved, { saved = it }); Text("حفظت الكلمات") }
                Button(enabled = saved, onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("تم") }
            }
        }
    }
}
