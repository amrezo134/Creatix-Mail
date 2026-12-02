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

    private var idToken = ""
    private var idTokenAt = 0L

    fun savedEmail(c: Context): String = prefs(c).getString("email", "") ?: ""
    fun uid(c: Context): String = prefs(c).getString("uid", "") ?: ""
    fun signedIn(c: Context) = !prefs(c).getString("refresh", "").isNullOrBlank()

    fun signOut(c: Context) {
        prefs(c).edit().clear().apply()
        idToken = ""
    }

    private fun err(raw: String): Exception {
        val m = try { JSONObject(raw).getJSONObject("error").getString("message") } catch (_: Exception) { "" }
        val ar = when {
            m.contains("INVALID_LOGIN_CREDENTIALS") || m.contains("INVALID_PASSWORD") || m.contains("EMAIL_NOT_FOUND") -> "الإيميل أو الباسورد غلط"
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
            idToken = j.getString("idToken"); idTokenAt = System.currentTimeMillis()
            prefs(c).edit().putString("refresh", j.getString("refreshToken")).putString("uid", j.getString("localId"))
                .putString("email", email.trim()).apply()
        }
    }

    private suspend fun token(c: Context): String = withContext(Dispatchers.IO) {
        if (idToken.isNotBlank() && System.currentTimeMillis() - idTokenAt < 50 * 60 * 1000L) return@withContext idToken
        val refresh = prefs(c).getString("refresh", "") ?: ""
        if (refresh.isBlank()) throw Exception("سجل دخول الأول")
        val req = Request.Builder().url("https://securetoken.googleapis.com/v1/token?key=${key(c)}")
            .post(FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refresh).build()).build()
        http.newCall(req).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw Exception("الجلسة خلصت، سجل دخول تاني")
            val j = JSONObject(raw)
            idToken = j.getString("id_token"); idTokenAt = System.currentTimeMillis()
            prefs(c).edit().putString("refresh", j.optString("refresh_token", refresh)).apply()
            idToken
        }
    }

    private fun base(c: Context) = "https://firestore.googleapis.com/v1/projects/${project(c)}/databases/(default)/documents"

    private fun str(f: JSONObject, k: String) = f.optJSONObject(k)?.optString("stringValue").orEmpty()

    suspend fun inbox(c: Context): List<MailItem> = withContext(Dispatchers.IO) {
        val t = token(c)
        val req = Request.Builder()
            .url("${base(c)}/mail/${uid(c)}/inbox?pageSize=50&orderBy=${java.net.URLEncoder.encode("at desc", "UTF-8")}")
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

    suspend fun delete(c: Context, id: String) = withContext(Dispatchers.IO) {
        val t = token(c)
        http.newCall(Request.Builder().url("${base(c)}/mail/${uid(c)}/inbox/$id").header("Authorization", "Bearer $t").delete().build())
            .execute().close()
    }
}
