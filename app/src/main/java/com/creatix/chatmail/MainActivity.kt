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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("copy_uid")?.let { PendingCopy.uid = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.getStringExtra("copy_uid")?.let { PendingCopy.uid = it }
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { MailRoot() } } }
    }
}

private enum class Screen { LOCK, INBOX, WELCOME, LOGIN, SIGNUP, SETPIN }

@Composable
private fun MailRoot() {
    val c = LocalContext.current
    var screen by remember { mutableStateOf(if (MailApi.signedIn(c)) Screen.LOCK else Screen.WELCOME) }
    var version by remember { mutableStateOf(0) } // بيتغير لما الحسابات تتغير
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) perm.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (MailApi.signedIn(c)) { CheckWorker.schedule(c); ListenerService.start(c) }
        // استثناء من توفير البطارية عشان النظام ما يقفلش الخدمة
        try {
            val pm = c.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
            if (MailApi.signedIn(c) && !pm.isIgnoringBatteryOptimizations(c.packageName)) {
                c.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:" + c.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } catch (_: Exception) { }
    }
    LaunchedEffect(screen) {
        val u = PendingCopy.uid
        if (screen == Screen.INBOX && u != null) {
            PendingCopy.uid = null
            val ok = try { CopyHelper.copyLatest(c, u) } catch (_: Exception) { false }
            if (ok) Toast.makeText(c, "اتنسخ الكود", Toast.LENGTH_SHORT).show()
        }
    }
    val canGoBack = MailApi.signedIn(c)
    fun done() { CheckWorker.schedule(c); ListenerService.start(c); version++; screen = Screen.LOCK }
    when (screen) {
        Screen.LOCK -> key(version) { LockScreen(onUnlocked = { screen = Screen.INBOX }, onNeedPin = { screen = Screen.SETPIN },
            onChanged = { version++; if (!MailApi.signedIn(c)) screen = Screen.WELCOME }) }
        Screen.INBOX -> key(version) { InboxScreen(onAdd = { screen = Screen.WELCOME }, onLocked = { screen = Screen.LOCK },
            onChanged = { version++; if (!MailApi.signedIn(c)) screen = Screen.WELCOME }) }
        Screen.WELCOME -> WelcomeScreen(canGoBack, { screen = Screen.LOGIN }, { screen = Screen.SIGNUP }, { screen = Screen.LOCK })
        Screen.LOGIN -> LoginScreen(onDone = ::done, onBack = { screen = Screen.WELCOME })
        Screen.SIGNUP -> SignupScreen(onDone = ::done, onBack = { screen = Screen.WELCOME })
        Screen.SETPIN -> SetPinScreen(onDone = { screen = Screen.INBOX }, onBack = { screen = Screen.WELCOME })
    }
}

@Composable
private fun WelcomeScreen(canGoBack: Boolean, onLogin: () -> Unit, onSignup: () -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    val n = MailApi.accounts(c).size
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Creatix Mail", fontSize = 28.sp)
        Text("إيميل مجاني لحسابات Chatapp. هنا بتستلم أكواد التحقق.", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(20.dp))
        Button(onClick = onSignup, enabled = n < MailApi.MAX_ACCOUNTS, modifier = Modifier.fillMaxWidth()) { Text("إنشاء إيميل جديد") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onLogin, enabled = n < MailApi.MAX_ACCOUNTS, modifier = Modifier.fillMaxWidth()) { Text("عندي إيميل، دخول") }
        if (n >= MailApi.MAX_ACCOUNTS) Text("وصلت للحد الأقصى (${MailApi.MAX_ACCOUNTS} إيميلات على الجهاز)", color = MaterialTheme.colorScheme.error)
        if (canGoBack) TextButton(onClick = onBack) { Text("رجوع للوارد") }
    }
}

@Composable
private fun LoginScreen(onDone: () -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("دخول", fontSize = 26.sp)
        Text("اكتب إيميل وباسورد حسابك (نفس حساب Chatapp).", style = MaterialTheme.typography.bodyMedium)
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
        TextButton(onClick = onBack) { Text("رجوع") }
    }
}

