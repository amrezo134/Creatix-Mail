package com.creatix.chatmail

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { MailRoot() } } }
    }
}

@Composable
private fun MailRoot() {
    val c = LocalContext.current
    var signedIn by remember { mutableStateOf(MailApi.signedIn(c)) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) perm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    if (signedIn) InboxScreen(onOut = { MailApi.signOut(c); signedIn = false })
    else LoginScreen(onDone = { CheckWorker.schedule(c); signedIn = true })
}

@Composable
private fun LoginScreen(onDone: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Creatix Mail", fontSize = 28.sp)
        Text("سجل دخول بنفس حساب Chatapp (نفس الإيميل ونفس الباسورد). هنا هتستلم أكواد التحقق.", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(email, { email = it }, label = { Text("الإيميل") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(pass, { pass = it }, label = { Text("الباسورد") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(12.dp))
        Button(enabled = !busy && email.isNotBlank() && pass.isNotBlank(), onClick = {
            busy = true; error = null
            scope.launch {
                try { MailApi.signIn(c, email, pass); onDone() }
                catch (e: Exception) { error = e.message ?: "حصل خطأ" }
                finally { busy = false }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "ثواني..." else "دخول") }
    }
}

@Composable
private fun InboxScreen(onOut: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<MailItem>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    // المثبّت: محفوظ على الجهاز بس (زي تثبيت الشات في Chatapp)
    val pinPrefs = remember { c.getSharedPreferences("mail", Context.MODE_PRIVATE) }
    var pinned by remember { mutableStateOf(pinPrefs.getStringSet("pinned", emptySet()) ?: emptySet()) }
    fun togglePin(id: String) {
        pinned = if (id in pinned) pinned - id else pinned + id
        pinPrefs.edit().putStringSet("pinned", pinned).apply()
    }

    // بيجدد الوارد كل ٦ ثواني طول ما التطبيق مفتوح
    LaunchedEffect(Unit) {
        while (true) {
            try { items = MailApi.inbox(c); error = null; CheckWorker.notifyNew(c, items) }
            catch (e: Exception) { error = e.message }
            loaded = true
            delay(6000)
        }
    }
    val fmt = remember { SimpleDateFormat("d/M HH:mm", Locale.getDefault()) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("الوارد", fontSize = 24.sp)
                Text(MailApi.savedEmail(c), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onOut) { Text("خروج") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (loaded && items.isEmpty() && error == null) Text("مفيش رسايل لسه", Modifier.padding(top = 24.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(items.sortedByDescending { it.id in pinned }, key = { it.id }) { m ->
                Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text((if (m.id in pinned) "📌 " else "") + m.code, fontSize = 32.sp)
                        Text(m.purpose.ifBlank { "كود تحقق" } + (if (m.from.isNotBlank()) " · ${m.from}" else ""), style = MaterialTheme.typography.bodyMedium)
                        if (m.at > 0) Text(fmt.format(Date(m.at)), style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = {
                                (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("code", m.code))
                                Toast.makeText(c, "اتنسخ", Toast.LENGTH_SHORT).show()
                            }) { Text("نسخ") }
                            TextButton(onClick = { togglePin(m.id) }) { Text(if (m.id in pinned) "إلغاء التثبيت" else "تثبيت") }
                            TextButton(onClick = {
                                scope.launch {
                                    try { MailApi.delete(c, m.id); items = items.filterNot { it.id == m.id } } catch (_: Exception) { }
                                }
                            }) { Text("حذف") }
                        }
                    }
                }
            }
        }
    }
}
