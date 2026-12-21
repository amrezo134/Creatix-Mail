package com.creatix.chatmail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.creatix.chatmail.i18n.I18n
import com.creatix.chatmail.R

/**
 * كلمات الاسترجاع.
 *
 * [forced] = true: شاشة إجبارية فوق الوارد لحساب قديم لسه ما أكّدش إنه حفظ كلماته.
 *   مينفعش تتقفل غير لما يعلّم «حفظت الكلمات». ولو حصلت مشكلة (جهاز مش موثوق، مفتاح مقفول،
 *   أو مفيش نت) بتظهر المشكلة وبزرار يكمّل بيه — مش شاشة فاضية ولا لوب مقفول.
 * [forced] = false: مسار متعمد من الإعدادات لتجديد الكلمات.
 *
 * في الحالتين: الكلمات القديمة بتبطل بمجرد ما كلمات جديدة تتكتب (mailPrivEnc بيتبدّل).
 */
@Composable
fun RecoveryWordsScreen(
    uid: String,
    forced: Boolean = false,
    onBack: () -> Unit = {},
    onConfirmed: () -> Unit = {}
) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val trusted = remember { DeviceTrust.loadLocal(c, uid) }
    val unlocked = remember { MailApi.privateKeyBytes(uid) != null }
    val blocked = !trusted || !unlocked
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var phrase by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    // تغيير الكلمات محتاج باسورد الحساب: بنتأكد منه قبل ما نولّد كلمات جديدة
    var askPw by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var pwErr by remember { mutableStateOf<String?>(null) }
    var pwBusy by remember { mutableStateOf(false) }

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
                Toast.makeText(c, I18n.s(R.string.file_saved), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(c, I18n.s(R.string.couldnt_save_file), Toast.LENGTH_LONG).show()
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            RaslHeader(subtitle = I18n.s(R.string.recovery_words_2))
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                if (blocked) {
                    Text(I18n.s(R.string.cant_show_words_right_now), fontSize = 18.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (!trusted) I18n.s(R.string.device_isnt_trusted_account_open_app)
                        else I18n.s(R.string.key_locked_right_now_so_we_cant_write_new),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(I18n.s(R.string.back)) }
                    if (forced) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onConfirmed, modifier = Modifier.fillMaxWidth()) { Text(I18n.s(R.string.continue_without_saving)) }
                    }
                    return@Column
                }

                val ph = phrase
                if (ph == null) {
                    Text(if (forced) I18n.s(R.string.recovery_words_2) else I18n.s(R.string.new_recovery_words), fontSize = 20.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (forced) I18n.s(R.string.words_shown_once_only_we_cant_show_them)
                        else I18n.s(R.string.when_create_new_words_old_ones_stop),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    error?.let { Spacer(Modifier.height(8.dp)); Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        enabled = !busy,
                        onClick = { pw = ""; pwErr = null; askPw = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (busy) I18n.s(R.string.one_moment) else I18n.s(R.string.create_new_words)) }
                    if (askPw) AlertDialog(
                        onDismissRequest = { if (!pwBusy) askPw = false },
                        title = { Text(I18n.s(R.string.account_password)) },
                        text = {
                            Column {
                                Text(
                                    I18n.s(R.string.changing_recovery_words_needs_rasl_mail),
                                    fontSize = 13.sp
                                )
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = pw, onValueChange = { pw = it; pwErr = null },
                                    label = { Text(I18n.s(R.string.password)) }, singleLine = true,
                                    enabled = !pwBusy, isError = pwErr != null,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                                )
                                pwErr?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = !pwBusy && pw.isNotBlank(),
                                onClick = {
                                    pwBusy = true; pwErr = null
                                    scope.launch {
                                        try {
                                            if (!MailApi.verifyPassword(c, uid, pw)) {
                                                pwErr = I18n.s(R.string.wrong_password_words_unchanged)
                                            } else {
                                                askPw = false
                                                busy = true
                                                try {
                                                    val fresh = DeviceTrust.newPhrase(c)
                                                    DeviceTrust.setRecovery(c, uid, fresh)
                                                    phrase = fresh
                                                } catch (e: Exception) {
                                                    error = friendlyError(e, I18n.s(R.string.couldnt_create_new_words_old_words))
                                                }
                                                busy = false
                                            }
                                        } catch (e: Exception) {
                                            pwErr = friendlyError(e, I18n.s(R.string.couldnt_check_password_try_again))
                                        }
                                        pwBusy = false
                                    }
                                }
                            ) { Text(if (pwBusy) I18n.s(R.string.checking) else I18n.s(R.string.confirm)) }
                        },
                        dismissButton = { TextButton(enabled = !pwBusy, onClick = { askPw = false }) { Text(I18n.s(R.string.cancel)) } }
                    )
                    if (!forced) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(I18n.s(R.string.cancel)) }
                    }
                } else {
                    Text(I18n.s(R.string.recovery_words), fontSize = 20.sp)
                    Text(
                        I18n.s(R.string.write_them_down_save_them_somewhere_safe_2),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text(ph, Modifier.padding(16.dp), fontSize = 18.sp) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("recovery", ph))
                            Toast.makeText(c, I18n.s(R.string.copied), Toast.LENGTH_SHORT).show()
                        }) { Text(I18n.s(R.string.copy)) }
                        OutlinedButton(onClick = {
                            val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(android.content.Intent.EXTRA_SUBJECT, c.getString(R.string.share_recovery_subject, c.getString(R.string.app_name)))
                                .putExtra(android.content.Intent.EXTRA_TEXT, c.getString(R.string.share_recovery_text, c.getString(R.string.app_name), uid) + ":\n" + ph)
                            c.startActivity(android.content.Intent.createChooser(i, I18n.s(R.string.save_words_file)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Text(I18n.s(R.string.save_share)) }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { saveWordsLauncher.launch("rasl-recovery.txt") },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(I18n.s(R.string.download_txt_file)) }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(saved, { saved = it }); Text(I18n.s(R.string.i_saved_words)) }
                    Button(
                        enabled = saved,
                        onClick = { MailApi.setWordsConfirmed(c, uid, true); onConfirmed() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(I18n.s(R.string.done)) }
                }
            }
        }
    }
}


