package com.creatix.chatmail.i18n

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.LayoutDirection

/**
 * اتجاه الشاشة حسب لغة التطبيق: عربي = من اليمين للشمال، إنجليزي = من الشمال لليمين.
 * بيتحط مرة واحدة على أعلى الشاشة في MainActivity، وكل Row/Column/Icon جواه
 * بيقلب اتجاهه لوحده (start/end) — مش محتاجين نقلب كل شاشة بإيدينا.
 */
@Composable
fun appLayoutDirection(): LayoutDirection =
    if (I18n.isRtl()) LayoutDirection.Rtl else LayoutDirection.Ltr
