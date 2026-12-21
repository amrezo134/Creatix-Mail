package com.creatix.chatmail.i18n

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import com.creatix.chatmail.R

/**
 * لغة التطبيق: يتبع لغة الجهاز (الافتراضي)، أو عربي، أو إنجليزي —
 * والمستخدم بيختارها من الإعدادات.
 *
 * كل نص في التطبيق بيتقرا من هنا:
 *     Text(I18n.s(R.string.app_language))
 *     Text(I18n.s(R.string.language_note))
 *
 * s() بتشتغل في أي مكان (كومبوزابل، لامبدا، سيرفس، ريبو) لأنها بتاخد النص من
 * context فيه لغة التطبيق، مش من composition. وبرضو هي بتقرا state جوه نفسها،
 * فأي كومبوزابل بيقرا نص بيتسجل عليها وبيتعاد رسمه لوحده أول ما اللغة تتغير —
 * من غير ما نقفل الشاشة ونفتحها تاني.
 *
 * النص العربي هو الافتراضي في res/values، والإنجليزي في res/values-en.
 */
object I18n {

    /** يتبع لغة الجهاز: عربي → عربي، أي لغة تانية → إنجليزي */
    const val SYSTEM = "system"
    const val AR = "ar"
    const val EN = "en"

    private const val PREFS = "lang_prefs"
    private const val KEY = "app_lang"

    @Volatile private var base: Context? = null
    /** الاختيار المحفوظ: SYSTEM أو AR أو EN */
    @Volatile private var mode: String = SYSTEM
    /** اللغة الفعلية اللي بنرسم بيها: AR أو EN (لو الاختيار SYSTEM بتتحل من لغة الجهاز) */
    @Volatile private var lang: String = AR
    @Volatile private var loaded = false

    @Volatile private var cachedLang: String? = null
    @Volatile private var cachedContext: Context? = null

    /** بيتقرا في s() عشان الكومبوزابل يتسجل على تغيير اللغة ويعيد رسم نفسه */
    private var revision by mutableIntStateOf(0)

    /** لازم تتنفذ مرة واحدة في Application.onCreate (وبعدها آمنة لو اتنادت تاني) */
    fun init(context: Context) {
        // في اختبارات الصور (LayoutLib) مفيش applicationContext — بنستخدم الـ context نفسه
        val app = context.applicationContext ?: context
        // آمنة لو اتنادت كتير: أول مرة بتحمّل اللغة المحفوظة وبعد كده بترجع على طول
        if (loaded) return
        base = app
        // أول تشغيل: مفيش اختيار محفوظ، فبنمشي ورا لغة الجهاز
        mode = try {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, SYSTEM)
                ?.let { if (it == EN || it == AR || it == SYSTEM) it else SYSTEM }
                ?: SYSTEM
        } catch (_: Throwable) { SYSTEM }
        lang = resolve(app, mode)
        loaded = true
        // اختبارات الصور (Paparazzi) بتحدد اللغة من برة عشان نرسم الشاشات في الاتجاهين
        val forced = System.getenv("RASL_SHOT_LANG") ?: System.getProperty("rasl.lang")
        if (!forced.isNullOrBlank()) lang = if (forced == EN) EN else AR
        cachedContext = null
        cachedLang = null
    }

    /** اللغة الحالية اللي بنرسم بيها: AR أو EN */
    fun current(): String {
        if (!loaded) base?.let { init(it) }
        return lang
    }

    /** الاختيار المحفوظ: SYSTEM أو AR أو EN */
    fun mode(): String {
        if (!loaded) base?.let { init(it) }
        return mode
    }

    /** اسم الاختيار الحالي زي ما بيتعرض في الإعدادات */
    @StringRes
    fun modeLabelRes(): Int = when (mode()) {
        EN -> R.string.language_english
        AR -> R.string.language_arabic
        else -> R.string.language_system
    }

    /**
     * الاختيار SYSTEM معناه نمشي ورا لغة الجهاز: عربي → عربي، وأي لغة تانية → إنجليزي.
     * بيتنادى في init، وكل مرة الشاشة تتعاد بعد تغيير لغة الجهاز.
     */
    fun syncWithDevice() {
        if (!loaded) return
        if (mode != SYSTEM) return
        val b = base ?: return
        val target = resolve(b, mode)
        if (target == lang) return
        lang = target
        cachedContext = null
        cachedLang = null
        revision++
    }

    fun isArabic(): Boolean {
        revision
        return current() == AR
    }

    /** هل الاتجاه من اليمين للشمال؟ */
    fun isRtl(): Boolean = isArabic()

    /** تغيير اللغة: بتتحفظ على الجهاز، وكل الشاشات بتعيد رسم نفسها */
    fun set(context: Context, code: String) {
        val target = when (code) {
            SYSTEM -> SYSTEM
            EN -> EN
            else -> AR
        }
        val app = context.applicationContext
        base = app
        loaded = true
        val effective = resolve(app, target)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, target).apply()
        mode = target
        lang = effective
        cachedContext = null
        cachedLang = null
        revision++
    }

    /** نص باللغة الحالية. args بتتحط مكان %1$s و%2$s... بالترتيب */
    fun s(@StringRes id: Int, vararg args: Any): String = str(current(), id, *args)

    /**
     * نص بلغة معيّنة مهما كانت لغة الجهاز.
     * بنستخدمها للرسايل اللي بتتحفظ في الشات (لغة اللي كتبها) وللإشعارات اللي
     * بتتبعت لجهاز معيّن.
     */
    fun str(code: String, @StringRes id: Int, vararg args: Any): String {
        revision
        val c = contextFor(if (code == EN) EN else AR)
        return if (args.isEmpty()) c.getString(id) else c.getString(id, *args)
    }

    /** context بلغة التطبيق — للحاجات اللي محتاجة Resources مباشرة */
    fun context(): Context = contextFor(current())

    /** لغة الجهاز: ar → عربي، أي حاجة تانية → إنجليزي */
    private fun resolve(context: Context, mode: String): String {
        if (mode == AR || mode == EN) return mode
        val device = try {
            val locales = context.resources.configuration.locales
            if (locales.size() > 0) locales.get(0).language else Locale.getDefault().language
        } catch (_: Throwable) {
            try { Locale.getDefault().language } catch (_: Throwable) { "" }
        }
        return if (device.equals("ar", ignoreCase = true)) AR else EN
    }

    private fun contextFor(code: String): Context {
        val b = base ?: throw IllegalStateException("I18n.init must run first")
        val cached = cachedContext
        if (cached != null && cachedLang == code) return cached
        // في اختبارات الصور (LayoutLib) مفيش Resources حقيقية — بنرجع للـ context نفسه
        val c = try {
            val cfg = Configuration(b.resources.configuration)
            val locale = if (code == EN) Locale.ENGLISH else Locale("ar", "EG")
            cfg.setLocale(locale)
            cfg.setLayoutDirection(locale)
            b.createConfigurationContext(cfg)
        } catch (_: Throwable) { b }
        cachedContext = c
        cachedLang = code
        return c
    }
}
