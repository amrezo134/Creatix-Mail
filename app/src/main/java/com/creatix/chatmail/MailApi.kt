package com.creatix.chatmail

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** رسالة كود في صندوق الوارد. */
data class MailItem(val id: String, val code: String, val purpose: String, val from: String, val at: Long, val used: Boolean)

/**
 * كل الكلام مع Firebase بـ REST (نفس مشروع Chatapp ونفس الحساب)، من غير SDK ومن غير google-services.
 * بنحفظ refresh token بس على الجهاز، ومبنحفظش الباسورد.
 */
object MailApi {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private fun key(c: Context) = c.getString(c.resources.getIdentifier("firebase_api_key", "string", c.packageName))
    private fun project(c: Context) = c.getString(c.resources.getIdentifier("firebase_project_id", "string", c.packageName))
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("mail", Context.MODE_PRIVATE)

    const val MAX_ACCOUNTS = 6
    const val DOMAIN = "chat.com"

    data class Account(val uid: String, val email: String, val refresh: String)

    private val tokens = HashMap<String, Pair<String, Long>>()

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
        if (list.none { it.uid == a.uid } && list.size >= MAX_ACCOUNTS) throw Exception("وصلت للحد الأقصى: $MAX_ACCOUNTS إيميلات على الجهاز")
        saveAccounts(c, list.filterNot { it.uid == a.uid } + a)
        setActive(c, a.uid)
    }

    fun signOut(c: Context, uid: String) {
        saveAccounts(c, accounts(c).filterNot { it.uid == uid })
        tokens.remove(uid)
    }

    private fun err(raw: String): Exception {
        val m = try { JSONObject(raw).getJSONObject("error").getString("message") } catch (_: Exception) { "" }
        val ar = when {
            m.contains("INVALID_LOGIN_CREDENTIALS") || m.contains("INVALID_PASSWORD") || m.contains("EMAIL_NOT_FOUND") -> "الإيميل أو الباسورد غلط"
            m.contains("EMAIL_EXISTS") -> "الاسم ده متاخد، اختار اسم تاني"
            m.contains("WEAK_PASSWORD") -> "الباسورد ضعيف، 6 حروف على الأقل"
            m.contains("TOO_MANY_ATTEMPTS") -> "محاولات كتير، جرب بعد شوية"
            m.contains("USER_DISABLED") -> "الحساب موقوف"
            else -> "حصل خطأ، جرب تاني"
        }
        return Exception(ar)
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

    /** إنشاء إيميل جديد جوه التطبيق: حساب Firebase بإيميل name@chat.com + مستند مستخدم عشان يشتغل في Chatapp. */
    suspend fun signUp(c: Context, first: String, last: String, birth: String, gender: String, name: String, password: String) = withContext(Dispatchers.IO) {
        if (accounts(c).size >= MAX_ACCOUNTS) throw Exception("وصلت للحد الأقصى: $MAX_ACCOUNTS إيميلات على الجهاز")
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
            if (!r.isSuccessful) throw Exception("الإيميل اتعمل بس الملف الشخصي ما اتحفظش (${r.code}). سجل دخول من Chatapp وكمّل بياناتك.")
        }
    }

    private suspend fun token(c: Context, uid: String): String = withContext(Dispatchers.IO) {
        val cached = tokens[uid]
        if (cached != null && System.currentTimeMillis() - cached.second < 50 * 60 * 1000L) return@withContext cached.first
        val acc = accounts(c).firstOrNull { it.uid == uid } ?: throw Exception("سجل دخول الأول")
        val req = Request.Builder().url("https://securetoken.googleapis.com/v1/token?key=${key(c)}")
            .post(FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", acc.refresh).build()).build()
        http.newCall(req).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw Exception("الجلسة خلصت، سجل دخول تاني")
            val j = JSONObject(raw)
            val t = j.getString("id_token")
            tokens[uid] = t to System.currentTimeMillis()
            val nr = j.optString("refresh_token", acc.refresh)
            if (nr != acc.refresh) saveAccounts(c, accounts(c).map { if (it.uid == uid) it.copy(refresh = nr) else it })
            t
        }
    }

    private fun base(c: Context) = "https://firestore.googleapis.com/v1/projects/${project(c)}/databases/(default)/documents"

    private fun str(f: JSONObject, k: String) = f.optJSONObject(k)?.optString("stringValue").orEmpty()

    suspend fun inbox(c: Context, uid: String = activeUid(c)): List<MailItem> = withContext(Dispatchers.IO) {
        val t = token(c, uid)
        val req = Request.Builder()
            .url("${base(c)}/mail/$uid/inbox?pageSize=50&orderBy=${java.net.URLEncoder.encode("at desc", "UTF-8")}")
            .header("Authorization", "Bearer $t").get().build()
        http.newCall(req).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (r.code == 403) throw Exception("مفيش صلاحية لصندوق الوارد (القواعد لسه مش منشورة)")
            if (!r.isSuccessful) throw Exception("تعذر تحميل الوارد (${r.code})")
            val arr = JSONObject(raw).optJSONArray("documents")
            val out = ArrayList<MailItem>()
            if (arr != null) for (i in 0 until arr.length()) {
                val d = arr.getJSONObject(i)
                val f = d.optJSONObject("fields") ?: continue
                val at = f.optJSONObject("at")
                val ms = at?.optString("integerValue")?.toLongOrNull()
                    ?: at?.optString("timestampValue")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
                out.add(MailItem(d.getString("name").substringAfterLast('/'), str(f, "code"), str(f, "purpose"), str(f, "from"), ms,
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
}
