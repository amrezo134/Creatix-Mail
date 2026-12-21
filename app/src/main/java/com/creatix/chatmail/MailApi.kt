package com.creatix.chatmail

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import com.creatix.chatmail.i18n.I18n
import com.creatix.chatmail.R

/** رسالة كود في صندوق الوارد. */
data class MailItem(val id: String, val code: String, val purpose: String, val from: String, val at: Long, val used: Boolean)

/**
 * كل الكلام مع Firebase بـ REST (نفس مشروع Chatapp ونفس الحساب)، من غير SDK ومن غير google-services.
 * بنحفظ refresh token بس على الجهاز، ومبنحفظش الباسورد.
 *
 * حماية الـ PIN: الـ PIN نفسه مش متخزن في أي حتة (ولا حتى هاش). أول ما يتعمل، التطبيق بيولّد
 * مفتاح RSA للميل، والمفتاح الخاص بيتشفر بمفتاح متاشتق من الـ PIN (PBKDF2 + AES-GCM) ويتخزن
 * على مستند المستخدم. فتح التطبيق = فك تشفير المفتاح الخاص محليا: PIN غلط يعني فك تشفير فاشل.
 * الأكواد الجديدة بتتكتب مشفرة بالمفتاح العام (من Chatapp 2.52)، فحتى اللي معاه الإيميل والباسورد
 * ويقرا قاعدة البيانات مباشرة يشوف نص مشفر من غير الـ PIN.
 */
object MailApi {
    internal val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private fun key(c: Context) = c.getString(c.resources.getIdentifier("firebase_api_key", "string", c.packageName))
    private fun project(c: Context) = c.getString(c.resources.getIdentifier("firebase_project_id", "string", c.packageName))
    internal fun prefs(c: Context) = c.applicationContext.getSharedPreferences("mail", Context.MODE_PRIVATE)

    /** أكّد إنه حفظ كلمات الاسترجاع؟ العلامة على الجهاز، والشاشة الإجبارية بتظهر لحد ما تتسجل. */
    fun wordsConfirmed(c: Context, uid: String) = prefs(c).getBoolean("words_confirmed_$uid", false)
    fun setWordsConfirmed(c: Context, uid: String, v: Boolean) {
        prefs(c).edit().putBoolean("words_confirmed_$uid", v).apply()
    }

    const val MAX_ACCOUNTS = 6
    /** النطاق اللي بیتاخده أي حساب جديد. */
    const val DOMAIN = "rasl.com"
    /** نطاقات الحسابات القديمة — لسه بتشتغل عادي، مفيش أي حاجة بترفضها. */
    val LEGACY_DOMAINS = listOf("chat.com")
    const val MASKED = "••••••"
    private const val PIN_ITERATIONS = 100_000

    data class Account(val uid: String, val email: String, val refresh: String)

    private val tokens = HashMap<String, Pair<String, Long>>()

    /** المفاتيح الخاصة بعد فكها بالـ PIN: في الذاكرة بس، بتتمسح مع قفل التطبيق أو خروجه. */
    internal val privKeys = HashMap<String, java.security.PrivateKey>()

    fun accounts(c: Context): List<Account> = try {
        val a = org.json.JSONArray(prefs(c).getString("accounts", "[]"))
        (0 until a.length()).map { val o = a.getJSONObject(it); Account(o.getString("uid"), o.getString("email"), o.getString("refresh")) }
    } catch (_: Exception) { emptyList() }

    private fun saveAccounts(c: Context, list: List<Account>) {
        val a = org.json.JSONArray()
        list.forEach { a.put(JSONObject().put("uid", it.uid).put("email", it.email).put("refresh", it.refresh)) }
        prefs(c).edit().putString("accounts", a.toString()).apply()
    }

    fun activeUid(c: Context): String {
        val list = accounts(c)
        val u = prefs(c).getString("active", "") ?: ""
        return if (list.any { it.uid == u }) u else list.firstOrNull()?.uid ?: ""
    }
    fun setActive(c: Context, uid: String) { prefs(c).edit().putString("active", uid).apply() }
    fun activeEmail(c: Context): String = accounts(c).firstOrNull { it.uid == activeUid(c) }?.email ?: ""
    fun signedIn(c: Context) = accounts(c).isNotEmpty()