/** إنشاء إيميل جديد على خطوات زي جوجل: الاسم، تاريخ الميلاد، النوع، اسم الإيميل، الباسورد. */
@Composable
private fun SignupScreen(onDone: () -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(0) }
    var first by remember { mutableStateOf("") }
    var last by remember { mutableStateOf("") }
    var day by remember { mutableStateOf("") }
    var month by remember { mutableStateOf("") }
    var year by remember { mutableStateOf("") }
    var gender by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun birthError(): String? {
        val d = day.toIntOrNull(); val m = month.toIntOrNull(); val y = year.toIntOrNull()
        if (d == null || m == null || y == null || m !in 1..12 || d !in 1..31) return "اكتب تاريخ ميلاد صح"
        val cal = Calendar.getInstance().apply { isLenient = false; clear(); try { set(y, m - 1, d); timeInMillis } catch (_: Exception) { return "التاريخ ده مش موجود" } }
        val now = Calendar.getInstance()
        var age = now.get(Calendar.YEAR) - y
        if (now.get(Calendar.MONTH) < m - 1 || (now.get(Calendar.MONTH) == m - 1 && now.get(Calendar.DAY_OF_MONTH) < d)) age--
        if (y < 1900 || cal.after(now)) return "اكتب تاريخ ميلاد صح"
        if (age < 13) return "لازم عمرك 13 سنة على الأقل"
        return null
    }
    val nameOk = Regex("^[a-z0-9._]{3,30}$").matches(name.trim().lowercase()) && !name.trim().startsWith(".") && !name.trim().endsWith(".")

    fun next() {
        error = null
        when (step) {
            0 -> if (first.isBlank() || last.isBlank()) error = "اكتب الاسم الأول والأخير" else step++
            1 -> birthError()?.let { error = it } ?: run { step++ }
            2 -> if (gender.isBlank()) error = "اختار النوع" else step++
            3 -> if (!nameOk) error = "اسم الإيميل: حروف إنجليزي صغيرة وأرقام ونقطة أو _ من 3 لـ 30" else step++
            4 -> {
                if (pass.length < 6) { error = "الباسورد 6 حروف على الأقل"; return }
                if (pass != pass2) { error = "الباسوردين مش متطابقين"; return }
                step++
            }
            else -> {
                if (pin.length < 4) { error = "الـ PIN من 4 لـ 6 أرقام"; return }
                if (pin != pin2) { error = "الـ PINين مش متطابقين"; return }
                busy = true
                scope.launch {
                    try {
                        MailApi.signUp(c, first, last, "%04d-%02d-%02d".format(year.toInt(), month.toInt(), day.toInt()), gender, name, pass)
                        try { MailApi.setupPin(c, MailApi.activeUid(c), pin) } catch (_: Exception) { }
                        Toast.makeText(c, "اتعمل الإيميل: ${name.trim().lowercase()}@${MailApi.DOMAIN}", Toast.LENGTH_LONG).show()
                        onDone()
                    } catch (e: Exception) {
                        error = e.message ?: "حصل خطأ"
                        if (error!!.contains("متاخد")) step = 3
                    } finally { busy = false }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
        Text("إنشاء إيميل جديد", fontSize = 26.sp)
        Text("خطوة ${step + 1} من 6", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))
        when (step) {
            0 -> {
                Text("اسمك إيه؟")
                OutlinedTextField(first, { first = it }, label = { Text("الاسم الأول") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(last, { last = it }, label = { Text("الاسم الأخير") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            1 -> {
                Text("تاريخ ميلادك")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(day, { day = it.filter(Char::isDigit).take(2) }, label = { Text("اليوم") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(month, { month = it.filter(Char::isDigit).take(2) }, label = { Text("الشهر") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, label = { Text("السنة") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1.4f))
                }
            }
            2 -> {
                Text("النوع")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = gender == "male", onClick = { gender = "male" }, label = { Text("ذكر") })
                    FilterChip(selected = gender == "female", onClick = { gender = "female" }, label = { Text("أنثى") })
                }
            }
            3 -> {
                Text("اختار اسم الإيميل")
                OutlinedTextField(name, { name = it.lowercase().filter { ch -> ch.isLetterOrDigit() || ch == '.' || ch == '_' } }, label = { Text("اسم الإيميل") },
                    singleLine = true, suffix = { Text("@${MailApi.DOMAIN}") }, modifier = Modifier.fillMaxWidth())
                Text("هتدخل بيه على Chatapp وCreatix Mail.", style = MaterialTheme.typography.bodySmall)
            }
            4 -> {
                Text("اعمل باسورد")
                OutlinedTextField(pass, { pass = it }, label = { Text("الباسورد") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(pass2, { pass2 = it }, label = { Text("أكد الباسورد") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            }
            else -> {
                Text("اعمل PIN للميل")
                Text("رقم سري من 4 لـ 6 أرقام غير الباسورد: هيفتح بيه التطبيق، وأكوادك هتتشفر بيه. لو نسيته الأكواد المتشفرة مش بترجع.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(6) }, label = { Text("الـ PIN") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(pin2, { pin2 = it.filter(Char::isDigit).take(6) }, label = { Text("أكد الـ PIN") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { if (step == 0) onBack() else { step--; error = null } }, enabled = !busy) { Text("رجوع") }
            Button(onClick = { next() }, enabled = !busy, modifier = Modifier.weight(1f)) { Text(if (busy) "ثواني..." else if (step == 5) "إنشاء" else "التالي") }
        }
    }
}

/** شاشة القفل: التطبيق ميفتحش غير بالـ PIN بتاع الحساب المختار. */
@Composable
private fun LockScreen(onUnlocked: () -> Unit, onNeedPin: () -> Unit, onChanged: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var uid by remember { mutableStateOf(MailApi.activeUid(c)) }
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val accounts = MailApi.accounts(c)
    LaunchedEffect(uid) {
        busy = true; error = null; pin = ""
        val has = try { MailApi.ensurePinBlob(c, uid) } catch (_: Exception) { MailApi.hasPin(c, uid) }
        busy = false
        if (!has) onNeedPin() else if (MailApi.isUnlocked(uid)) onUnlocked()
    }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("التطبيق مقفول \uD83D\uDD12", fontSize = 26.sp)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(accounts.firstOrNull { it.uid == uid }?.email ?: "", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (accounts.size > 1) {
                Box {
                    TextButton(onClick = { menu = true }) { Text("تغيير الحساب") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        accounts.forEach { a ->
                            DropdownMenuItem(text = { Text((if (a.uid == uid) "✔ " else "") + a.email) },
                                onClick = { menu = false; MailApi.setActive(c, a.uid); uid = a.uid })
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(6) }, label = { Text("الـ PIN") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(12.dp))
        Button(enabled = !busy && pin.length >= 4, onClick = {
            busy = true; error = null
            scope.launch {
                val e = MailApi.unlock(c, uid, pin)
                busy = false
                if (e == null) onUnlocked() else { error = e; pin = "" }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "ثواني..." else "فتح") }
        TextButton(onClick = { MailApi.signOut(c, uid); onChanged() }) { Text("خروج من الحساب") }
    }
}

/** إنشاء PIN جديد: إجباري لأي حساب قديم أول مرة يفتح بعد التحديث، وخطوة في إنشاء الإيميل الجديد. */
@Composable
private fun SetPinScreen(onDone: () -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
        Text("اعمل PIN للميل", fontSize = 26.sp)
        Text("رقم سري من 4 لـ 6 أرقام، غير الباسورد. هيتطلب كل ما تفتح التطبيق، وأكوادك الجديدة هتتشفر بيه: حتى لو حد عارف الإيميل والباسورد مش هيقدر يقراها من غيره.\n\nخلي بالك: الـ PIN مش بنحفظه في أي حتة، فلو نسيته الأكواد المتشفرة مش هترجع.", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(6) }, label = { Text("الـ PIN") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(pin2, { pin2 = it.filter(Char::isDigit).take(6) }, label = { Text("أكد الـ PIN") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(12.dp))
        Button(enabled = !busy && pin.length >= 4 && pin2.isNotBlank(), onClick = {
            if (pin != pin2) { error = "الـ PINين مش متطابقين"; return@Button }
            busy = true; error = null
            scope.launch {
                try { MailApi.setupPin(c, MailApi.activeUid(c), pin); onDone() }
                catch (e: Exception) { error = e.message ?: "حصل خطأ" }
                finally { busy = false }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "ثواني..." else "حفظ") }
        TextButton(onClick = onBack, enabled = !busy) { Text("رجوع") }
    }
}

@Composable
private fun InboxScreen(onAdd: () -> Unit, onLocked: () -> Unit, onChanged: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var uid by remember { mutableStateOf(MailApi.activeUid(c)) }
    var items by remember { mutableStateOf<List<MailItem>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    // المثبّت: محفوظ على الجهاز بس (زي تثبيت الشات في Chatapp)
    val pinPrefs = remember { c.getSharedPreferences("mail", Context.MODE_PRIVATE) }
    var pinned by remember { mutableStateOf(pinPrefs.getStringSet("pinned", emptySet()) ?: emptySet()) }
    fun togglePin(id: String) {
        pinned = if (id in pinned) pinned - id else pinned + id
        pinPrefs.edit().putStringSet("pinned", pinned).apply()
    }

    // بيجدد الوارد كل ٦ ثواني طول ما التطبيق مفتوح (للحساب المختار)
    LaunchedEffect(uid) {
        items = emptyList(); loaded = false
        while (true) {
            try { items = MailApi.inbox(c, uid); error = null; CheckWorker.notifyNew(c, uid, items) }
            catch (e: Exception) { error = e.message }
            loaded = true
            delay(6000)
        }
    }
    val fmt = remember { SimpleDateFormat("d/M HH:mm", Locale.getDefault()) }
    val accounts = MailApi.accounts(c)
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("الوارد", fontSize = 24.sp)
                Text(accounts.firstOrNull { it.uid == uid }?.email ?: "", style = MaterialTheme.typography.bodySmall)
            }
            Box {
                TextButton(onClick = { menu = true }) { Text("الحسابات (${accounts.size}/${MailApi.MAX_ACCOUNTS})") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    accounts.forEach { a ->
                        DropdownMenuItem(text = { Text((if (a.uid == uid) "✔ " else "") + a.email) },
                            onClick = { menu = false; if (a.uid != uid) { MailApi.setActive(c, a.uid); onLocked() } })
                    }
                    if (accounts.size < MailApi.MAX_ACCOUNTS) DropdownMenuItem(text = { Text("+ إضافة إيميل") }, onClick = { menu = false; onAdd() })
                    DropdownMenuItem(text = { Text("قفل التطبيق") }, onClick = { menu = false; MailApi.lock(uid); onLocked() })
                    DropdownMenuItem(text = { Text("خروج من الحساب الحالي") }, onClick = { menu = false; MailApi.signOut(c, uid); onChanged() })
                }
            }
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
                                    try { MailApi.delete(c, m.id, uid); items = items.filterNot { it.id == m.id } } catch (_: Exception) { }
                                }
                            }) { Text("حذف") }
                        }
                    }
                }
            }
        }
    }
}
