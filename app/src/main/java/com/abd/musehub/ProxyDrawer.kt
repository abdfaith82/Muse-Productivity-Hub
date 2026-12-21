package com.abd.musehub

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.net.URLDecoder
import java.util.concurrent.Executor

// ---------- بروكسي لكل حساب (v3.7) ----------
// حد صادق: ProxyController في androidx.webkit يضبط بروكسي WebView على مستوى
// التطبيق كله لا لكل بروفايل على حدة، لذا نطبّقه عند فتح الحساب ونزيله عند
// التبديل لحساب مباشر — حساب واحد حي في كل مرة، فلا تختلط الاتصالات.

internal data class ParsedProxy(
    val type: String = "http", // http / socks5
    val host: String,
    val port: Int,
    val user: String = "",
    val pass: String = ""
) {
    fun label(): String = "$type://$host:$port" + if (user.isNotBlank()) " ($user)" else ""
}

internal fun parseProxyLine(raw: String): ParsedProxy? {
    var line = raw.trim().trim(',', ';')
    if (line.isBlank() || line.startsWith("#") || line.startsWith("//")) return null
    var type = "http"
    val schemeIdx = line.indexOf("://")
    if (schemeIdx > 0) {
        val scheme = line.substring(0, schemeIdx).lowercase()
        type = when (scheme) {
            "http", "https" -> "http"
            "socks", "socks5", "socks5h" -> "socks5"
            else -> return null
        }
        line = line.substring(schemeIdx + 3)
    }
    line = line.substringBefore('/').trim()
    var user = ""
    var pass = ""
    if ('@' in line) {
        val creds = line.substringBeforeLast('@')
        line = line.substringAfterLast('@')
        user = decodePart(creds.substringBefore(':'))
        pass = decodePart(creds.substringAfter(':', ""))
    }
    val parts = line.split(':')
    val host: String
    val port: Int
    when {
        parts.size == 2 -> {
            host = parts[0].trim()
            port = parts[1].trim().toIntOrNull() ?: return null
        }
        parts.size == 4 && user.isBlank() -> {
            // host:port:user:pass
            host = parts[0].trim()
            port = parts[1].trim().toIntOrNull() ?: return null
            user = parts[2].trim()
            pass = parts[3].trim()
        }
        else -> return null
    }
    if (host.isBlank() || host.any { it.isWhitespace() } || port !in 1..65535) return null
    return ParsedProxy(type, host, port, user, pass)
}

private fun decodePart(s: String): String = try {
    URLDecoder.decode(s, "UTF-8")
} catch (e: Exception) {
    s
}

/** يحلّل نصًا كاملًا: سطر لكل بروكسي، وتُقبل الفواصل والمسافات أيضًا. */
internal fun parseProxies(text: String): Pair<List<ParsedProxy>, Int> {
    val tokens = text.split(Regex("[\\r\\n\\t,; ]+")).map { it.trim() }.filter { it.isNotBlank() }
    val ok = mutableListOf<ParsedProxy>()
    var bad = 0
    tokens.forEach { t ->
        val p = parseProxyLine(t)
        if (p == null) bad++ else ok += p
    }
    return ok to bad
}

internal fun proxyOverrideSupported(): Boolean = try {
    WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
} catch (e: Exception) {
    false
}

private val mainExecutor = Executor { r -> Handler(Looper.getMainLooper()).post(r) }

/**
 * يطبّق بروكسي الحساب (أو يزيل أي بروكسي إن كان مباشرًا) ثم ينادي onResult.
 * عند الفشل لا نفتح الحساب مباشرة بصمت — القرار لعبد من واجهة المتصفح.
 */
internal fun applyAccountProxy(account: Account, onResult: (Boolean, String) -> Unit) {
    if (!proxyOverrideSupported()) {
        if (account.proxyEnabled) {
            onResult(false, "جهازك أو إصدار Android System WebView لا يدعم ضبط بروكسي WebView (PROXY_OVERRIDE). حدّث WebView من متجر Play ثم أعد المحاولة.")
        } else {
            onResult(true, "")
        }
        return
    }
    try {
        val controller = ProxyController.getInstance()
        if (!account.proxyEnabled) {
            controller.clearProxyOverride(mainExecutor) { onResult(true, "") }
            return
        }
        val rule = "${account.proxyType}://${account.proxyHost}:${account.proxyPort}"
        val config = ProxyConfig.Builder()
            .addProxyRule(rule)
            .addDirect()
            .build()
        controller.setProxyOverride(config, mainExecutor) { onResult(true, "") }
    } catch (e: Exception) {
        onResult(false, "تعذر تطبيق البروكسي: ${e.message ?: "خطأ غير معروف"}")
    }
}

