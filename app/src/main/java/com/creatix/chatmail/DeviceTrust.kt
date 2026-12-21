package com.creatix.chatmail

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec
import com.creatix.chatmail.i18n.I18n
import com.creatix.chatmail.R

/**
 * الأجهزة الموثوقة: كل جهاز له مفتاح خاص جوه Android Keystore (مش بيخرج منه). مفتاح الميل الخاص محفوظ على الجهاز مغلّف بيه،
 * فالتطبيق بيفتح من غير PIN. جهاز جديد بيبعت طلب (mailReq) والجهاز الموثوق بيقبل فيعيد تغليف مفتاح الميل للمفتاح العام للجهاز الجديد (mailGrant).
 * كلمات الاسترجاع (12 كلمة) بتغلّف نفس المفتاح في mailPrivEnc وتفتح من غير جهاز موثوق.
 * كل ده على مستند المستخدم (القواعد الحالية كفاية). اللي بيتخزن هناك مشفر أو مفاتيح عامة بس.
 */
object DeviceTrust {
    private const val ALIAS = "maildev"
    data class Dev(val id: String, val pub: String, val name: String, val at: Long)
    data class Doc(val mailPub: String, val devs: List<Dev>, val reqs: List<Dev>, val grants: Map<String, String>, val hasRecovery: Boolean)

