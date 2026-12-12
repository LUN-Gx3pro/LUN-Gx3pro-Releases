package app.x3pro.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties

/**
 * Mandatory first-launch legal & safety disclaimer (blocking until accepted).
 */
@Composable
fun LegalDisclaimerDialog(onAccept: () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = {
                Text(
                    "إقرار قانوني وإخلاء مسؤولية — LUN-Gx3pro",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                )
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "• مشروع مستقل ومجاني: هذا التطبيق من تطوير طرف ثالث انطلاقاً من المشروع مفتوح المصدر X3Pro (GPL-3.0)، وليس تطبيقاً رسمياً لشركات Geely أو Livan أو Google.",
                        fontSize = 13.5.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "• السلامة المرورية: أنت مسؤول بالكامل عن الالتزام بقوانين المرور وعدم الانشغال بالشاشة أثناء القيادة.",
                        fontSize = 13.5.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "• العمل المحلي و OBD-II الآمن: يعمل التطبيق محلياً دون جمع بيانات شخصية أو إعلانات، وفحص OBD-II مخصّص للقراءة فقط (Read-Only) دون تعديل برمجة كمبيوتر السيارة.",
                        fontSize = 13.5.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "• المصدر الرسمي الوحيد: https://github.com/LUN-Gx3pro/LUN-Gx3pro-Releases — ونُخلي مسؤوليتنا عن أي نسخ معدّلة تُحمّل من خارج هذا المصدر.",
                        fontSize = 13.5.sp,
                    )
                }
            },
            confirmButton = {
                Button(onClick = onAccept) {
                    Text("أوافق وأتابع", fontWeight = FontWeight.Bold)
                }
            },
        )
    }
}