internal fun clearProxyOverrideQuietly() {
    try {
        if (proxyOverrideSupported()) {
            ProxyController.getInstance().clearProxyOverride(mainExecutor) {}
        }
    } catch (e: Exception) {
        // إزالة احترازية عند إغلاق الحساب؛ الحساب التالي يضبط اتصاله بنفسه
    }
}

internal fun accountProxyStatus(a: Account): String =
    if (a.proxyEnabled) "🌐 بروكسي ${a.proxyHost}:${a.proxyPort}" else "IP — اتصال مباشر"

// ---------- القائمة الجانبية ----------

@Composable
internal fun SideDrawerContent(
    data: AppData,
    current: Screen,
    activeSessions: Set<String>,
    browserAccountId: String?,
    onNavigate: (Screen) -> Unit,
    onOpenLocalRoom: (String) -> Unit = {},
    onOpenHostedRoom: (String) -> Unit = {},
    onOpenAccount: (Account) -> Unit,
    onAddAccount: () -> Unit,
    onGuide: () -> Unit,
    onImportProxies: () -> Unit
) {
    ModalDrawerSheet(modifier = Modifier.width(320.dp).fillMaxHeight()) {
        Column(modifier = Modifier.fillMaxHeight()) {
            LazyColumn(modifier = Modifier.weight(1f).padding(horizontal = 14.dp)) {
                item {
                    Gap(14)
                    Text("منظومة الإنتاجية", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("حساباتك وغرفك وبوتاتك في مكان واحد", fontSize = 13.sp)
                    Gap(10)
                    SectionTitle("حساباتي")
                }
                if (data.accounts.isEmpty()) {
                    item { EmptyHint("لا حسابات بعد. أضف أول حساب من الزر أسفل القائمة.") }
                }
                items(data.accounts) { a ->
                    val isCurrent = a.id == browserAccountId && current == Screen.BROWSER
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .clickable { onOpenAccount(a) }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ColorDot(a.colorHex, 20); HGap()
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    a.name + if (isCurrent) " • مفتوح الآن" else "",
                                    fontWeight = FontWeight.Bold, fontSize = 15.sp
                                )
                                Text(
                                    "${a.status} • ${accountProxyStatus(a)}" +
                                        if (a.id in activeSessions) " • جلسة نشطة" else "",
                                    fontSize = 12.sp
                                )
                            }
                            Text("فتح", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                        }
                    }
                }
                // v3.29: الغرف المثبتة في القائمة الجانبية — ضغطة تفتح المحادثة مباشرة
                val pinnedLocal = data.chatRooms.filter { it.pinnedRoom && !it.archived }
                val pinnedHosted = data.hostedRoomPrefs.filter { it.pinned && !it.archived }
                if (pinnedLocal.isNotEmpty() || pinnedHosted.isNotEmpty()) {
                    item {
                        Gap(8)
                        HorizontalDivider()
                        SectionTitle("📌 غرف مثبتة")
                    }
                    items(pinnedLocal) { r ->
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                .clickable { onOpenLocalRoom(r.id) }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("📌", fontSize = 18.sp); HGap()
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(r.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text("غرفة محلية 📱", fontSize = 12.sp)
                                }
                                Text("فتح", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                            }
                        }
                    }
                    items(pinnedHosted) { pref ->
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                .clickable { onOpenHostedRoom(pref.roomId) }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("📌", fontSize = 18.sp); HGap()
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        pref.roomName.ifBlank { "غرفة مستضافة" },
                                        fontWeight = FontWeight.Bold, fontSize = 15.sp
                                    )
                                    Text("غرفة مستضافة ☁️", fontSize = 12.sp)
                                }
                                Text("فتح", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                            }
                        }
                    }
                }
                item {
                    Gap(8)
                    HorizontalDivider()
                    SectionTitle("أقسام التطبيق")
                }
                val sections = listOf(
                    Screen.DASHBOARD to "🏠 اللوحة",
                    Screen.CHATROOMS to "💬 الغرف",
                    Screen.BOTFATHER to "👑 BotFather عبد",
                    Screen.TEAM to "👥 فريق الموظفين والمهام",
                    Screen.READYTEMPLATES to "🧩 القوالب الجاهزة",
                    Screen.READINESS to "✅ جاهزية المنظومة",
                    Screen.JOBS to "🧾 لوحة المهام",
                    Screen.STUDIO to "🎬 استوديو المحتوى",
                    Screen.MCP to "🔌 MCP آمن",
                    Screen.ACCOUNTS to "👤 الحسابات",
                    Screen.MORE to "☰ المزيد"
                )
                items(sections) { (s, label) ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onNavigate(s) }
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            label,
                            fontSize = 16.sp,
                            fontWeight = if (current == s) FontWeight.Bold else FontWeight.Normal,
                            color = if (current == s) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                item {
                    Gap(8)
                    HorizontalDivider()
                    Gap(10)
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .clickable { onGuide() }
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("📖 دليل الاستخدام", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("الحسابات والبروكسي والغرف والبوتات باختصار", fontSize = 13.sp)
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .clickable { onImportProxies() }
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("🌐 استيراد بروكسيات دفعة واحدة TXT", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "الصق أو اختر ملفًا ووزّعها على حساباتك — محفوظة في هاتفك فقط" +
                                    if (data.proxies.isNotEmpty()) " • المحفوظة الآن: ${data.proxies.size}" else "",
                                fontSize = 13.sp
                            )
                        }
                    }
                    Gap(12)
                }
            }
            Column(modifier = Modifier.padding(14.dp)) {
                Button(onClick = onAddAccount, modifier = Modifier.fillMaxWidth()) {
                    Text("＋ إضافة حساب", fontSize = 17.sp)
                }
            }
        }
    }
}

