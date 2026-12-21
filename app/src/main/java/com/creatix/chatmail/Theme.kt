package com.creatix.chatmail

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** أخضر رَسْل الافتراضي (#1FA463). اللون الفعلي بيجي من AccentPrefs. */
val RaslGreen = Color(0xFF1FA463)

/** الثيم بلون الأكسنت المختار: نفس خمس ألوان تطبيق الشات */
@Composable
private fun darkColors(): androidx.compose.material3.ColorScheme {
    val accent = AccentPrefs.color
    return darkColorScheme(
    primary = accent,
    onPrimary = Color.White,
    primaryContainer = AccentPrefs.dark,
    onPrimaryContainer = AccentPrefs.soft,
    background = Color(0xFF0F0F17),
    onBackground = Color(0xFFF2F2F7),
    surface = Color(0xFF0F0F17),
    onSurface = Color(0xFFF2F2F7),
    surfaceVariant = Color(0xFF1B1B26),
    onSurfaceVariant = Color(0xFF9A9AA8),
    outline = Color(0xFF3A3A48),
    outlineVariant = Color(0xFF232330),
    error = Color(0xFFFF7A7A),
    )
}

@Composable
private fun lightColors(): androidx.compose.material3.ColorScheme {
    val accent = AccentPrefs.color
    return lightColorScheme(
    primary = accent,
    onPrimary = Color.White,
    primaryContainer = AccentPrefs.soft,
    onPrimaryContainer = AccentPrefs.dark,
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF12121A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF12121A),
    surfaceVariant = Color(0xFFF2F3F6),
    onSurfaceVariant = Color(0xFF6B6B78),
    outline = Color(0xFFDDDFE4),
    outlineVariant = Color(0xFFE8EAEE),
    error = Color(0xFFB3261E),
    )
}

/** نفس الشكل في الوضعين، بس الألوان بتتبع ثيم الجهاز (فاتح/غامق). */
@Composable
fun RaslMailTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    // شبكة أمان لو الثيم اشتغل قبل Application (اختبارات الصور)
    com.creatix.chatmail.i18n.I18n.init(androidx.compose.ui.platform.LocalContext.current)
    // اتجاه الشاشة بيتبع لغة التطبيق: عربي من اليمين، إنجليزي من الشمال
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalLayoutDirection provides com.creatix.chatmail.i18n.appLayoutDirection()
    ) {
        MaterialTheme(colorScheme = if (dark) darkColors() else lightColors(), content = content)
    }
}
