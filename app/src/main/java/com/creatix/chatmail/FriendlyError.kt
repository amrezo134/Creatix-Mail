package com.creatix.chatmail
import com.creatix.chatmail.i18n.I18n
import com.creatix.chatmail.R

/** رسالة خطأ ودودة بالعربي: مفيش نصوص تقنية ولا أسماء سيرفرات بتظهر للمستخدم. */
fun friendlyError(e: Throwable?, fallback: String = I18n.s(R.string.something_went_wrong_try_again)): String {
    var t: Throwable? = e
    while (t != null) {
        val m = (t.message ?: "").lowercase()
        if (t is java.net.UnknownHostException || t is java.net.SocketTimeoutException || t is java.net.ConnectException ||
            t is javax.net.ssl.SSLException || t.javaClass.simpleName.contains("FirebaseNetwork") ||
            m.contains("unable to resolve host") || m.contains("network") || m.contains("timeout") || m.contains("unavailable") || m.contains("failed to connect"))
            return I18n.s(R.string.no_internet_check_connection_try_again)
        t = t.cause
    }
    val msg = e?.message.orEmpty()
    val hasArabic = msg.any { it in '\u0600'..'\u06FF' }
    if (!hasArabic || msg.length >= 160) return fallback
    if (I18n.current() == I18n.AR) return msg
    return arabicServerMessage(msg) ?: fallback
}

/** رسايل السيرفر بتيجي عربي؛ في الإنجليزي بنترجم المعروف منها ونرجّع العام لأي نص تاني. */
private fun arabicServerMessage(msg: String): String? = when {
    msg.contains("حجم الملف") || msg.contains("كبير") -> I18n.s(R.string.file_too_big)
    msg.contains("الحد") || msg.contains("كتير") || msg.contains("استنى") || msg.contains("شوية") ->
        I18n.s(R.string.too_many_tries_try_again_in_bit)
    msg.contains("مش جاهزة") || msg.contains("الخدمة") -> I18n.s(R.string.unexpected_reply_server)
    msg.contains("متاخد") || msg.contains("محجوز") -> I18n.s(R.string.name_taken_pick_another)
    msg.contains("الباسورد") || msg.contains("كلمة المرور") -> I18n.s(R.string.wrong_email_password)
    msg.contains("الكلمات") -> I18n.s(R.string.wrong_words)
    else -> null
}