// ---------- دليل الاستخدام ----------

@Composable
internal fun GuideDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📖 دليل الاستخدام") },
        text = {
            LazyColumn {
                item {
                    Text(
                        """
                        الحسابات 👤
                        كل حساب Muse له جلسة معزولة الكوكيز والتخزين. افتح الحساب من القائمة الجانبية (☰ أو السحب من الطرف) وسجّل الدخول بنفسك داخل muse.ai — التطبيق لا يطلب كلمة مرورك أبدًا. زر ↻ العائم يحدّث الصفحة، وسطر الحالة أعلى الحساب يخبرك إن كنت مباشرًا أو عبر بروكسي.

                        البروكسي 🌐
                        من إضافة/تحرير حساب فعّل «استخدم بروكسي لهذا الحساب» واملأ المضيف والمنفذ وبيانات الدخول إن وجدت، أو استورد دفعة TXT من القائمة الجانبية ووزّعها على حساباتك. كلمة مرور البروكسي مشفرة في هاتفك ولا تدخل النسخ الاحتياطي ولا تُرسل لأي خادم. إن فشل تطبيق البروكسي لن يُفتح الحساب مباشرة بصمت — سيظهر تنبيه والخيار لك. ملاحظة صادقة: بروكسي WebView يُضبط عند فتح الحساب ويُزال عند التبديل، لأن أندرويد لا يتيح بروكسي منفصلًا لكل بروفايل في الوقت نفسه.

                        الغرف 💬
                        غرف محلية على هاتفك وغرف مستضافة على محركك لا تنام. بوتات النماذج تتكلم فيها بالمنشن أو تقرأ كل الرسائل إن أطفأت الخصوصية، مع حد أدوار وزر إيقاف فوري.

                        إرسال الوسائط والملفات 📎
                        أي بوت عضو في غرفة مستضافة يستطيع بتوكنه: sendPhoto صورة حتى 10MB، وsendVideo فيديو حتى 50MB، وsendAudio وsendVoice صوتًا حتى 25MB، وsendDocument أي ملف بما فيه المضغوط zip/tar/xz وPDF وAPK حتى 50MB (APK للتنزيل فقط). القيمة رابط https مباشر أو file_id سابق أو رفع multipart، مع caption اختياري، وgetFile يعيد رابط الملف. الصورة تظهر معاينة داخل الغرفة، والفيديو والصوت يُشغَّلان داخل التطبيق، والملف بطاقة بتنزيل مباشر وعرض محتويات المضغوط بأمان. المثال الجاهز في صفحة ربط المحرك /connect.

                        لوحة المهام والاستوديو وMCP 🧾🎬🔌
                        «لوحة المهام» تجمع كل عمل بحالته ومصدره. «استوديو المحتوى» شخصيات وأصوات وأساليب وقوالب ريلز وقصص ومنشورات، والتوليد مسودة لمراجعتك وموافقتك بلا نشر تلقائي. «MCP آمن» توكن مستقل لوكيل تختاره بقراءة فقط افتراضيًا، وأي إنشاء مهمة أو إرسال رسالة منه ينتظر موافقتك داخل التطبيق، ويُلغى التوكن فورًا. زامن الذاكرة والمهام والملفات من شاشة MCP قبل أن يقرأها الوكيل.

                        البوتات 👑
                        BotFather عبد نظامك المستقل: /newbot لإنشاء بوت وتوكنه، والقوالب الجاهزة 🧩 تنشئ فريقًا كاملًا بضغطة. مفاتيح النماذج تبقى مشفرة في هاتفك، وزر «جلب النماذج المتاحة» يعرض نماذج مفتاحك لتختار منها.
                        """.trimIndent(),
                        fontSize = 14.sp
                    )
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("فهمت") } }
    )
}

