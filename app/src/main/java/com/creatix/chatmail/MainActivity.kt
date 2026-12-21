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
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.ui.res.stringResource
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
        // شريط الحالة وشريط التنقل بلون التطبيق نفسه: شفافين، والأيقونات فاتحة على الغامق
        // وداكنة على الفاتح. من غير السطر ده أندرويد بيرسم شريط رمادي فاتح تحت التطبيق الغامق.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT
            )
        )
        // أندرويد ١٠+ بيرسم طبقة تباين رمادية فوق الشريط الشفاف؛ بنلغيها عشان الخلفية تبان
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        setContent {
            RaslMailTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // كل الشاشات جوه منطقة آمنة: تحت شريط الحالة وفوق شريط التنقل،
                    // وفي الوضع الأفقي بعيد عن الكاميرا/الشريط الجانبي
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { MailRoot() }
                }
            }
        }
    }
}

private enum class Screen { LOCK, INBOX, WELCOME, LOGIN, SIGNUP, SETPIN, RECOVERY }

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
    UpdatePrompt()
    val canGoBack = MailApi.signedIn(c)
    fun done() { CheckWorker.schedule(c); ListenerService.start(c); version++; screen = Screen.LOCK }
    when (screen) {
        Screen.LOCK -> key(version) { LockScreen(onUnlocked = { screen = Screen.INBOX }, onNeedPin = { screen = Screen.SETPIN },
            onChanged = { version++; if (!MailApi.signedIn(c)) screen = Screen.WELCOME }) }
        Screen.INBOX -> key(version) { InboxScreen(onAdd = { screen = Screen.WELCOME }, onLocked = { screen = Screen.LOCK },
            onChanged = { version++; if (!MailApi.signedIn(c)) screen = Screen.WELCOME },
            onRecovery = { screen = Screen.RECOVERY }) }
        Screen.WELCOME -> WelcomeScreen(canGoBack, { screen = Screen.LOGIN }, { screen = Screen.SIGNUP }, { screen = Screen.LOCK })
        Screen.LOGIN -> LoginScreen(onDone = ::done, onBack = { screen = Screen.WELCOME })
        Screen.SIGNUP -> SignupScreen(onDone = ::done, onBack = { screen = Screen.WELCOME })
        Screen.SETPIN -> SetPinScreen(onDone = { screen = Screen.INBOX }, onBack = { screen = Screen.WELCOME })
        Screen.RECOVERY -> RecoveryWordsScreen(uid = MailApi.activeUid(c), onBack = { screen = Screen.INBOX })
    }

    // شاشة إجبارية: حساب قديم لسه ما أكّدش إنه حفظ كلمات الاسترجاع
    if (screen == Screen.INBOX) {
        val uidNow = MailApi.activeUid(c)
        var confirmed by remember(uidNow) { mutableStateOf(MailApi.wordsConfirmed(c, uidNow)) }
        if (!confirmed) {
            RecoveryWordsScreen(
                uid = uidNow,
                forced = true,
                onBack = { },
                onConfirmed = { MailApi.setWordsConfirmed(c, uidNow, true); confirmed = true }
            )
        }
    }
}

@Composable
private fun WelcomeScreen(canGoBack: Boolean, onLogin: () -> Unit, onSignup: () -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    WelcomeContent(
        canGoBack = canGoBack,
        accountCount = MailApi.accounts(c).size,
        maxAccounts = MailApi.MAX_ACCOUNTS,
        onSignup = onSignup,
        onLogin = onLogin,
        onBack = onBack
    )
}