    private val oaep = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
    private fun ks() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun devId(c: Context): String {
        val p = MailApi.prefs(c)
        p.getString("devid", null)?.let { return it }
        val b = ByteArray(6).also { SecureRandom().nextBytes(it) }
        val id = "d" + b.joinToString("") { "%02x".format(it) }
        p.edit().putString("devid", id).apply()
        return id
    }
    fun deviceName() = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    /** المفتاح العام للجهاز (بيتعمل أول مرة). */
    fun ensureKey(c: Context): String {
        val k = ks()
        if (!k.containsAlias(ALIAS)) {
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            kpg.initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP).build())
            kpg.generateKeyPair()
        }
        return MailApi.b64e(k.getCertificate(ALIAS).publicKey.encoded)
    }

    /** رقم تأكيد من 4 أرقام بيظهر على الجهازين عشان تتأكد إن الطلب بتاعك. */
    fun checkCode(pubB64: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest(MailApi.b64d(pubB64))
        val n = ((h[0].toInt() and 0x7f) shl 24) or ((h[1].toInt() and 0xff) shl 16) or ((h[2].toInt() and 0xff) shl 8) or (h[3].toInt() and 0xff)
        return "%04d".format(n % 10000)
    }

    fun wrapFor(pubB64: String, data: ByteArray): String {
        val aes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val g = Cipher.getInstance("AES/GCM/NoPadding")
        g.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, iv))
        val body = g.doFinal(data)
        val pub = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(MailApi.b64d(pubB64)))
        val r = Cipher.getInstance("RSA/ECB/OAEPPadding")
        r.init(Cipher.ENCRYPT_MODE, pub, oaep)
        val w = r.doFinal(aes)
        return MailApi.b64e(byteArrayOf(w.size.toByte(), (w.size shr 8).toByte()) + w + iv + body)
    }

    private fun unwrapLocal(wrap: String): ByteArray {
        val raw = MailApi.b64d(wrap)
        val n = (raw[0].toInt() and 0xFF) or ((raw[1].toInt() and 0xFF) shl 8)
        val priv = ks().getKey(ALIAS, null) as java.security.PrivateKey
        val r = Cipher.getInstance("RSA/ECB/OAEPPadding")
        r.init(Cipher.DECRYPT_MODE, priv, oaep)
        val aes = r.doFinal(raw.copyOfRange(2, 2 + n))
        val g = Cipher.getInstance("AES/GCM/NoPadding")
        g.init(Cipher.DECRYPT_MODE, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, raw.copyOfRange(2 + n, 2 + n + 12)))
        return g.doFinal(raw.copyOfRange(2 + n + 12, raw.size))
    }

    /** يفتح مفتاح الميل من النسخة المحلية المغلّفة بمفتاح الجهاز. */
    fun loadLocal(c: Context, uid: String): Boolean {
        if (MailApi.isUnlocked(uid)) return true
        val w = MailApi.prefs(c).getString("wrap_$uid", "").orEmpty()
        if (w.isBlank()) return false
        return try { MailApi.unlockWithKey(uid, unwrapLocal(w)) } catch (_: Exception) { false }
    }

    // ---------- Firestore (REST على مستند المستخدم) ----------
    private fun sv(v: String) = JSONObject().put("stringValue", v)
    private fun devValue(d: Dev) = JSONObject().put("mapValue", JSONObject().put("fields", JSONObject()
        .put("pub", sv(d.pub)).put("name", sv(d.name)).put("at", JSONObject().put("integerValue", d.at.toString()))))
    private fun mapOf1(id: String, v: JSONObject) = JSONObject().put("mapValue", JSONObject().put("fields", JSONObject().put(id, v)))

    private suspend fun patch(c: Context, uid: String, paths: List<String>, fields: JSONObject) = withContext(Dispatchers.IO) {
        val t = MailApi.token(c, uid)
        val q = paths.joinToString("&") { "updateMask.fieldPaths=" + java.net.URLEncoder.encode(it, "UTF-8") }
        val req = Request.Builder().url("${MailApi.base(c)}/users/$uid?$q").header("Authorization", "Bearer $t")
            .patch(JSONObject().put("fields", fields).toString().toRequestBody("application/json".toMediaType())).build()
        MailApi.http.newCall(req).execute().use { r -> if (!r.isSuccessful) throw Exception(I18n.s(R.string.couldnt_save, r.code)) }
    }

    private fun devs(f: JSONObject, name: String): List<Dev> {
        val m = f.optJSONObject(name)?.optJSONObject("mapValue")?.optJSONObject("fields") ?: return emptyList()
        return m.keys().asSequence().mapNotNull { id ->
            val x = m.optJSONObject(id)?.optJSONObject("mapValue")?.optJSONObject("fields") ?: return@mapNotNull null
            Dev(id, x.optJSONObject("pub")?.optString("stringValue").orEmpty(), x.optJSONObject("name")?.optString("stringValue").orEmpty(),
                x.optJSONObject("at")?.optString("integerValue")?.toLongOrNull() ?: 0L)
        }.toList()
    }

    suspend fun readDoc(c: Context, uid: String): Doc = withContext(Dispatchers.IO) {
        val t = MailApi.token(c, uid)
        val req = Request.Builder().url("${MailApi.base(c)}/users/$uid").header("Authorization", "Bearer $t").get().build()
        MailApi.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw Exception(I18n.s(R.string.couldnt_read_account, r.code))
            val f = JSONObject(r.body?.string().orEmpty()).optJSONObject("fields") ?: JSONObject()
            val g = f.optJSONObject("mailGrant")?.optJSONObject("mapValue")?.optJSONObject("fields")
            val grants = HashMap<String, String>()
            if (g != null) for (k in g.keys()) grants[k] = g.optJSONObject(k)?.optString("stringValue").orEmpty()
            Doc(f.optJSONObject("mailPub")?.optString("stringValue").orEmpty(), devs(f, "mailDevs"), devs(f, "mailReq"), grants,
                f.optJSONObject("mailPrivEnc")?.optString("stringValue").orEmpty().isNotBlank())
        }
    }

    suspend fun registerSelf(c: Context, uid: String, pkcs8: ByteArray) {
        val pub = ensureKey(c); val id = devId(c)
        MailApi.prefs(c).edit().putString("wrap_$uid", wrapFor(pub, pkcs8)).apply()
        patch(c, uid, listOf("mailDevs.$id", "mailReq.$id"), JSONObject().put("mailDevs", mapOf1(id, devValue(Dev(id, pub, deviceName(), System.currentTimeMillis())))))
    }

    suspend fun postRequest(c: Context, uid: String): String {
        val pub = ensureKey(c); val id = devId(c)
        patch(c, uid, listOf("mailReq.$id"), JSONObject().put("mailReq", mapOf1(id, devValue(Dev(id, pub, deviceName(), System.currentTimeMillis())))))
        return checkCode(pub)
    }

    /** الجهاز الجديد بيسأل: هل الطلب اتقبل؟ */
    suspend fun pollGrant(c: Context, uid: String): Boolean {
        val id = devId(c)
        val g = readDoc(c, uid).grants[id] ?: return false
        if (g.isBlank()) return false
        return try {
            val pk = unwrapLocal(g)
            if (!MailApi.unlockWithKey(uid, pk)) return false
            MailApi.prefs(c).edit().putString("wrap_$uid", g).apply()
            try { patch(c, uid, listOf("mailGrant.$id"), JSONObject()) } catch (_: Exception) { }
            true
        } catch (_: Exception) { false }
    }

    suspend fun approve(c: Context, uid: String, req: Dev) {
        val pk = MailApi.privateKeyBytes(uid) ?: throw Exception(I18n.s(R.string.open_app_first))
        val grant = wrapFor(req.pub, pk)
        patch(c, uid, listOf("mailDevs.${req.id}", "mailGrant.${req.id}", "mailReq.${req.id}"),
            JSONObject().put("mailDevs", mapOf1(req.id, devValue(req))).put("mailGrant", mapOf1(req.id, sv(grant))))
    }
    suspend fun reject(c: Context, uid: String, id: String) = patch(c, uid, listOf("mailReq.$id"), JSONObject())
    suspend fun removeDevice(c: Context, uid: String, id: String) = patch(c, uid, listOf("mailDevs.$id", "mailGrant.$id"), JSONObject())

    // ---------- كلمات الاسترجاع ----------
    fun newPhrase(c: Context): String {
        val words = c.assets.open("wordlist.txt").bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() }
        val r = SecureRandom()
        return (1..12).joinToString(" ") { words[r.nextInt(words.size)] }
    }
    fun normalize(s: String) = s.trim().lowercase().split(Regex("\\s+")).joinToString(" ")

    /** يغلّف مفتاح الميل (المفتوح) بالكلمات ويحفظه في mailPrivEnc (بيستبدل أي PIN قديم). */
    suspend fun setRecovery(c: Context, uid: String, phrase: String) {
        val pkcs8 = MailApi.privateKeyBytes(uid) ?: throw Exception(I18n.s(R.string.key_isnt_unlocked))
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val g = Cipher.getInstance("AES/GCM/NoPadding")
        g.init(Cipher.ENCRYPT_MODE, MailApi.pinKey(normalize(phrase), salt), GCMParameterSpec(128, iv))
        val blob = MailApi.b64e(salt + iv + g.doFinal(pkcs8))
        patch(c, uid, listOf("mailPrivEnc", "pinFails", "pinLockUntil"), JSONObject().put("mailPrivEnc", sv(blob))
            .put("pinFails", JSONObject().put("integerValue", "0")).put("pinLockUntil", JSONObject().put("integerValue", "0")))
        MailApi.prefs(c).edit().putString("privenc_$uid", blob).putInt("pinfails_$uid", 0).putLong("pinlock_$uid", 0).apply()
    }

    /** حساب جديد: مفتاح ميل جديد + الجهاز ده أول جهاز موثوق + كلمات استرجاع. بيرجع الكلمات. */
    suspend fun bootstrapNew(c: Context, uid: String): String = withContext(Dispatchers.IO) {
        val kpg = KeyPairGenerator.getInstance("RSA"); kpg.initialize(2048)
        val kp = kpg.generateKeyPair()
        patch(c, uid, listOf("mailPub"), JSONObject().put("mailPub", sv(MailApi.b64e(kp.public.encoded))))
        MailApi.setKeyPair(uid, kp)
        registerSelf(c, uid, kp.private.encoded)
        val phrase = newPhrase(c)
        setRecovery(c, uid, phrase)
        phrase
    }

    sealed class Gate {
        object Ready : Gate()
        data class NewPhrase(val phrase: String) : Gate()
        data class NeedSecret(val migration: Boolean) : Gate()
        data class Wait(val check: String) : Gate()
        data class Stuck(val msg: String) : Gate()
    }

    suspend fun gate(c: Context, uid: String): Gate {
        if (loadLocal(c, uid)) return Gate.Ready
        val d = readDoc(c, uid)
        if (d.mailPub.isBlank()) return Gate.NewPhrase(bootstrapNew(c, uid))
        if (d.devs.isEmpty()) return if (d.hasRecovery) Gate.NeedSecret(true)
            else Gate.Stuck(I18n.s(R.string.account_has_key_but_no_trusted_device_no))
        return Gate.Wait(postRequest(c, uid))
    }

    /** إدخال PIN قديم (ترحيل) أو كلمات الاسترجاع. null = اتفتح (وممكن يرجع كلمات جديدة في [newPhraseOut]). */
    suspend fun openWithSecret(c: Context, uid: String, secret: String, newPhraseOut: (String) -> Unit): String? {
        MailApi.ensurePinBlob(c, uid)
        val isPin = secret.trim().matches(Regex("^\\d{4,6}$"))
        val e = MailApi.unlock(c, uid, if (isPin) secret.trim() else normalize(secret))
        if (e != null) return e
        val pk = MailApi.privateKeyBytes(uid) ?: return I18n.s(R.string.couldnt_open)
        try { registerSelf(c, uid, pk) } catch (ex: Exception) { return friendlyError(ex, I18n.s(R.string.failed)) }
        if (isPin) { // ترحيل: الـ PIN القديم بيتستبدل بكلمات استرجاع
            val ph = newPhrase(c)
            try { setRecovery(c, uid, ph); newPhraseOut(ph) } catch (_: Exception) { }
        }
        return null
    }
}