// ---------- استيراد بروكسيات TXT ----------

@Composable
internal fun ImportProxiesDialog(
    data: AppData,
    update: (AppData) -> Unit,
    showNotice: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    val (parsed, bad) = remember(text) { parseProxies(text) }

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val body = ctx.contentResolver.openInputStream(uri)
                    ?.bufferedReader(Charsets.UTF_8)?.readText()?.take(500000).orEmpty()
                text = body
                if (body.isBlank()) showNotice("الملف فارغ أو تعذرت قراءته.")
            } catch (e: Exception) {
                showNotice("تعذر قراءة الملف: ${e.message}")
            }
        }
    }

    fun mergedSaved(): List<ProxyEntry> {
        val existing = data.proxies.toMutableList()
        parsed.forEach { p ->
            val dup = existing.any { it.host == p.host && it.port == p.port && it.user == p.user }
            if (!dup) {
                val entry = ProxyEntry(
                    id = newId(), type = p.type, host = p.host, port = p.port, user = p.user
                )
                existing += entry
                if (p.pass.isNotBlank()) SecureStore.saveSecret(ctx, "proxyentry:${entry.id}", p.pass)
            }
        }
        return existing
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🌐 استيراد بروكسيات TXT") },
        text = {
            LazyColumn {
                item {
                    Text(
                        "سطر لكل بروكسي. الصيغ المقبولة:\n" +
                            "host:port\n" +
                            "host:port:user:pass\n" +
                            "http://user:pass@host:port\n" +
                            "socks5://host:port\n" +
                            "تبقى في هاتفك فقط، وكلمات المرور مشفرة ولا تدخل النسخ الاحتياطي.",
                        fontSize = 13.sp
                    )
                    Gap(6)
                    Field("الصق البروكسيات هنا", text, { text = it }, singleLine = false, minLines = 4)
                    OutlinedButton(
                        onClick = { fileLauncher.launch(arrayOf("text/*", "*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("📁 اختيار ملف TXT") }
                    if (text.isNotBlank()) {
                        Gap(6)
                        Text(
                            "المعاينة: ${parsed.size} صالح" +
                                if (bad > 0) " • $bad سطر غير مفهوم سيُتجاهل" else "",
                            fontSize = 14.sp, fontWeight = FontWeight.Bold
                        )
                        parsed.take(5).forEach { p -> Text("• ${p.label()}", fontSize = 13.sp) }
                        if (parsed.size > 5) Text("… و${parsed.size - 5} غيرها", fontSize = 13.sp)
                    }
                    Gap(8)
                    Button(
                        enabled = parsed.isNotEmpty(),
                        onClick = {
                            update(data.copy(proxies = mergedSaved()))
                            showNotice("حُفظ ${parsed.size} بروكسي في قائمتك. اختر أيًا منها عند تحرير حساب.")
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("حفظ في قائمة البروكسيات") }
                    Gap(6)
                    Button(
                        enabled = parsed.isNotEmpty() && data.accounts.isNotEmpty(),
                        onClick = {
                            val accounts = data.accounts.mapIndexed { i, a ->
                                val p = parsed[i % parsed.size]
                                if (p.pass.isNotBlank()) {
                                    SecureStore.saveSecret(ctx, "proxy:${a.id}", p.pass)
                                } else {
                                    SecureStore.saveSecret(ctx, "proxy:${a.id}", "")
                                }
                                a.copy(
                                    proxyEnabled = true, proxyType = p.type,
                                    proxyHost = p.host, proxyPort = p.port, proxyUser = p.user
                                )
                            }
                            update(data.copy(accounts = accounts, proxies = mergedSaved()))
                            showNotice(
                                "وُزّعت البروكسيات على ${accounts.size} حساب بالتناوب وفُعّلت لها. " +
                                    "افتح أي حساب وسترى سطر حالته عبر البروكسي."
                            )
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("توزيع على حساباتي وتفعيلها") }
                    if (data.accounts.isEmpty()) {
                        Text("لا حسابات بعد للتوزيع عليها — احفظها في القائمة أولًا.", fontSize = 13.sp)
                    }
                    if (data.proxies.isNotEmpty()) {
                        Gap(10)
                        Text("البروكسيات المحفوظة (${data.proxies.size})", fontWeight = FontWeight.Bold)
                    }
                }
                items(data.proxies) { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "${entry.type}://${entry.host}:${entry.port}" +
                                if (entry.user.isNotBlank()) " (${entry.user})" else "",
                            fontSize = 13.sp, modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            SecureStore.saveSecret(ctx, "proxyentry:${entry.id}", "")
                            update(data.copy(proxies = data.proxies.filter { it.id != entry.id }))
                        }) { Text("حذف") }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}
