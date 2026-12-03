package com.creatix.chatmail

/** رسالة خطأ ودودة بالعربي: مفيش نصوص تقنية ولا أسماء سيرفرات بتظهر للمستخدم. */
fun friendlyError(e: Throwable?, fallback: String = "حصل خطأ، حاول تاني"): String {
    var t: Throwable? = e
    while (t != null) {
        val m = (t.message ?: "").lowercase()
        if (t is java.net.UnknownHostException || t is java.net.SocketTimeoutException || t is java.net.ConnectException ||
            t is javax.net.ssl.SSLException || t.javaClass.simpleName.contains("FirebaseNetwork") ||
            m.contains("unable to resolve host") || m.contains("network") || m.contains("timeout") || m.contains("unavailable") || m.contains("failed to connect"))
            return "مفيش اتصال بالإنترنت، اتأكد من النت وحاول تاني"
        t = t.cause
    }
    val msg = e?.message.orEmpty()
    // رسائلنا إحنا بالعربي بنسيبها، أي نص إنجليزي تقني بنبدله بالرسالة العامة
    return if (msg.any { it in '\u0600'..'\u06FF' } && msg.length < 160) msg else fallback
}