    private fun addAccount(c: Context, a: Account) {
        val list = accounts(c)
        if (list.none { it.uid == a.uid } && list.size >= MAX_ACCOUNTS) throw Exception(I18n.s(R.string.reached_limit_emails_phone, MAX_ACCOUNTS))
        saveAccounts(c, list.filterNot { it.uid == a.uid } + a)
        setActive(c, a.uid)
    }

    fun signOut(c: Context, uid: String) {
        saveAccounts(c, accounts(c).filterNot { it.uid == uid })
        tokens.remove(uid)
        privKeys.remove(uid)
        prefs(c).edit().remove("privenc_$uid").remove("pinfails_$uid").remove("pinlock_$uid").apply()
    }

    private fun err(raw: String): Exception {
        val m = try { JSONObject(raw).getJSONObject("error").getString("message") } catch (_: Exception) { "" }
        val ar = when {
            m.contains("INVALID_LOGIN_CREDENTIALS") || m.contains("INVALID_PASSWORD") || m.contains("EMAIL_NOT_FOUND") -> I18n.s(R.string.wrong_email_password)
            m.contains("EMAIL_EXISTS") -> I18n.s(R.string.name_taken_pick_another)
            m.contains("WEAK_PASSWORD") -> I18n.s(R.string.weak_password_least_6_characters)
            m.contains("TOO_MANY_ATTEMPTS") -> I18n.s(R.string.too_many_tries_try_again_in_bit)
            m.contains("USER_DISABLED") -> I18n.s(R.string.account_disabled)
            else -> I18n.s(R.string.something_went_wrong_try_again_2)
        }
        return Exception(ar)
    }

    private fun recoveryUrl() = "https://chatapp-upload-api.amrezo134.workers.dev/auth/recover"