@Composable
private fun LoginScreen(onDone: () -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var forgot by remember { mutableStateOf(false) }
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
                catch (e: Exception) { error = friendlyError(e, "حصل خطأ") }
                finally { busy = false }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "ثواني..." else "دخول") }
        TextButton(onClick = { forgot = true }) { Text("نسيت الباسوورد؟") }
        TextButton(onClick = onBack) { Text("رجوع") }
        if (forgot) ForgotPasswordDialog(initialEmail = email, onDone = onDone, onDismiss = { forgot = false })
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
                busy = true
                scope.launch {
                    try {
                        MailApi.signUp(c, first, last, "%04d-%02d-%02d".format(year.toInt(), month.toInt(), day.toInt()), gender, name, pass)
                        Toast.makeText(c, "اتعمل الإيميل: ${name.trim().lowercase()}@${MailApi.DOMAIN}", Toast.LENGTH_LONG).show()
                        onDone()
                    } catch (e: Exception) {
                        error = friendlyError(e, "حصل خطأ")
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
                Text("هتدخل بيه على Chatapp و" + stringResource(R.string.app_name) + ".", style = MaterialTheme.typography.bodySmall)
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
                Text("جاهز")
                Text("هيتعمل الإيميل وجهازك ده بيبقى أول جهاز موثوق. وبعدها هتاخد 12 كلمة استرجاع تحفظها. مفيش PIN.", style = MaterialTheme.typography.bodySmall)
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

/** بوابة الجهاز: جهاز موثوق = بيفتح لوحده. جهاز جديد = طلب موافقة من جهاز موثوق، أو كلمات الاسترجاع. */
@Composable
private fun LockScreen(onUnlocked: () -> Unit, onNeedPin: () -> Unit, onChanged: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var uid by remember { mutableStateOf(MailApi.activeUid(c)) }
    var gate by remember { mutableStateOf<DeviceTrust.Gate?>(null) }
    var showSecret by remember { mutableStateOf(false) }
    var secret by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var phrase by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    val accounts = MailApi.accounts(c)
    // تحميل الكلمات كملف txt: المستخدم بيختار مكان الملف بنفسه من منتقي الملفات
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
    LaunchedEffect(uid, attempt) {
        error = null; gate = null; showSecret = false; secret = ""
        val g = try { DeviceTrust.gate(c, uid) } catch (e: Exception) { error = friendlyError(e, "جرب تاني"); null }
        when (g) {
            is DeviceTrust.Gate.Ready -> { ListenerService.start(c); onUnlocked() }
            is DeviceTrust.Gate.NewPhrase -> { phrase = g.phrase; gate = g }
            is DeviceTrust.Gate.Wait -> {
                gate = g
                while (true) {
                    delay(3000)
                    if (try { DeviceTrust.pollGrant(c, uid) } catch (_: Exception) { false }) { ListenerService.start(c); onUnlocked(); break }
                }
            }
            null -> {}
            else -> gate = g
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        RaslHeader(subtitle = "القفل")
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(accounts.firstOrNull { it.uid == uid }?.email ?: "", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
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
        error?.let { Text(it, color = MaterialTheme.colorScheme.error); TextButton(onClick = { attempt++ }) { Text("حاول تاني") } }
        val g = gate
        if (g == null && error == null) Text("ثواني...")
        val ph = phrase
        if (ph != null) {
            Text("كلمات الاسترجاع بتاعتك", fontSize = 20.sp)
            Text("اكتبها أو احفظها في مكان آمن. دي الطريقة الوحيدة ترجع بيها لو ضاعت كل أجهزتك، ومش هتتعرض تاني. أي حد معاه الكلمات يقدر يدخل على أكوادك.", style = MaterialTheme.typography.bodySmall)
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text(ph, Modifier.padding(16.dp), fontSize = 18.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("recovery", ph)); Toast.makeText(c, "اتنسخت", Toast.LENGTH_SHORT).show()
                }) { Text("نسخ") }
                OutlinedButton(onClick = {
                    val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, c.getString(R.string.share_recovery_subject, c.getString(R.string.app_name)))
                        .putExtra(android.content.Intent.EXTRA_TEXT, c.getString(R.string.share_recovery_text,
                            c.getString(R.string.app_name), accounts.firstOrNull { it.uid == uid }?.email ?: "") + ":\n" + ph)
                    c.startActivity(android.content.Intent.createChooser(i, "حفظ ككلمات / ملف").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("حفظ / مشاركة") }
            }
            OutlinedButton(
                onClick = { saveWordsLauncher.launch("rasl-recovery.txt") },
                modifier = Modifier.fillMaxWidth()
            ) { Text("تحميل ملف txt") }
            var saved by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(saved, { saved = it }); Text("حفظت الكلمات") }
            Button(enabled = saved, onClick = { phrase = null; ListenerService.start(c); onUnlocked() }, modifier = Modifier.fillMaxWidth()) { Text("كمّل") }
        } else if (g is DeviceTrust.Gate.Wait && !showSecret) {
            Text("ده جهاز جديد على الحساب. بعتنا طلب لجهازك الموثوق.", fontSize = 18.sp)
            Text("رقم التأكيد: ${g.check}", fontSize = 28.sp)
            Text("افتح Creatix Mail على جهازك الأصلي واضغط قبول (لازم الرقم يكون نفسه). الصفحة دي هتفتح لوحدها.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { showSecret = true }) { Text("معنديش الجهاز الأصلي: كلمات الاسترجاع") }
        } else if (g is DeviceTrust.Gate.NeedSecret || showSecret) {
            val mig = (g as? DeviceTrust.Gate.NeedSecret)?.migration == true
            Text(if (mig) "تحديث مهم: اكتب الـ PIN القديم مرة واحدة، وهنديك كلمات استرجاع بدله." else "اكتب كلمات الاسترجاع (12 كلمة)", style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(secret, { secret = it }, label = { Text(if (mig) "الـ PIN" else "الكلمات") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && secret.isNotBlank(), onClick = {
                busy = true; error = null
                scope.launch {
                    var np: String? = null
                    val e = DeviceTrust.openWithSecret(c, uid, secret) { np = it }
                    busy = false
                    if (e != null) { error = e; secret = "" }
                    else if (np != null) { phrase = np; gate = DeviceTrust.Gate.NewPhrase(np!!) }
                    else { ListenerService.start(c); onUnlocked() }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "ثواني..." else "فتح") }
        } else if (g is DeviceTrust.Gate.Stuck) {
            Text(g.msg, color = MaterialTheme.colorScheme.error)
        }
        TextButton(onClick = { MailApi.signOut(c, uid); onChanged() }) { Text("خروج من الحساب") }
        }
    }
}

/** طلبات الأجهزة الجديدة: قبول أو رفض (بيظهر فوق الوارد). */
@Composable
private fun DeviceRequests(uid: String) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var reqs by remember { mutableStateOf<List<DeviceTrust.Dev>>(emptyList()) }
    LaunchedEffect(uid) {
        while (true) {
            reqs = try { if (DeviceTrust.loadLocal(c, uid)) DeviceTrust.readDoc(c, uid).reqs else emptyList() } catch (_: Exception) { reqs }
            delay(5000)
        }
    }
    reqs.forEach { r ->
        Card(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("جهاز جديد عايز يدخل: ${r.name}", fontSize = 16.sp)
                Text("رقم التأكيد: ${DeviceTrust.checkCode(r.pub)} (لازم يطابق اللي ظاهر على الجهاز الجديد)", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { scope.launch { try { DeviceTrust.approve(c, uid, r); reqs = reqs - r; Toast.makeText(c, "اتقبل", Toast.LENGTH_SHORT).show() } catch (e: Exception) { Toast.makeText(c, friendlyError(e, "فشل"), Toast.LENGTH_LONG).show() } } }) { Text("قبول") }
                    OutlinedButton(onClick = { scope.launch { try { DeviceTrust.reject(c, uid, r.id); reqs = reqs - r } catch (_: Exception) { } } }) { Text("رفض") }
                }
            }
        }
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
                catch (e: Exception) { error = friendlyError(e, "حصل خطأ") }
                finally { busy = false }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "ثواني..." else "حفظ") }
        TextButton(onClick = onBack, enabled = !busy) { Text("رجوع") }
    }
}

