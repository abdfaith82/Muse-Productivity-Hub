package com.abd.musehub

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Inflater
import java.util.zip.ZipInputStream

// ---------- مرفقات الغرف لدراسة الفريق (v3.11) ----------
// الاستخراج محلي في الهاتف؛ الأصل يبقى في الهاتف؛ ما يصل المزود هو حزمة
// السياق النصية (أو الصورة المصغرة لنماذج الرؤية) بعد تنبيه عبد وموافقته.

internal const val ATTACH_MAX_BYTES = 10L * 1024 * 1024
internal const val ATTACH_TEXT_CAP = 80000
internal const val ATTACH_PACKET_CAP = 12000

internal fun attachKindAr(kind: String): String = when (kind) {
    "text" -> "نص/كود"
    "pdf" -> "PDF"
    "image" -> "صورة"
    "docx" -> "Word‏ (docx)"
    else -> "ملف"
}

internal fun fmtSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes بايت"
    bytes < 1024 * 1024 -> "${bytes / 1024} كيلوبايت"
    else -> String.format("%.1f ميغابايت", bytes / 1048576.0)
}

private val TEXT_EXTS = setOf(
    "txt", "md", "markdown", "csv", "tsv", "json", "xml", "html", "htm", "log",
    "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "css", "sh", "yml", "yaml",
    "toml", "ini", "cfg", "c", "cpp", "h", "cs", "go", "rs", "php", "rb", "sql", "gradle"
)

internal object AttachmentStore {
    private fun dir(ctx: Context): File = File(ctx.filesDir, "attachments").apply { mkdirs() }
    fun fileOf(ctx: Context, att: RoomAttachment): File = File(dir(ctx), att.id)

    /** يستورد ملفًا من Uri ويستخرج نصه محليًا. يرمي IllegalStateException عربية عند الرفض. */
    fun importUri(ctx: Context, uri: Uri, roomKey: String, roomName: String): RoomAttachment {
        var name = ""
        var size = -1L
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) name = c.getString(ni) ?: ""
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/') ?: "ملف"
        val mime = ctx.contentResolver.getType(uri) ?: ""
        if (size > ATTACH_MAX_BYTES) {
            throw IllegalStateException(
                "الملف «$name» حجمه ${fmtSize(size)} ويتجاوز حد الإرفاق ${fmtSize(ATTACH_MAX_BYTES)}. " +
                    "اختر ملفًا أصغر أو قسّمه ثم أرفق أجزاءه."
            )
        }
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > ATTACH_MAX_BYTES) {
                    throw IllegalStateException(
                        "الملف «$name» يتجاوز حد الإرفاق ${fmtSize(ATTACH_MAX_BYTES)}. اختر ملفًا أصغر."
                    )
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: throw IllegalStateException("تعذر فتح الملف «$name». جرّب اختياره من جديد.")

        val ext = name.substringAfterLast('.', "").lowercase()
        val kind = when {
            mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp") -> "image"
            mime == "application/pdf" || ext == "pdf" -> "pdf"
            ext == "docx" || mime.contains("wordprocessingml") -> "docx"
            mime.startsWith("text/") || mime == "application/json" || ext in TEXT_EXTS -> "text"
            else -> "other"
        }
        if (kind == "other") {
            throw IllegalStateException(
                "نوع الملف «$name» غير مدعوم للدراسة. المدعوم: نصوص وكود وCSV وJSON وPDF وصور وdocx. " +
                    "حوّله إلى أحدها ثم أرفقه."
            )
        }
        val extracted = when (kind) {
            "text" -> String(bytes, Charsets.UTF_8).replace("\u0000", "")
            "pdf" -> extractPdfText(bytes)
            "docx" -> extractDocxText(bytes)
            else -> ""
        }.trim().take(ATTACH_TEXT_CAP)
        val att = RoomAttachment(
            id = newId(), roomKey = roomKey, roomName = roomName,
            fileName = name, mime = mime, sizeBytes = bytes.size.toLong(), kind = kind,
            extractedText = extracted,
            outline = buildOutline(extracted),
            chunkCount = chunkText(extracted).size
        )
        fileOf(ctx, att).writeBytes(bytes)
        return att
    }

    fun delete(ctx: Context, att: RoomAttachment) {
        try { fileOf(ctx, att).delete() } catch (e: Exception) { /* تجاهل */ }
    }

    /** صورة مصغرة base64 لنماذج الرؤية، أو null إن لم تكن صورة/تعذر فكها. */
    fun visionImage(ctx: Context, att: RoomAttachment): Pair<String, String>? {
        if (att.kind != "image") return null
        return try {
            val bytes = fileOf(ctx, att).readBytes()
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val maxSide = 1024
            val scale = minOf(1f, maxSide.toFloat() / maxOf(bmp.width, bmp.height))
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bmp, (bmp.width * scale).toInt().coerceAtLeast(1),
                    (bmp.height * scale).toInt().coerceAtLeast(1), true
                )
            } else bmp
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
            "image/jpeg" to Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (e: Exception) {
            null
        }
    }
}

