package com.abd.musehub

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.app.Activity
import android.view.WindowManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun parseColor(hex: String): Color = try {
    Color(AndroidColor.parseColor(hex))
} catch (e: Exception) {
    Color(0xFF0E7C66)
}

internal fun copyText(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(ctx, "نُسخ إلى الحافظة", Toast.LENGTH_SHORT).show()
}

internal fun shareText(ctx: Context, title: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    ctx.startActivity(Intent.createChooser(intent, title))
}

internal fun fmtDate(ts: Long): String =
    if (ts <= 0L) "لم يُفتح بعد" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ts))

internal fun todayStr(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

@Composable
internal fun SectionTitle(text: String) {
    Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
internal fun EmptyHint(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Text(text, modifier = Modifier.padding(16.dp), fontSize = 15.sp)
    }
}

@Composable
internal fun ChipRow(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { opt ->
            val isSel = opt == selected
            Box(
                modifier = Modifier
                    .heightIn(min = if (AccessibilityPrefs.largeTouchTargets) 48.dp else 36.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                    .semantics { contentDescription = opt }
                    .clickable { onSelect(opt) }
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    opt,
                    color = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp
                )
            }
        }
    }
}

@Composable
internal fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    singleLine: Boolean = true,
    minLines: Int = 1
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        minLines = minLines,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    )
}

@Composable
internal fun ColorDot(hex: String, sizeDp: Int = 18) {
    Box(
        modifier = Modifier.size(sizeDp.dp).clip(CircleShape).background(parseColor(hex))
    )
}

@Composable
internal fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String = "تأكيد",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { Button(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

/** شارة «⏸️ موقوف مؤقتاً» الموحدة (v3.34) — مميزة عن المعطّل/المحذوف. */
@Composable
internal fun BotPausedBadge(pausedAtText: String = "") {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .semantics { contentDescription = "موقوف مؤقتاً" }
    ) {
        Text(
            "⏸️ موقوف مؤقتاً" +
                if (pausedAtText.isNotBlank()) " — منذ $pausedAtText" else "",
            fontSize = 13.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}

@Composable
internal fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier.padding(4.dp)) {
        Column(
            modifier = Modifier.padding(12.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(label, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun SmallButtons(vararg buttons: Pair<String, () -> Unit>) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        buttons.forEach { (label, action) ->
            OutlinedButton(
                onClick = action,
                modifier = Modifier.heightIn(min = if (AccessibilityPrefs.largeTouchTargets) 48.dp else 40.dp)
                    .semantics { contentDescription = label }
            ) { Text(label, fontSize = 13.sp) }
        }
    }
}

@Composable
internal fun Gap(h: Int = 10) {
    Spacer(Modifier.height(h.dp))
}

@Composable
internal fun HGap(w: Int = 8) {
    Spacer(Modifier.width(w.dp))
}

/** مربع كتابة واسع (v3.20): بعرض الشاشة تقريبًا، ينمو حتى 5 أسطر ثم يمرر داخليًا،
 *  حتى لا يلتف النص الطويل أسطرًا كثيرة في مربع ضيق يغطي المحادثة. */
@Composable
internal fun ComposerField(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    placeholder: String = "رسالة… اذكر @username"
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(placeholder) },
        singleLine = false,
        minLines = 1,
        maxLines = 5,
        modifier = modifier.heightIn(min = 52.dp, max = 140.dp)
    )
}

/** زر أيقونة دائري مدمج لشريط الغرفة والكتابة (v3.13) — هدف لمس 44dp. */
@Composable
internal fun IconActionButton(
    icon: String,
    onClick: () -> Unit,
    danger: Boolean = false,
    sizeDp: Int = 44
) {
    val effectiveSize = if (AccessibilityPrefs.largeTouchTargets) maxOf(sizeDp, 48) else sizeDp
    val label = when (icon) {
        "☰" -> "القائمة الجانبية"; "⋮" -> "قائمة الغرفة"; "→" -> "رجوع"
        "✖" -> "إغلاق"; "⬇" -> "النزول لآخر رسالة"; "🧰" -> "أدوات الغرفة"
        "📎" -> "إرفاق ملف"; "🎙" -> "تسجيل صوتي"; "⏹" -> "إيقاف التسجيل"
        else -> icon
    }
    Box(
        modifier = Modifier.size(effectiveSize.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = label }
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            icon, fontSize = 19.sp,
            color = if (danger) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** ورقة أفعال الغرفة (v3.13): كل الأفعال الثانوية هنا بدل أزرار تغطي الرسائل. */
@Composable
internal fun ActionsSheetDialog(
    title: String,
    actions: List<Triple<String, String, () -> Unit>>,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            // v3.29: القائمة قابلة للتمرير — قبلها كانت الأفعال الأخيرة
            // (تعديل/حذف/مشاركة) تقع أسفل الشاشة فلا يراها عبد أصلًا.
            Column(
                modifier = Modifier.heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                actions.forEach { (icon, label, action) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .heightIn(min = if (AccessibilityPrefs.largeTouchTargets) 52.dp else 44.dp)
                            .semantics { contentDescription = label }
                            .clickable { onDismiss(); action() }
                            .padding(horizontal = 10.dp, vertical = 13.dp)
                    ) {
                        Text(icon, fontSize = 20.sp)
                        HGap(12)
                        Text(label, fontSize = 15.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

// v3.15: عرض سر مقنّعًا افتراضيًا — لا يظهر في لقطات الشاشة إلا بضغطة إظهار صريحة
@Composable
internal fun MaskedSecretText(secret: String) {
    var shown by remember(secret) { mutableStateOf(false) }
    SecureWindowWhileShown()
    Column {
        Text(
            "⚠️ سر: لا تصوّر الشاشة وهو ظاهر ولا تشاركه مع أحد.",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.error
        )
        Gap(6)
        Text(
            if (shown) secret else "•".repeat(24),
            fontSize = 13.sp, fontWeight = FontWeight.Bold
        )
        TextButton(onClick = { shown = !shown }) {
            Text(if (shown) "🙈 إخفاء" else "👁 إظهار مؤقتًا")
        }
    }
}

// v3.15: منع لقطة الشاشة أثناء عرض حوار سر، ويُرفع عند إغلاقه
@Composable
internal fun SecureWindowWhileShown() {
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        val window = (ctx as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
