package com.creatix.chatmail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** علامة رَسْل لوحدها (بدون كلام)، من نفس مسارات الأيقونة. */
@Composable
fun RaslMark(size: Dp = 22.dp) {
    Image(
        painter = painterResource(R.drawable.ic_rasl_mark),
        contentDescription = null,
        modifier = Modifier.height(size).width(size * 1.133f)
    )
}

/** هيدر التطبيق: العلامة + الاسم اللي بتبع لغة الجهاز + سطر صغير تحته. */
@Composable
fun RaslHeader(subtitle: String? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RaslMark(24.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.app_name),
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1
            )
            if (!subtitle.isNullOrBlank()) Text(
                subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        trailing?.invoke()
    }
}

/** الشعار الكامل: العلامة + اسم التطبيق بلغة الجهاز + RASL MAIL تحته. */
@Composable
fun BrandLockup(onDarkTile: Boolean = true) {
    val name = stringResource(R.string.app_name)
    Column(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(if (onDarkTile) androidx.compose.ui.graphics.Color(0xFF0F0F17) else MaterialTheme.colorScheme.surfaceVariant)
            .padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        RaslMark(56.dp)
        Spacer(Modifier.height(14.dp))
        Text(name, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFFF2F2F7))
        if (name != "RASL MAIL") Text(
            "RASL MAIL",
            fontSize = 11.sp,
            letterSpacing = 4.sp,
            color = androidx.compose.ui.graphics.Color(0xFF9A9AA8),
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

/** صف وارد واحد: أفاتار محايد، الكود، والسطر اللي تحته. */
@Composable
fun MailRow(
    code: String,
    purpose: String,
    from: String,
    time: String,
    pinned: Boolean,
    onCopy: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Text(
                purpose.take(1).ifBlank { "#" },
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(code, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
            Text(
                purpose + (if (from.isNotBlank()) " · " + from else ""),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (time.isNotBlank()) Text(time, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (pinned) Box(Modifier.padding(end = 8.dp).size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        TextButton(onClick = onCopy) { Text("نسخ", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) }
        Box {
            TextButton(onClick = { menu = true }) {
                Text("⋯", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(if (pinned) "إلغاء التثبيت" else "تثبيت") }, onClick = { menu = false; onPin() })
                DropdownMenuItem(text = { Text("حذف") }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

/** شاشة البداية: الشعار، سطر التعريف، وزرارين في النص: إنشاء إيميل جديد، أو دخول لحساب موجود. */
@Composable
fun WelcomeContent(
    canGoBack: Boolean,
    accountCount: Int,
    maxAccounts: Int,
    onSignup: () -> Unit,
    onLogin: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        BrandLockup()
        Spacer(Modifier.height(24.dp))
        Text(
            "إيميل مجاني لحسابات Chatapp. هنا بتستلم أكواد التحقق.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onSignup, enabled = accountCount < maxAccounts, modifier = Modifier.fillMaxWidth()) {
            Text("إنشاء إيميل جديد", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onLogin,
            enabled = accountCount < maxAccounts,
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground)
        ) {
            Text("عندي إيميل، دخول", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
        if (accountCount >= maxAccounts) Text(
            "وصلت للحد الأقصى (" + maxAccounts + " إيميلات على الجهاز)",
            color = MaterialTheme.colorScheme.error
        )
        if (canGoBack) TextButton(onClick = onBack) { Text("رجوع للوارد") }
    }
}
