package com.creatix.chatmail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.toArgb

/**
 * لون التطبيق الأساسي (الأكسنت) في بريد رَسْل: نفس الخمس ألوان ونفس الأسماء اللي في تطبيق الشات،
 * عشان التطبيقين يبانوا عيلة واحدة. الاختيار بيتحفظ على الجهاز وبيتطبق على طول،
 * وأيقونة التطبيق بتاخد نفس اللون.
 */
object AccentPrefs {
    data class Choice(val id: Int, val nameRes: Int, val color: androidx.compose.ui.graphics.Color)

    // نفس قيم تطبيق الشات بالظبط
    val choices = listOf(
        Choice(0, R.string.accent_emerald, androidx.compose.ui.graphics.Color(0xFF1FA463)),
        Choice(1, R.string.accent_royal_blue, androidx.compose.ui.graphics.Color(0xFF2F6FD0)),
        Choice(2, R.string.accent_violet, androidx.compose.ui.graphics.Color(0xFF7A4FD0)),
        Choice(3, R.string.accent_burnt_orange, androidx.compose.ui.graphics.Color(0xFFC8621F)),
        Choice(4, R.string.accent_rose, androidx.compose.ui.graphics.Color(0xFFC2407F))
    )

    private var loaded = false
    var index by androidx.compose.runtime.mutableIntStateOf(0); private set

    val color: androidx.compose.ui.graphics.Color get() = choices.getOrElse(index) { choices[0] }.color

    /** درجة أغمق — للضغط والتدرجات */
    val dark: androidx.compose.ui.graphics.Color get() = mix(color, androidx.compose.ui.graphics.Color.Black, 0.28f)
    /** نفس اللون لبرامج أندرويد القديمة (إشعارات) */
    val argb: Int get() = color.toArgb()

    /** درجة أفتح — للخلفيات الهادية */
    val soft: androidx.compose.ui.graphics.Color get() = mix(color, androidx.compose.ui.graphics.Color.White, 0.72f)

    private fun mix(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color, t: Float) =
        androidx.compose.ui.graphics.Color(
            red = a.red * (1 - t) + b.red * t,
            green = a.green * (1 - t) + b.green * t,
            blue = a.blue * (1 - t) + b.blue * t,
            alpha = 1f
        )

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    fun load(context: Context) {
        if (loaded) return
        index = prefs(context).getInt("accent", 0).coerceIn(0, choices.size - 1)
        loaded = true
        runCatching { applyLauncherIcon(context, index) }
    }

    fun set(context: Context, value: Int) {
        index = value.coerceIn(0, choices.size - 1)
        prefs(context).edit().putInt("accent", index).putInt(KEY_PENDING, index).apply()
        applyLauncherIcon(context, index)
        pushRemote(context, index)
    }

    // ===== اللون مشترك بين البريد والشات =====
    // الاختيار في users/{uid}.accent في نفس مشروع فايربيز، والتطبيقين بيسمعوا عليه،
    // فالتغيير في واحد بيظهر في التاني. كاش محلي عشان يفتح صح من غير نت،
    // والكتابة اللي فشلت بتتحفظ في طابور وبتتكرر أول ما النت يرجع.

    private const val KEY_PENDING = "accent_pending"
    private var syncing = false

    fun startSync(context: Context) {
        if (syncing) return
        val app = context.applicationContext
        if (MailApi.activeUid(app).isBlank()) return
        syncing = true
        // Firestore REST ملهاش مستمعين، فبنقرا القيمة المشتركة كل ٢٠ ثانية طول ما التطبيق شغال
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            while (true) {
                runCatching {
                    val remote = MailApi.accentOf(app)
                    if (remote != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        applyRemote(app, remote)
                    }
                }
                kotlinx.coroutines.delay(20_000)
            }
        }
    }

    fun applyRemote(context: Context, remote: Int) {
        val pending = prefs(context).getInt(KEY_PENDING, -1)
        if (pending >= 0) {
            if (pending != remote) pushRemote(context, pending) else prefs(context).edit().remove(KEY_PENDING).apply()
            return
        }
        val v = remote.coerceIn(0, choices.size - 1)
        if (v == index) return
        index = v
        prefs(context).edit().putInt("accent", v).apply()
        applyLauncherIcon(context, v)
    }

    private fun pushRemote(context: Context, value: Int) {
        val app = context.applicationContext
        if (MailApi.activeUid(app).isBlank()) return
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val ok = runCatching { MailApi.setAccent(app, value) }.getOrDefault(false)
            if (ok) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                prefs(app).edit().remove(KEY_PENDING).apply()
            }
        }
    }

    // ===== أيقونة التطبيق بلون الأكسنت =====
    // ٥ مداخل (activity-alias) في المانيفست، كل واحد بأيقونة شعارها بلون، والخلفية سودا في كلهم.
    // التغيير بياخد لحظة لحد ما اللانشر يحدّث الأيقونة، وممكن يحتاج يقفل الشاشة ويفتحها.
    private val ALIASES = arrayOf(
        "com.creatix.chatmail.AccentEmerald",
        "com.creatix.chatmail.AccentRoyalBlue",
        "com.creatix.chatmail.AccentViolet",
        "com.creatix.chatmail.AccentBurntOrange",
        "com.creatix.chatmail.AccentRose"
    )

    fun applyLauncherIcon(context: Context, value: Int) {
        val pm = context.applicationContext.packageManager
        val wanted = ALIASES.getOrElse(value.coerceIn(0, ALIASES.size - 1)) { ALIASES[0] }
        ALIASES.forEach { name ->
            val state = if (name == wanted)
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            runCatching {
                pm.setComponentEnabledSetting(
                    ComponentName(context.applicationContext.packageName, name),
                    state,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }
}