/** فهرس أقسام: عناوين وأوائل فقرات، ليقرأ الفريق خريطة الملف قبل تفاصيله. */
internal fun buildOutline(text: String): String {
    if (text.isBlank()) return ""
    val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
    val heads = lines.filter {
        it.startsWith("#") || (it.length in 4..70 && !it.endsWith(".") && !it.endsWith("،") &&
            (it.endsWith(":") || it == it.uppercase() && it.any { c -> c.isLetter() }))
    }.take(25)
    val picked = if (heads.size >= 3) heads else lines.take(12).map { it.take(90) }
    return picked.joinToString("\n") { "- ${it.removePrefix("#").trim().take(100)}" }
}

/** تقطيع ذكي عند حدود فقرات/عناوين، كل قطعة ~4000 حرف. */
internal fun chunkText(text: String, chunkChars: Int = 4000): List<String> {
    if (text.isBlank()) return emptyList()
    if (text.length <= chunkChars) return listOf(text)
    val chunks = mutableListOf<String>()
    var current = StringBuilder()
    for (para in text.split(Regex("\n\\s*\n"))) {
        if (current.length + para.length > chunkChars && current.isNotEmpty()) {
            chunks += current.toString().trim()
            current = StringBuilder()
        }
        if (para.length > chunkChars) {
            var rest = para
            while (rest.length > chunkChars) {
                val cut = rest.lastIndexOf(' ', chunkChars).takeIf { it > chunkChars / 2 } ?: chunkChars
                chunks += rest.take(cut).trim()
                rest = rest.drop(cut).trim()
            }
            current.append(rest).append("\n\n")
        } else {
            current.append(para).append("\n\n")
        }
    }
    if (current.isNotBlank()) chunks += current.toString().trim()
    return chunks.filter { it.isNotBlank() }
}

/**
 * حزمة سياق الملف للبوت الأول: فهرس + نص حتى الحد، مع تنبيه إن قُصّ.
 * بقية الفريق يقرأ خلاصة الأول من المحضر بدل إعادة الملف كاملًا لكل بوت.
 */
internal fun attachmentPacket(att: RoomAttachment, cap: Int = ATTACH_PACKET_CAP): String {
    val head = "📎 ملف مرفق للدراسة: «${att.fileName}» (${attachKindAr(att.kind)}، ${fmtSize(att.sizeBytes)}" +
        (if (att.chunkCount > 1) "، ${att.chunkCount} أقسام" else "") + ")"
    if (att.kind == "image") {
        return "$head\nهذه صورة أرفقها عبد؛ إن وصلك محتواها البصري فصِف ما تراه وحلّله ضمن دورك، " +
            "وإن لم يصلك فقل ذلك صراحة واطلب وصفًا نصيًا."
    }
    if (att.extractedText.isBlank()) {
        return "$head\n⚠️ تعذر استخراج نص من هذا الملف محليًا في الهاتف، فلا تخترع محتواه؛ " +
            "اطلب من عبد نسخة نصية أو لقطات من صفحاته."
    }
    val body = att.extractedText.take(cap)
    val truncated = att.extractedText.length > cap
    return buildString {
        append(head).append("\n")
        if (att.outline.isNotBlank()) append("فهرس الأقسام:\n").append(att.outline).append("\n\n")
        append("نص الملف").append(if (truncated) " (الجزء الأول، والملف أطول)" else "").append(":\n")
        append(body)
        if (truncated) {
            append("\n\n[قُصّ النص عند $cap حرف من أصل ${att.extractedText.length}؛ " +
                "ادرس ما وصلك واذكر ما تحتاج بقية الملف إن لزم.]")
        }
    }
}

internal fun attachmentOutlineNote(att: RoomAttachment): String =
    "📎 الملف «${att.fileName}» درسه البوت الأول في هذا التشغيل؛ اعتمد على خلاصته في المحضر " +
        "وفهرس أقسامه:\n${att.outline.ifBlank { "(لا فهرس)" }}"

/** استخراج نص PDF محلي بلا مكتبات: فك تدفقات Flate وقراءة عمليات Tj/TJ. */
internal fun extractPdfText(bytes: ByteArray): String {
    val raw = String(bytes, Charsets.ISO_8859_1)
    val out = StringBuilder()
    var idx = 0
    while (true) {
        val s = raw.indexOf("stream", idx)
        if (s < 0) break
        var start = s + 6
        if (start < raw.length && raw[start] == '\r') start++
        if (start < raw.length && raw[start] == '\n') start++
        val e = raw.indexOf("endstream", start)
        if (e < 0) break
        val chunk = bytes.copyOfRange(start, e)
        val decoded = try {
            val inflater = Inflater()
            inflater.setInput(chunk)
            val buf = ByteArray(256 * 1024)
            val sb = StringBuilder()
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) break
                sb.append(String(buf, 0, n, Charsets.ISO_8859_1))
                if (sb.length > ATTACH_TEXT_CAP) break
            }
            inflater.end()
            sb.toString()
        } catch (ex: Exception) {
            String(chunk, Charsets.ISO_8859_1)
        }
        out.append(pdfTextOps(decoded)).append("\n")
        if (out.length > ATTACH_TEXT_CAP) break
        idx = e + 9
    }
    return out.toString().replace(Regex("[ \\t]{2,}"), " ").replace(Regex("\n{3,}"), "\n\n").trim()
}