/**
 * «نسيت الباسوورد؟» من شاشة الدخول: كلمات الاسترجاع، بعدها باسورد جديد.
 *
 * الكلمات بتتحقق على السيرفر (mailPrivEnc) والرد custom token، وبنعمل بيه جلسة، وبعدها
 * الباسورد بيتغير من الجلسة نفسها. لو السيرفر لسه مقفول بنقول للمستخدم إنه مش متاح دلوقتي
 * بدل ما الشاشة تفشل في صمت.
 */
@Composable
fun ForgotPasswordDialog(initialEmail: String, onDone: () -> Unit, onDismiss: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf(initialEmail) }
    var words by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(I18n.s(R.string.forgot_password_2)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(I18n.s(R.string.type_email_recovery_words_12_words_then), fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(email, { email = it; err = null }, label = { Text(I18n.s(R.string.email)) }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(words, { words = it; err = null }, label = { Text(I18n.s(R.string.n_12_words)) }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(pw, { pw = it; err = null }, label = { Text(I18n.s(R.string.new_password)) }, singleLine = true, enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(pw2, { pw2 = it; err = null }, label = { Text(I18n.s(R.string.confirm_password)) }, singleLine = true, enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                err?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && email.isNotBlank() && words.isNotBlank() && pw.length >= 6,
                onClick = {
                    if (pw != pw2) { err = I18n.s(R.string.passwords_dont_match); return@TextButton }
                    busy = true; err = null
                    scope.launch {
                        try {
                            MailApi.recoverWithWords(c, email, words)
                            val uid = MailApi.activeUid(c)
                            MailApi.setPassword(c, uid, pw)
                            onDone()
                        } catch (e: Exception) {
                            err = friendlyError(e, I18n.s(R.string.couldnt_finish_recovery))
                        }
                        busy = false
                    }
                }
            ) { Text(if (busy) I18n.s(R.string.checking_2) else I18n.s(R.string.continue_action)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(I18n.s(R.string.cancel)) } }
    )
}

/** تغيير الباسورد وإنت داخل التطبيق: كلمات الاسترجاع الأول، وبعدها الباسورد الجديد. */
@Composable
fun ChangePasswordDialog(uid: String, onDismiss: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var words by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(I18n.s(R.string.new_password_2)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(I18n.s(R.string.words_checked_first_then_password_changes), fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(words, { words = it; err = null }, label = { Text(I18n.s(R.string.n_12_words)) }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(pw, { pw = it; err = null }, label = { Text(I18n.s(R.string.new_password)) }, singleLine = true, enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(pw2, { pw2 = it; err = null }, label = { Text(I18n.s(R.string.confirm_password)) }, singleLine = true, enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                err?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && words.isNotBlank() && pw.length >= 6,
                onClick = {
                    if (pw != pw2) { err = I18n.s(R.string.passwords_dont_match); return@TextButton }
                    busy = true; err = null
                    scope.launch {
                        try {
                            val ok = DeviceTrust.openWithSecret(c, uid, DeviceTrust.normalize(words)) { }
                            if (ok == null) err = I18n.s(R.string.wrong_words_password_unchanged)
                            else { MailApi.setPassword(c, uid, pw); onDismiss() }
                        } catch (e: Exception) {
                            err = friendlyError(e, I18n.s(R.string.couldnt_change_password))
                        }
                        busy = false
                    }
                }
            ) { Text(if (busy) I18n.s(R.string.checking_2) else I18n.s(R.string.change)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(I18n.s(R.string.cancel)) } }
    )
}