    /**
     * استرجاع من غير باسورد: السيرفر بيتأكد من كلمات الاسترجاع ضد mailPrivEnc ويرجّع custom token،
     * وبنعمل بيه جلسة عادية. المفتاح على السيرفر مقفول لحد ما يتفعّل، وساعتها بنقول إنه مش متاح.
     */
    suspend fun recoverWithWords(c: Context, email: String, phrase: String): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("email", email.trim()).put("words", DeviceTrust.normalize(phrase))
        val req = Request.Builder().url(recoveryUrl())
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val custom = http.newCall(req).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (r.code == 404 || r.code == 501 || r.code == 503) throw Exception(I18n.s(R.string.recovery_without_signing_in_isnt_available))
            if (!r.isSuccessful) {
                if (raw.contains("bad_words")) throw Exception(I18n.s(R.string.wrong_words))
                if (raw.contains("too_many")) throw Exception(I18n.s(R.string.too_many_tries_try_again_in_bit))
                throw Exception(I18n.s(R.string.couldnt_recover_account_try_again))
            }
            JSONObject(raw).optString("customToken").ifBlank { throw Exception(I18n.s(R.string.unexpected_reply_server)) }
        }
        val body2 = JSONObject().put("token", custom).put("returnSecureToken", true)
        val req2 = Request.Builder()
            .url("https://identitytoolkit.googleapis.com/v1/accounts:signInWithCustomToken?key=${key(c)}")
            .post(body2.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req2).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw err(raw)
            val j = JSONObject(raw)
            val uid = j.getString("localId")
            tokens[uid] = j.getString("idToken") to System.currentTimeMillis()
            addAccount(c, Account(uid, email.trim(), j.getString("refreshToken")))
        }
        true
    }

    /** تغيير باسورد الحساب من جلسة قائمة (Firebase: accounts:update بالـ idToken). */
    suspend fun setPassword(c: Context, uid: String, newPassword: String): Unit = withContext(Dispatchers.IO) {
        val t = token(c, uid)
        val body = JSONObject().put("idToken", t).put("password", newPassword).put("returnSecureToken", false)
        val req = Request.Builder()
            .url("https://identitytoolkit.googleapis.com/v1/accounts:update?key=${key(c)}")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                when {
                    raw.contains("CREDENTIAL_TOO_OLD_LOGIN_AGAIN") -> throw Exception(I18n.s(R.string.session_old_sign_out_sign_in_again))
                    raw.contains("WEAK_PASSWORD") -> throw Exception(I18n.s(R.string.weak_password_least_6_characters))
                    else -> throw err(raw)
                }
            }
        }
    }

    /**
     * بيتأكد من باسورد الحساب من غير ما يلمس الجلسة الحالية.
     *
     * بنجرّب signInWithPassword بـ returnSecureToken=false وبناكل النتيجة: مفيش توكن بيتحفظ،
     * والـ refresh token اللي على الجهاز ما بيتغيّرش، فالمستخدم ما بيتطردش ولا بيتسجل خروجه.
     * بيرجّع true لو الباسورد صح، وfalse لو غلط. rate limit من جوجل بيطلع كاستثناء عشان يبان للمستخدم.
     */
    suspend fun verifyPassword(c: Context, uid: String, password: String): Boolean = withContext(Dispatchers.IO) {
        val email = accounts(c).firstOrNull { it.uid == uid }?.email ?: activeEmail(c)
        if (email.isBlank() || password.isBlank()) return@withContext false
        val body = JSONObject().put("email", email.trim()).put("password", password).put("returnSecureToken", false)
        val req = Request.Builder()
            .url("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=${key(c)}")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            if (r.isSuccessful) true else {
                val raw = r.body?.string().orEmpty()
                if (raw.contains("TOO_MANY_ATTEMPTS")) throw Exception(I18n.s(R.string.too_many_tries_try_again_in_bit))
                false
            }
        }
    }

    suspend fun signIn(c: Context, email: String, password: String) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("email", email.trim()).put("password", password).put("returnSecureToken", true)
        val req = Request.Builder()
            .url("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=${key(c)}")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw err(raw)
            val j = JSONObject(raw)
            tokens[j.getString("localId")] = j.getString("idToken") to System.currentTimeMillis()
            addAccount(c, Account(j.getString("localId"), email.trim(), j.getString("refreshToken")))
        }
    }

    /** إنشاء إيميل جديد جوه التطبيق: حساب Firebase بإيميل name@rasl.com + مستند مستخدم عشان يشتغل في Chatapp.
     *  الحسابات القديمة على chat.com زي ما هي: Firebase Auth مش بيفرّق بين النطاقين، ومفيش أي تحقق بيرفضهم. */
    suspend fun signUp(c: Context, first: String, last: String, birth: String, gender: String, name: String, password: String) = withContext(Dispatchers.IO) {
        if (accounts(c).size >= MAX_ACCOUNTS) throw Exception(I18n.s(R.string.reached_limit_emails_phone, MAX_ACCOUNTS))
        val email = "${name.trim().lowercase()}@$DOMAIN"
        val body = JSONObject().put("email", email).put("password", password).put("returnSecureToken", true)
        val req = Request.Builder()
            .url("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=${key(c)}")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val j = http.newCall(req).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw err(raw)
            JSONObject(raw)
        }
        val uid = j.getString("localId")
        val idt = j.getString("idToken")
        tokens[uid] = idt to System.currentTimeMillis()
        addAccount(c, Account(uid, email, j.getString("refreshToken")))
        fun sv(v: String) = JSONObject().put("stringValue", v)
        val fields = JSONObject()
            .put("uid", sv(uid)).put("displayName", sv("${first.trim()} ${last.trim()}")).put("email", sv(email))
            .put("photoUrl", sv("")).put("bio", sv("")).put("birthDate", sv(birth)).put("gender", sv(gender))
            .put("online", JSONObject().put("booleanValue", false))
            .put("lastSeen", JSONObject().put("integerValue", "0"))
        val pr = Request.Builder().url("${base(c)}/users/$uid")
            .header("Authorization", "Bearer $idt")
            .patch(JSONObject().put("fields", fields).toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(pr).execute().use { r ->
            if (!r.isSuccessful) throw Exception(I18n.s(R.string.email_was_created_but_profile_wasnt_saved, r.code))
        }
    }

    internal suspend fun token(c: Context, uid: String): String = withContext(Dispatchers.IO) {
        val cached = tokens[uid]
        if (cached != null && System.currentTimeMillis() - cached.second < 50 * 60 * 1000L) return@withContext cached.first
        val acc = accounts(c).firstOrNull { it.uid == uid } ?: throw Exception(I18n.s(R.string.sign_in_first))
        val req = Request.Builder().url("https://securetoken.googleapis.com/v1/token?key=${key(c)}")
            .post(FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", acc.refresh).build()).build()
        http.newCall(req).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw Exception(I18n.s(R.string.session_ended_sign_in_again))
            val j = JSONObject(raw)
            val t = j.getString("id_token")
            tokens[uid] = t to System.currentTimeMillis()
            val nr = j.optString("refresh_token", acc.refresh)
            if (nr != acc.refresh) saveAccounts(c, accounts(c).map { if (it.uid == uid) it.copy(refresh = nr) else it })
            t
        }
    }

    internal fun base(c: Context) = "https://firestore.googleapis.com/v1/projects/${project(c)}/databases/(default)/documents"

    private fun str(f: JSONObject, k: String) = f.optJSONObject(k)?.optString("stringValue").orEmpty()

    suspend fun inbox(c: Context, uid: String = activeUid(c), pageSize: Int = 50): List<MailItem> = withContext(Dispatchers.IO) {
        val t = token(c, uid)
        val req = Request.Builder()
            .url("${base(c)}/mail/$uid/inbox?pageSize=$pageSize&orderBy=${java.net.URLEncoder.encode("at desc", "UTF-8")}")
            .header("Authorization", "Bearer $t").get().build()
        http.newCall(req).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (r.code == 403) throw Exception(I18n.s(R.string.no_access_inbox_rules_arent_published_yet))
            if (!r.isSuccessful) throw Exception(I18n.s(R.string.couldnt_load_inbox, r.code))
            val arr = JSONObject(raw).optJSONArray("documents")
            val out = ArrayList<MailItem>()
            if (arr != null) for (i in 0 until arr.length()) {
                val d = arr.getJSONObject(i)
                val f = d.optJSONObject("fields") ?: continue
                val at = f.optJSONObject("at")
                val ms = at?.optString("integerValue")?.toLongOrNull()
                    ?: at?.optString("timestampValue")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
                val ct = str(f, "ct")
                val codeText = if (ct.isNotBlank()) decrypt(uid, ct) else str(f, "code")
                out.add(MailItem(d.getString("name").substringAfterLast('/'), codeText, str(f, "purpose"), str(f, "from"), ms,
                    f.optJSONObject("used")?.optBoolean("booleanValue") ?: false))
            }
            out
        }
    }

    suspend fun delete(c: Context, id: String, uid: String = activeUid(c)) = withContext(Dispatchers.IO) {
        val t = token(c, uid)
        http.newCall(Request.Builder().url("${base(c)}/mail/$uid/inbox/$id").header("Authorization", "Bearer $t").delete().build())
            .execute().close()
    }

    // ================= حماية الـ PIN وتشفير الأكواد =================

    internal fun b64e(b: ByteArray): String = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    internal fun b64d(s: String): ByteArray = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)

    internal fun pinKey(pin: String, salt: ByteArray): javax.crypto.spec.SecretKeySpec {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, PIN_ITERATIONS, 256)
        val skf = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return javax.crypto.spec.SecretKeySpec(skf.generateSecret(spec).encoded, "AES")
    }

    /** فك تشفير كود وصل مشفر بالمفتاح العام للميل. */
    private fun decrypt(uid: String, ct: String): String {
        val pk = privKeys[uid] ?: return MASKED
        return try {
            val cipher = javax.crypto.Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, pk)
            String(cipher.doFinal(b64d(ct)), Charsets.UTF_8)
        } catch (_: Exception) { MASKED }
    }

    fun unlockWithKey(uid: String, pkcs8: ByteArray): Boolean = try {
        privKeys[uid] = java.security.KeyFactory.getInstance("RSA").generatePrivate(java.security.spec.PKCS8EncodedKeySpec(pkcs8)); true
    } catch (_: Exception) { false }
    fun privateKeyBytes(uid: String): ByteArray? = privKeys[uid]?.encoded
    fun setKeyPair(uid: String, kp: java.security.KeyPair) { privKeys[uid] = kp.private }

    fun isUnlocked(uid: String) = privKeys.containsKey(uid)
    fun lock(uid: String) { privKeys.remove(uid) }
    fun hasPin(c: Context, uid: String) = prefs(c).getString("privenc_$uid", "").orEmpty().isNotBlank()

    /** يتأكد إن عندنا نسخة محلية من المفتاح المغلّف (بعد إعادة تثبيت مثلا). false = الحساب لسه معملش PIN. */
    suspend fun ensurePinBlob(c: Context, uid: String): Boolean = withContext(Dispatchers.IO) {
        if (hasPin(c, uid)) return@withContext true
        val t = token(c, uid)
        val req = Request.Builder().url("${base(c)}/users/$uid?mask.fieldPaths=mailPrivEnc")
            .header("Authorization", "Bearer $t").get().build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return@withContext false
            val blob = JSONObject(r.body?.string().orEmpty()).optJSONObject("fields")
                ?.optJSONObject("mailPrivEnc")?.optString("stringValue").orEmpty()
            if (blob.isBlank()) false else { prefs(c).edit().putString("privenc_$uid", blob).apply(); true }
        }
    }

    /** إنشاء PIN: مفتاح RSA جديد للميل + تخزين الخاص مغلّف بالـ PIN والعام علني على مستند المستخدم. */
    suspend fun setupPin(c: Context, uid: String, pin: String) = withContext(Dispatchers.IO) {
        if (!pin.matches(Regex("^\\d{4,6}$"))) throw Exception(I18n.s(R.string.pin_4_6_digits))
        val kpg = java.security.KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, pinKey(pin, salt), javax.crypto.spec.GCMParameterSpec(128, iv))
        val blob = b64e(salt + iv + cipher.doFinal(kp.private.encoded))
        val pub = b64e(kp.public.encoded)
        val t = token(c, uid)
        fun sv(v: String) = JSONObject().put("stringValue", v)
        fun lv(v: Long) = JSONObject().put("integerValue", v.toString())
        val fields = JSONObject().put("mailPub", sv(pub)).put("mailPrivEnc", sv(blob))
            .put("pinFails", lv(0)).put("pinLockUntil", lv(0))
        val req = Request.Builder()
            .url("${base(c)}/users/$uid?updateMask.fieldPaths=mailPub&updateMask.fieldPaths=mailPrivEnc&updateMask.fieldPaths=pinFails&updateMask.fieldPaths=pinLockUntil")
            .header("Authorization", "Bearer $t")
            .patch(JSONObject().put("fields", fields).toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r -> if (!r.isSuccessful) throw Exception(I18n.s(R.string.couldnt_save_pin, r.code)) }
        prefs(c).edit().putString("privenc_$uid", blob).putInt("pinfails_$uid", 0).putLong("pinlock_$uid", 0).apply()
        privKeys[uid] = kp.private
    }

    private suspend fun savePinState(c: Context, uid: String, fails: Int, until: Long) {
        prefs(c).edit().putInt("pinfails_$uid", fails).putLong("pinlock_$uid", until).apply()
        // انعكاس على مستند المستخدم عشان القفل يشتغل عبر الأجهزة (أفضل جهد)
        try {
            val t = token(c, uid)
            fun lv(v: Long) = JSONObject().put("integerValue", v.toString())
            val fields = JSONObject().put("pinFails", lv(fails.toLong())).put("pinLockUntil", lv(until))
            val req = Request.Builder()
                .url("${base(c)}/users/$uid?updateMask.fieldPaths=pinFails&updateMask.fieldPaths=pinLockUntil")
                .header("Authorization", "Bearer $t")
                .patch(JSONObject().put("fields", fields).toString().toRequestBody("application/json".toMediaType())).build()
            http.newCall(req).execute().close()
        } catch (_: Exception) { }
    }

    /** null = اتفتح، غير كده رسالة الخطأ. */
    suspend fun unlock(c: Context, uid: String, pin: String): String? = withContext(Dispatchers.IO) {
        if (isUnlocked(uid)) return@withContext null
        var fails = prefs(c).getInt("pinfails_$uid", 0)
        var lockUntil = prefs(c).getLong("pinlock_$uid", 0)
        var blob = prefs(c).getString("privenc_$uid", "") ?: ""
        // آخر حالة من السيرفر (لو فيه نت)، عشان القفل وعدد المحاولات يبقوا عبر الأجهزة
        try {
            val t = token(c, uid)
            val req = Request.Builder()
                .url("${base(c)}/users/$uid?mask.fieldPaths=mailPrivEnc&mask.fieldPaths=pinFails&mask.fieldPaths=pinLockUntil")
                .header("Authorization", "Bearer $t").get().build()
            http.newCall(req).execute().use { r ->
                if (r.isSuccessful) {
                    val f = JSONObject(r.body?.string().orEmpty()).optJSONObject("fields")
                    if (f != null) {
                        f.optJSONObject("pinFails")?.optString("integerValue")?.toIntOrNull()?.let { fails = it }
                        f.optJSONObject("pinLockUntil")?.optString("integerValue")?.toLongOrNull()?.let { lockUntil = it }
                        val remote = f.optJSONObject("mailPrivEnc")?.optString("stringValue").orEmpty()
                        if (remote.isNotBlank() && remote != blob) { blob = remote; prefs(c).edit().putString("privenc_$uid", blob).apply() }
                    }
                }
            }
        } catch (_: Exception) { }
        if (blob.isBlank()) return@withContext I18n.s(R.string.account_has_no_pin_yet)
        val now = System.currentTimeMillis()
        if (lockUntil > now) return@withContext I18n.s(R.string.locked_moment_after_wrong_tries_try_again, (lockUntil - now + 59_999) / 60_000)
        try {
            val raw = b64d(blob)
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, pinKey(pin, raw.copyOfRange(0, 16)),
                javax.crypto.spec.GCMParameterSpec(128, raw.copyOfRange(16, 28)))
            val pkcs8 = cipher.doFinal(raw.copyOfRange(28, raw.size))
            privKeys[uid] = java.security.KeyFactory.getInstance("RSA").generatePrivate(java.security.spec.PKCS8EncodedKeySpec(pkcs8))
            if (fails != 0 || lockUntil != 0L) savePinState(c, uid, 0, 0)
            null
        } catch (_: Exception) {
            fails++
            val lockMin = when { fails < 5 -> 0; fails < 10 -> 5; fails < 15 -> 30; else -> 120 }
            val until = if (lockMin > 0) now + lockMin * 60_000L else 0L
            savePinState(c, uid, fails, until)
            if (lockMin > 0) I18n.s(R.string.too_many_wrong_tries_locked_minutes, lockMin) else I18n.s(R.string.wrong_left_before_5_minute_lock, 5 - fails)
        }
    }

    // ================= اللون المشترك مع تطبيق الشات =================

    /** بيقرا users/{uid}.accent من نفس مشروع فايربيز (REST، مفيش SDK) */
    suspend fun accentOf(c: Context, uid: String = activeUid(c)): Int? = withContext(Dispatchers.IO) {
        runCatching {
            val t = token(c, uid)
            http.newCall(
                Request.Builder().url("${base(c)}/users/$uid").header("Authorization", "Bearer $t").get().build()
            ).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val f = JSONObject(r.body?.string().orEmpty()).optJSONObject("fields") ?: return@use null
                f.optJSONObject("accent")?.optString("integerValue")?.toIntOrNull()
            }
        }.getOrNull()
    }

    /** بيكتب اللون في نفس المستند عشان تطبيق الشات يشوفه */
    suspend fun setAccent(c: Context, value: Int, uid: String = activeUid(c)): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val t = token(c, uid)
            val body = JSONObject().put("fields", JSONObject().put("accent", JSONObject().put("integerValue", value.toString())))
            http.newCall(
                Request.Builder()
                    .url("${base(c)}/users/$uid?updateMask.fieldPaths=accent")
                    .header("Authorization", "Bearer $t")
                    .patch(okhttp3.RequestBody.create("application/json".toMediaTypeOrNull(), body.toString()))
                    .build()
            ).execute().use { r -> r.isSuccessful }
        }.getOrDefault(false)
    }

}