private fun pdfTextOps(content: String): String {
    val sb = StringBuilder()
    // (نص) Tj و [(أ) 10 (ب)] TJ و <hex> Tj
    val strRe = Regex("\\((?:\\\\.|[^\\\\()])*\\)\\s*(?:Tj|'|\")")
    val arrRe = Regex("\\[(.*?)]\\s*TJ", RegexOption.DOT_MATCHES_ALL)
    val hexRe = Regex("<([0-9A-Fa-f\\s]+)>\\s*Tj")
    val events = mutableListOf<Pair<Int, String>>()
    strRe.findAll(content).forEach { m ->
        events += m.range.first to unescapePdf(m.value.substring(1, m.value.lastIndexOf(')')))
    }
    arrRe.findAll(content).forEach { m ->
        val inner = m.groupValues[1]
        val parts = Regex("\\((?:\\\\.|[^\\\\()])*\\)").findAll(inner)
            .joinToString("") { unescapePdf(it.value.drop(1).dropLast(1)) }
        if (parts.isNotBlank()) events += m.range.first to parts
    }
    hexRe.findAll(content).forEach { m ->
        val hex = m.groupValues[1].replace(Regex("\\s"), "")
        val decoded = try {
            val bs = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            if (bs.size >= 2 && bs[0] == 0xFE.toByte() && bs[1] == 0xFF.toByte()) {
                String(bs, 2, bs.size - 2, Charsets.UTF_16BE)
            } else String(bs, Charsets.ISO_8859_1)
        } catch (e: Exception) { "" }
        if (decoded.isNotBlank()) events += m.range.first to decoded
    }
    events.sortedBy { it.first }.forEach { sb.append(it.second).append("\n") }
    return sb.toString()
}

private fun unescapePdf(s: String): String {
    val sb = StringBuilder()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '\\' && i + 1 < s.length) {
            when (val n = s[i + 1]) {
                'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                '(', ')', '\\' -> sb.append(n)
                else -> if (n.isDigit()) {
                    var oct = ""
                    var j = i + 1
                    while (j < s.length && j < i + 4 && s[j].isDigit()) { oct += s[j]; j++ }
                    sb.append(oct.toIntOrNull(8)?.toChar() ?: ' ')
                    i = j - 2
                } else sb.append(n)
            }
            i += 2
        } else {
            sb.append(c); i++
        }
    }
    return sb.toString()
}