@Composable
private fun InboxScreen(onAdd: () -> Unit, onLocked: () -> Unit, onChanged: () -> Unit, onRecovery: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var uid by remember { mutableStateOf(MailApi.activeUid(c)) }
    var items by remember { mutableStateOf<List<MailItem>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var pwOpen by remember { mutableStateOf(false) }
    if (pwOpen) ChangePasswordDialog(uid = uid, onDismiss = { pwOpen = false })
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
            catch (e: Exception) { error = friendlyError(e, "حصل خطأ") }
            loaded = true
            delay(6000)
        }
    }
    val fmt = remember { SimpleDateFormat("d/M HH:mm", Locale.getDefault()) }
    val accounts = MailApi.accounts(c)
    Column(Modifier.fillMaxSize()) {
        RaslHeader(
            subtitle = accounts.firstOrNull { it.uid == uid }?.email ?: "",
            trailing = {
                Box {
                    TextButton(onClick = { menu = true }) {
                        Text("الحسابات (${accounts.size}/${MailApi.MAX_ACCOUNTS})", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        accounts.forEach { a ->
                            DropdownMenuItem(text = { Text((if (a.uid == uid) "✔ " else "") + a.email) },
                                onClick = { menu = false; if (a.uid != uid) { MailApi.setActive(c, a.uid); onLocked() } })
                        }
                        if (accounts.size < MailApi.MAX_ACCOUNTS) DropdownMenuItem(text = { Text("+ إضافة إيميل") }, onClick = { menu = false; onAdd() })
                        DropdownMenuItem(text = { Text("سياسة الخصوصية") }, onClick = { menu = false; c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://creatix-chat.pages.dev/privacy")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) })
                        DropdownMenuItem(text = { Text("كلمات الاسترجاع") }, onClick = { menu = false; onRecovery() })
                        DropdownMenuItem(text = { Text("تغيير باسورد الحساب") }, onClick = { menu = false; pwOpen = true })
                        DropdownMenuItem(text = { Text("خروج من الحساب الحالي") }, onClick = { menu = false; MailApi.signOut(c, uid); onChanged() })
                    }
                }
            }
        )
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp)) {
            DeviceRequests(uid)
            error?.let { Text("${it}\nبنحاول تاني تلقائيًا...", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (loaded && items.isEmpty() && error == null) Text("مفيش رسايل لسه", Modifier.padding(top = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f)) {
                items(items.sortedByDescending { it.id in pinned }, key = { it.id }) { m ->
                    MailRow(
                        code = m.code,
                        purpose = m.purpose.ifBlank { "كود تحقق" },
                        from = m.from,
                        time = if (m.at > 0) fmt.format(Date(m.at)) else "",
                        pinned = m.id in pinned,
                        onCopy = {
                            (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("code", m.code))
                            Toast.makeText(c, "اتنسخ", Toast.LENGTH_SHORT).show()
                        },
                        onPin = { togglePin(m.id) },
                        onDelete = {
                            scope.launch {
                                try { MailApi.delete(c, m.id, uid); items = items.filterNot { it.id == m.id } } catch (_: Exception) { }
                            }
                        }
                    )
                }
            }
        }
    }
}