/** استخراج نص docx: word/document.xml داخل zip، بلا مكتبات ثقيلة. */
internal fun extractDocxText(bytes: ByteArray): String {
    return try {
        ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            var xml: String? = null
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    xml = zip.readBytes().toString(Charsets.UTF_8)
                    break
                }
                entry = zip.nextEntry
            }
            val doc = xml ?: return ""
            doc.replace(Regex("</w:p>"), "\n")
                .replace(Regex("<w:tab[^>]*/>"), "\t")
                .replace(Regex("<[^>]+>"), "")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'")
                .replace(Regex("\n{3,}"), "\n\n").trim()
        }
    } catch (e: Exception) {
        ""
    }
}

// ---------- واجهة الإرفاق ----------

@Composable
internal fun AttachFileButton(label: String = "📎 إرفاق ملف", onPicked: (Uri) -> Unit) {
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onPicked(uri) }
    OutlinedButton(onClick = { launcher.launch(arrayOf("*/*")) }) { Text(label, fontSize = 13.sp) }
}

/** معاينة قبل الإرسال: الاسم والحجم والنوع وتنبيه الخصوصية الصريح. */
@Composable
internal fun AttachmentPreviewDialog(
    att: RoomAttachment,
    providerNames: List<String>,
    task: String,
    onTaskChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("📎 دراسة ملف مع الفريق") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("«${att.fileName}»", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "${attachKindAr(att.kind)} • ${fmtSize(att.sizeBytes)}" +
                        if (att.extractedText.isNotBlank())
                            " • استُخرج ${att.extractedText.length} حرف نصًا في هاتفك" +
                                if (att.chunkCount > 1) " (${att.chunkCount} أقسام)" else ""
                        else "",
                    fontSize = 13.sp
                )
                if (att.kind != "image" && att.extractedText.isBlank()) {
                    Text(
                        "⚠️ تعذر استخراج نص من هذا الملف محليًا؛ سيصل الفريق وصفه فقط وسيطلب نسخة نصية. " +
                            "إن كان PDF مصورًا فأرفق لقطات صفحاته صورًا بدلًا منه.",
                        fontSize = 13.sp
                    )
                }
                if (att.outline.isNotBlank()) {
                    Gap(6)
                    Text("فهرس الأقسام:", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(att.outline.take(700), fontSize = 12.sp)
                }
                Gap(8)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "🔒 خصوصية: محتوى هذا الملف سيصل إلى مزودي نماذج البوتات المناداة" +
                            (if (providerNames.isNotEmpty()) " (${providerNames.joinToString("، ")})" else "") +
                            " ليقرأوه. الملف الأصلي يبقى في هاتفك، ولا يدخل النسخ الاحتياطي، " +
                            "وتستطيع حذف المرفق من المحادثة بعد الدراسة. لا ترفع ملفًا فيه أسرار لا تريد وصولها للمزود.",
                        fontSize = 12.sp, modifier = Modifier.padding(10.dp)
                    )
                }
                Gap(8)
                Field(
                    "طلبك للفريق… اذكر @username", task, onTaskChange,
                    singleLine = false, minLines = 2
                )
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = task.isNotBlank()) { Text("إرسال للدراسة") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("إلغاء") } }
    )
}

/** قائمة ملفات غرفة: إعادة دراسة، حذف، وتصدير محضر الدراسة. */
@Composable
internal fun RoomAttachmentsDialog(
    roomName: String,
    attachments: List<RoomAttachment>,
    onRestudy: (RoomAttachment) -> Unit,
    onDelete: (RoomAttachment) -> Unit,
    onExport: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📎 ملفات غرفة «$roomName»") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (attachments.isEmpty()) {
                    Text("لا ملفات بعد. اضغط «📎 إرفاق ملف» في الغرفة ليدرس الفريق ملفك.", fontSize = 13.sp)
                }
                attachments.forEach { att ->
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text("«${att.fileName}»", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(
                                "${attachKindAr(att.kind)} • ${fmtSize(att.sizeBytes)} • ${fmtDate(att.createdAt)}" +
                                    if (att.roomKey == "pending") " • وصل بالمشاركة وينتظر الإرفاق" else "",
                                fontSize = 12.sp
                            )
                            SmallButtons(
                                "🔁 إعادة دراسة" to { onRestudy(att) },
                                "🗑 حذف" to { onDelete(att) }
                            )
                        }
                    }
                }
                if (attachments.isNotEmpty()) {
                    Gap(6)
                    OutlinedButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) {
                        Text("📤 تصدير محضر الدراسة Markdown")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}
