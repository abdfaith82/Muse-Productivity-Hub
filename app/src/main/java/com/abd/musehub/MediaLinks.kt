package com.abd.musehub

// v3.18: روابط الوسائط والملفات في رسائل الغرف تفتح داخل التطبيق مباشرة:
// صورة بمعاينة وعارض كامل، فيديو وصوت بمشغل داخلي، PDF بعارض صفحات،
// ومضغوط/ملف ببطاقة تنزيل مباشر لمجلد التنزيلات مع تقدم وإشعار،
// وفك ضغط آمن لعرض محتويات zip دون تنفيذ أي شيء. https فقط،
// ولا تثبيت APK تلقائيًا أبدًا. كاش وسائط خفيف في ملفات التطبيق.

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.zip.ZipInputStream

internal data class MediaLink(val url: String, val name: String, val ext: String, val kind: String)

private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
private val VIDEO_EXT = setOf("mp4", "webm", "mov", "mkv", "3gp")
private val AUDIO_EXT = setOf("mp3", "wav", "m4a", "aac", "ogg", "opus", "flac")
private val ARCHIVE_EXT = setOf("zip", "tar", "gz", "tgz", "xz", "7z", "rar")
private val DOC_EXT = setOf(
    "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "txt", "md", "csv", "json"
)

internal fun detectMediaLinks(text: String): List<MediaLink> {
    val found = LinkedHashMap<String, MediaLink>()
    Regex("https://[^\\s<>\"']+").findAll(text).forEach { m ->
        val url = m.value.trimEnd(')', ']', '}', '.', ',', '،', ';', '؛', '!', '؟')
        val path = url.substringBefore('?').substringBefore('#')
        val rawName = path.substringAfterLast('/')
        val name = try {
            URLDecoder.decode(rawName, "UTF-8")
        } catch (e: Exception) {
            rawName
        }.ifBlank { "ملف" }
        val lower = name.lowercase()
        val ext = when {
            lower.endsWith(".tar.gz") -> "tar.gz"
            lower.endsWith(".tar.xz") -> "tar.xz"
            else -> lower.substringAfterLast('.', "")
        }
        val kind = when {
            ext in IMAGE_EXT -> "image"
            ext in VIDEO_EXT -> "video"
            ext in AUDIO_EXT -> "audio"
            ext == "pdf" -> "pdf"
            ext in ARCHIVE_EXT || ext == "tar.gz" || ext == "tar.xz" -> "archive"
            ext == "apk" -> "apk"
            ext in DOC_EXT -> "doc"
            else -> ""
        }
        if (kind.isNotBlank()) found[url] = MediaLink(url, name, ext, kind)
    }
    return found.values.toList()
}

private fun mediaCacheFile(ctx: Context, link: MediaLink): File {
    val dir = File(ctx.filesDir, "media-cache").apply { mkdirs() }
    val hash = MessageDigest.getInstance("SHA-256")
        .digest(link.url.toByteArray()).joinToString("") { "%02x".format(it) }
    return File(dir, hash + "." + link.ext.replace('.', '_'))
}

private fun pruneMediaCache(ctx: Context) {
    try {
        val dir = File(ctx.filesDir, "media-cache")
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        val cap = 200L * 1024 * 1024
        for (f in files) {
            if (total <= cap) break
            total -= f.length(); f.delete()
        }
    } catch (e: Exception) {
    }
}

private fun openHttps(url: String): HttpURLConnection {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.instanceFollowRedirects = true
    conn.connectTimeout = 20000
    conn.readTimeout = 60000
    conn.setRequestProperty("User-Agent", "MuseHub/3.18 Android")
    return conn
}

/** ينزّل الرابط إلى كاش التطبيق (مرة واحدة) ويرجع الملف. يرفض ما يتجاوز الحد. */
private suspend fun downloadToCache(
    ctx: Context, link: MediaLink, maxBytes: Long
): File = withContext(Dispatchers.IO) {
    val target = mediaCacheFile(ctx, link)
    if (target.exists() && target.length() > 0) return@withContext target
    val conn = openHttps(link.url)
    try {
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException("رد الخادم بخطأ ${conn.responseCode} عند جلب الملف.")
        }
        val len = conn.contentLengthLong
        if (len > maxBytes) {
            throw IllegalStateException(
                "حجم الملف ${fmtSize(len)} أكبر من حد الفتح داخل التطبيق ${fmtSize(maxBytes)}، نزّله مباشرة بدلًا من ذلك."
            )
        }
        val tmp = File(target.absolutePath + ".part")
        var copied = 0L
        conn.inputStream.use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    copied += n
                    if (copied > maxBytes) {
                        tmp.delete()
                        throw IllegalStateException(
                            "تجاوز الملف حد الفتح داخل التطبيق ${fmtSize(maxBytes)}، نزّله مباشرة بدلًا من ذلك."
                        )
                    }
                    out.write(buf, 0, n)
                }
            }
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true); tmp.delete()
        }
        pruneMediaCache(ctx)
        target
    } finally {
        conn.disconnect()
    }
}

private suspend fun remoteSize(link: MediaLink): Long = withContext(Dispatchers.IO) {
    try {
        val conn = openHttps(link.url)
        conn.requestMethod = "HEAD"
        val len = conn.contentLengthLong
        conn.disconnect()
        if (len > 0) len else -1L
    } catch (e: Exception) {
        -1L
    }
}

private fun mimeOf(link: MediaLink): String = when (link.ext) {
    "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"
    "gif" -> "image/gif"; "bmp" -> "image/bmp"
    "mp4" -> "video/mp4"; "webm" -> "video/webm"; "mov" -> "video/quicktime"
    "mkv" -> "video/x-matroska"; "3gp" -> "video/3gpp"
    "mp3" -> "audio/mpeg"; "wav" -> "audio/wav"; "m4a" -> "audio/mp4"
    "aac" -> "audio/aac"; "ogg", "opus" -> "audio/ogg"; "flac" -> "audio/flac"
    "pdf" -> "application/pdf"; "zip" -> "application/zip"
    "apk" -> "application/vnd.android.package-archive"
    "doc" -> "application/msword"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xls" -> "application/vnd.ms-excel"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "ppt" -> "application/vnd.ms-powerpoint"
    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    "txt", "md" -> "text/plain"; "csv" -> "text/csv"; "json" -> "application/json"
    else -> "application/octet-stream"
}

private fun toast(ctx: Context, msg: String) =
    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()

/** نص الرسالة مع بطاقات وسائط: الرابط الطويل يختفي ويبقى النص المحيط. */
@Composable
internal fun MessageTextWithMedia(text: String) {
    val links = remember(text) { detectMediaLinks(text) }
    if (links.isEmpty()) {
        Text(text.trim(), fontSize = 15.sp)
        return
    }
    var cleaned = text
    links.forEach { cleaned = cleaned.replace(it.url, "") }
    cleaned = cleaned.replace(Regex("\\n{3,}"), "\n\n").trim()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (cleaned.isNotBlank()) Text(cleaned, fontSize = 15.sp)
        links.forEach { MediaLinkCard(it) }
    }
}

@Composable
internal fun MediaLinkCard(link: MediaLink) {
    when (link.kind) {
        "image" -> ImageLinkCard(link)
        "video" -> VideoLinkCard(link)
        "audio" -> AudioLinkCard(link)
        else -> FileLinkCard(link)
    }
}

@Composable
private fun LinkActionsRow(link: MediaLink, extra: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        extra()
        TextButton(onClick = { copyText(ctx, "رابط الملف", link.url) }) {
            Text("🔗 نسخ الرابط", fontSize = 12.sp)
        }
    }
}

@Composable
private fun ImageLinkCard(link: MediaLink) {
    val ctx = LocalContext.current
    var bmp by remember(link.url) { mutableStateOf<Bitmap?>(null) }
    var error by remember(link.url) { mutableStateOf("") }
    var full by remember(link.url) { mutableStateOf(false) }
    // v3.24: وضع البيانات الخفيفة — الصورة لا تُحمّل إلا بضغطة عبد
    var loadRequested by remember(link.url) { mutableStateOf(!AccessibilityPrefs.lowDataMode) }
    LaunchedEffect(link.url, loadRequested) {
        if (!loadRequested) return@LaunchedEffect
        try {
            val file = downloadToCache(ctx, link, 25L * 1024 * 1024)
            bmp = withContext(Dispatchers.IO) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                )
            }
            if (bmp == null) error = "تعذر عرض هذه الصورة داخل التطبيق."
        } catch (e: Exception) {
            error = e.message ?: "تعذر تحميل الصورة."
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val b = bmp
        when {
            b != null -> Image(
                bitmap = b.asImageBitmap(), contentDescription = link.name,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth().height(220.dp)
                    .clip(RoundedCornerShape(12.dp)).clickable { full = true }
            )
            !loadRequested -> OutlinedButton(
                onClick = { loadRequested = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("🖼 ${link.name} — اضغط لتحميل الصورة (بيانات خفيفة)") }
            error.isNotBlank() -> Text("🖼 ${link.name}\n$error", fontSize = 13.sp)
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.padding(6.dp))
                Text("جارٍ تحميل الصورة…", fontSize = 13.sp)
            }
        }
        LinkActionsRow(link) {
            if (b != null) {
                TextButton(onClick = { full = true }) { Text("🔍 فتح", fontSize = 12.sp) }
            }
        }
    }
    if (full && bmp != null) {
        FullImageDialog(link, bmp!!) { full = false }
    }
}

@Composable
private fun FullImageDialog(link: MediaLink, bmp: Bitmap, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            Image(
                bitmap = bmp.asImageBitmap(), contentDescription = link.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 6f)
                            offset = if (scale <= 1f) Offset.Zero else offset + pan
                        }
                    }
                    .graphicsLayer(
                        scaleX = scale, scaleY = scale,
                        translationX = offset.x, translationY = offset.y
                    )
            )
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color(0xAA000000)).padding(8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                TextButton(onClick = onClose) { Text("✖ إغلاق", color = Color.White) }
                TextButton(onClick = {
                    scope.launch {
                        try {
                            val file = downloadToCache(ctx, link, 25L * 1024 * 1024)
                            saveImageToGallery(ctx, file, link)
                            toast(ctx, "حُفظت الصورة في المعرض ✅")
                        } catch (e: Exception) {
                            toast(ctx, e.message ?: "تعذر حفظ الصورة.")
                        }
                    }
                }) { Text("💾 حفظ في المعرض", color = Color.White) }
                TextButton(onClick = {
                    scope.launch {
                        try {
                            val file = downloadToCache(ctx, link, 25L * 1024 * 1024)
                            shareFile(ctx, file, link)
                        } catch (e: Exception) {
                            toast(ctx, e.message ?: "تعذر مشاركة الصورة.")
                        }
                    }
                }) { Text("📤 مشاركة", color = Color.White) }
            }
        }
    }
}

private fun saveImageToGallery(ctx: Context, file: File, link: MediaLink) {
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, link.name)
            put(MediaStore.Images.Media.MIME_TYPE, mimeOf(link))
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/منظومة الإنتاجية")
        }
        val uri = ctx.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
        ) ?: throw IllegalStateException("تعذر الحفظ في المعرض.")
        ctx.contentResolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { it.copyTo(out) }
        } ?: throw IllegalStateException("تعذر الحفظ في المعرض.")
    } else {
        val dir = File(
            ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "منظومة الإنتاجية"
        ).apply { mkdirs() }
        file.copyTo(File(dir, link.name), overwrite = true)
    }
}

private fun shareFile(ctx: Context, file: File, link: MediaLink) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeOf(link)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(intent, "مشاركة ${link.name}"))
}

@Composable
private fun VideoLinkCard(link: MediaLink) {
    var play by remember(link.url) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth().height(180.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF1B2430)).clickable { play = true },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("▶️", fontSize = 40.sp)
                Text(
                    "🎬 ${link.name}", color = Color.White, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
                Text("اضغط للتشغيل داخل التطبيق", color = Color(0xFFB0BEC5), fontSize = 12.sp)
            }
        }
        LinkActionsRow(link) {
            TextButton(onClick = { play = true }) { Text("▶️ تشغيل", fontSize = 12.sp) }
        }
        DownloadDirectButton(link)
    }
    if (play) {
        VideoPlayerDialog(link = link, onClose = { play = false })
    }
}

/** سبب خطأ تشغيل عربي واضح بدل شاشة سوداء صامتة (v3.23). */
private fun playerErrorAr(e: PlaybackException): String = when (e.errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
        "انقطع الاتصال أو بطيء جدًا. تحقق من الإنترنت ثم أعد المحاولة."
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
        "الخادم رفض الرابط أو انتهت صلاحيته. اطلب رابطًا جديدًا أو نزّله مباشرة."
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
        "الملف غير موجود على الرابط (404). اطلب إعادة إرساله."
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
        "ترميز هذا الفيديو غير مدعوم في هاتفك داخل التطبيق. جرّب فتحه بمشغل الهاتف أو تنزيله."
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
        "صيغة الملف غير مفهومة للمشغل (قد لا يكون فيديو حقيقيًا). نزّله وافتحه بمشغل الهاتف."
    else -> "تعذر التشغيل: ${e.message ?: "سبب غير معروف"}. جرّب إعادة المحاولة أو التنزيل المباشر."
}

/** مشغل فيديو حديث ExoPlayer (v3.23): ترويسات وإعادة توجيه وتشغيل متدفق
 *  Range لروابط المحرك والخارجية، مؤشر تحميل، وسبب خطأ عربي مع بدائل. */
@Composable
private fun VideoPlayerDialog(link: MediaLink, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var buffering by remember(link.url) { mutableStateOf(true) }
    var errorText by remember(link.url) { mutableStateOf("") }
    var retryKey by remember(link.url) { mutableStateOf(0) }
    val player = remember(link.url, retryKey) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android) MuseProductivityHub/3.24")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20000)
            .setReadTimeoutMs(30000)
            .setDefaultRequestProperties(mapOf("Accept" to "video/*,*/*;q=0.8"))
        ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build().apply {
                setMediaItem(MediaItem.fromUri(Uri.parse(link.url)))
                playWhenReady = true
                prepare()
            }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) errorText = ""
            }
            override fun onPlayerError(error: PlaybackException) {
                buffering = false
                errorText = playerErrorAr(error)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { c ->
                    PlayerView(c).apply {
                        this.player = player
                        useController = true
                        setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                    }
                },
                update = { it.player = player },
                modifier = Modifier.fillMaxSize()
            )
            if (buffering && errorText.isBlank()) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = Color.White)
                    Text("جارٍ تحميل الفيديو…", color = Color.White, fontSize = 14.sp)
                }
            }
            if (errorText.isNotBlank()) {
                Card(
                    modifier = Modifier.align(Alignment.Center).padding(20.dp)
                        .widthIn(max = 420.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("🎬 ${link.name}", fontWeight = FontWeight.Bold)
                        Text(errorText, fontSize = 14.sp)
                        Gap(8)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { errorText = ""; buffering = true; retryKey++ },
                                modifier = Modifier.weight(1f)
                            ) { Text("🔄 إعادة محاولة") }
                            OutlinedButton(
                                onClick = {
                                    try {
                                        ctx.startActivity(
                                            Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(Uri.parse(link.url), "video/*")
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                        )
                                    } catch (e: Exception) {
                                        toast(ctx, "لا مشغل فيديو آخر على الهاتف. نزّل الملف مباشرة.")
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("📱 مشغل الهاتف") }
                        }
                        Gap(6)
                        DownloadDirectButton(link)
                    }
                }
            }
            Row(
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onClose) { Text("✖ إغلاق", color = Color.White) }
                Text(
                    link.name, color = Color.White, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }
        }
    }
}
@Composable
private fun AudioLinkCard(link: MediaLink) {
    val ctx = LocalContext.current
    var playing by remember(link.url) { mutableStateOf(false) }
    var ready by remember(link.url) { mutableStateOf(false) }
    var pos by remember(link.url) { mutableStateOf(0) }
    var dur by remember(link.url) { mutableStateOf(0) }
    val player = remember(link.url) { MediaPlayer() }
    DisposableEffect(link.url) {
        onDispose { try { player.release() } catch (e: Exception) { } }
    }
    LaunchedEffect(playing) {
        while (playing) {
            try {
                pos = player.currentPosition; dur = player.duration
            } catch (e: Exception) {
            }
            delay(500)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("🎵 ${link.name}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                try {
                    if (playing) {
                        player.pause(); playing = false
                    } else if (ready) {
                        player.start(); playing = true
                    } else {
                        player.reset()
                        player.setDataSource(link.url)
                        player.setOnPreparedListener {
                            ready = true; dur = it.duration; it.start(); playing = true
                        }
                        player.setOnCompletionListener { playing = false; pos = 0 }
                        player.setOnErrorListener { _, _, _ ->
                            playing = false
                            toast(ctx, "تعذر تشغيل هذا الصوت داخل التطبيق، جرّب تنزيله مباشرة.")
                            true
                        }
                        player.prepareAsync()
                        toast(ctx, "جارٍ تجهيز الصوت…")
                    }
                } catch (e: Exception) {
                    toast(ctx, "تعذر تشغيل الصوت.")
                }
            }) { Text(if (playing) "⏸ إيقاف" else "▶️ تشغيل الصوت") }
            HGap(8)
            Text(
                if (dur > 0) "${pos / 1000} / ${dur / 1000} ثانية" else "",
                fontSize = 12.sp
            )
        }
        if (dur > 0) {
            Slider(
                value = pos.toFloat(), valueRange = 0f..dur.toFloat(),
                onValueChange = { v ->
                    pos = v.toInt()
                    try { player.seekTo(pos) } catch (e: Exception) { }
                },
                modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth()
            )
        }
        LinkActionsRow(link)
        DownloadDirectButton(link)
    }
}

/** زر تنزيل مباشر لمجلد تنزيلات الهاتف مع تقدم وإشعار نظام وزر فتح. */
@Composable
private fun DownloadDirectButton(link: MediaLink) {
    val ctx = LocalContext.current
    var size by remember(link.url) { mutableStateOf(-1L) }
    var confirm by remember(link.url) { mutableStateOf(false) }
    var downloadId by remember(link.url) { mutableStateOf(-1L) }
    var progress by remember(link.url) { mutableStateOf(-1) }
    var done by remember(link.url) { mutableStateOf(false) }
    var failed by remember(link.url) { mutableStateOf("") }
    LaunchedEffect(link.url) { size = remoteSize(link) }
    LaunchedEffect(downloadId) {
        if (downloadId < 0) return@LaunchedEffect
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        while (true) {
            var status = -1; var soFar = 0L; var total = -1L
            dm.query(DownloadManager.Query().setFilterById(downloadId))?.use { c ->
                if (c.moveToFirst()) {
                    status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    soFar = c.getLong(
                        c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                    )
                    total = c.getLong(
                        c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    )
                }
            }
            if (total > 0) progress = (soFar * 100 / total).toInt()
            when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    done = true; progress = 100
                    recordDownloadJob(ctx, link.name, "download_ready", "اكتمل في مجلد التنزيلات")
                    break
                }
                DownloadManager.STATUS_FAILED -> {
                    failed = "فشل التنزيل، تحقق من الاتصال ثم أعد المحاولة."
                    recordDownloadJob(ctx, link.name, "failed", failed)
                    break
                }
                -1 -> break
            }
            delay(700)
        }
    }
    fun start() {
        if (size > 500L * 1024 * 1024) {
            toast(ctx, "حجم الملف ${fmtSize(size)} أكبر من حد التنزيل المباشر 500 ميغابايت.")
            return
        }
        try {
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(link.url))
                .setTitle(link.name)
                .setDescription("منظومة الإنتاجية — تنزيل مباشر")
                .setMimeType(mimeOf(link))
                .setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, link.name)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(true)
            downloadId = dm.enqueue(req)
            recordDownloadJob(ctx, link.name, "running", "تنزيل مباشر إلى مجلد التنزيلات")
            done = false; failed = ""; progress = 0
            toast(ctx, "بدأ تنزيل «${link.name}» إلى مجلد التنزيلات ⬇")
        } catch (e: Exception) {
            toast(ctx, "تعذر بدء التنزيل: ${e.message ?: ""}")
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = {
                if (size > 50L * 1024 * 1024) confirm = true else start()
            }) { Text("⬇ تنزيل مباشر", fontSize = 13.sp) }
            if (size > 0) Text(fmtSize(size), fontSize = 12.sp)
            if (done) {
                OutlinedButton(onClick = {
                    try {
                        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                        val uri = dm.getUriForDownloadedFile(downloadId)
                        if (uri != null && link.kind != "apk") {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, mimeOf(link))
                                addFlags(
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                        Intent.FLAG_ACTIVITY_NEW_TASK
                                )
                            }
                            ctx.startActivity(intent)
                        } else {
                            ctx.startActivity(
                                Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    } catch (e: Exception) {
                        toast(ctx, "الملف في مجلد التنزيلات، افتحه من تطبيق ملفاتك.")
                    }
                }) { Text("📂 فتح", fontSize = 13.sp) }
            }
        }
        if (downloadId >= 0 && !done && failed.isBlank()) {
            if (progress in 0..100) {
                LinearProgressIndicator(
                    progress = progress / 100f,
                    modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth()
                )
                Text("جارٍ التنزيل… $progress%", fontSize = 12.sp)
            } else {
                Text("جارٍ التنزيل…", fontSize = 12.sp)
            }
        }
        if (done) Text("اكتمل التنزيل في مجلد التنزيلات ✅", fontSize = 12.sp)
        if (failed.isNotBlank()) Text("⚠️ $failed", fontSize = 12.sp)
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("تنزيل ملف كبير") },
            text = {
                Text(
                    "حجم «${link.name}» هو ${fmtSize(size)} وسيستهلك من بيانات هاتفك. هل تنزّله الآن؟"
                )
            },
            confirmButton = {
                Button(onClick = { confirm = false; start() }) { Text("نعم، نزّل") }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun FileLinkCard(link: MediaLink) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var size by remember(link.url) { mutableStateOf(-1L) }
    var zipEntries by remember(link.url) { mutableStateOf<List<String>?>(null) }
    var pdfFile by remember(link.url) { mutableStateOf<File?>(null) }
    var busy by remember(link.url) { mutableStateOf(false) }
    LaunchedEffect(link.url) { size = remoteSize(link) }
    val icon = when (link.kind) {
        "pdf" -> "📕"; "archive" -> "🗜️"; "apk" -> "📱"; else -> "📄"
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("$icon ${link.name}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(
                when (link.kind) {
                    "pdf" -> "ملف PDF — يفتح داخل التطبيق"
                    "archive" -> "ملف مضغوط — نزّله مباشرة أو اعرض محتوياته بأمان"
                    "apk" -> "تطبيق أندرويد — يُنزَّل فقط، ولا يُثبَّت تلقائيًا أبدًا"
                    else -> "مستند — يفتح بعارض هاتفك بضغطة"
                } + if (size > 0) " • ${fmtSize(size)}" else "",
                fontSize = 12.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (link.kind) {
                    "pdf" -> OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    pdfFile = downloadToCache(ctx, link, 50L * 1024 * 1024)
                                } catch (e: Exception) {
                                    toast(ctx, e.message ?: "تعذر فتح PDF.")
                                }
                                busy = false
                            }
                        }
                    ) { Text(if (busy) "جارٍ الفتح…" else "📖 فتح داخل التطبيق", fontSize = 13.sp) }
                    "archive" -> OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            if (link.ext != "zip") {
                                toast(
                                    ctx,
                                    "عرض المحتويات داخل التطبيق لملفات zip؛ هذا الملف نزّله مباشرة وفكّه بتطبيق ملفاتك."
                                )
                            } else {
                                busy = true
                                scope.launch {
                                    try {
                                        val file = downloadToCache(ctx, link, 100L * 1024 * 1024)
                                        zipEntries = withContext(Dispatchers.IO) {
                                            val list = mutableListOf<String>()
                                            ZipInputStream(file.inputStream()).use { zip ->
                                                var e = zip.nextEntry
                                                while (e != null && list.size < 500) {
                                                    list += (if (e.isDirectory) "📁 " else "📄 ") +
                                                        e.name +
                                                        if (e.size >= 0) " • ${fmtSize(e.size)}" else ""
                                                    zip.closeEntry()
                                                    e = zip.nextEntry
                                                }
                                            }
                                            if (list.isEmpty()) listOf("الأرشيف فارغ أو غير مقروء.")
                                            list
                                        }
                                    } catch (e: Exception) {
                                        toast(ctx, e.message ?: "تعذر قراءة محتويات المضغوط.")
                                    }
                                    busy = false
                                }
                            }
                        }
                    ) { Text(if (busy) "جارٍ القراءة…" else "👀 عرض المحتويات", fontSize = 13.sp) }
                    "doc" -> OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    val file = downloadToCache(ctx, link, 50L * 1024 * 1024)
                                    val uri = FileProvider.getUriForFile(
                                        ctx, ctx.packageName + ".fileprovider", file
                                    )
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, mimeOf(link))
                                        addFlags(
                                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                                Intent.FLAG_ACTIVITY_NEW_TASK
                                        )
                                    }
                                    ctx.startActivity(
                                        Intent.createChooser(intent, "فتح ${link.name}")
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (e: Exception) {
                                    toast(
                                        ctx,
                                        "لا عارض لهذا المستند في هاتفك، نزّله مباشرة بدلًا من ذلك."
                                    )
                                }
                                busy = false
                            }
                        }
                    ) { Text(if (busy) "جارٍ الفتح…" else "📖 فتح", fontSize = 13.sp) }
                }
            }
            DownloadDirectButton(link)
            LinkActionsRow(link)
        }
    }
    zipEntries?.let { entries ->
        AlertDialog(
            onDismissRequest = { zipEntries = null },
            title = { Text("🗜️ محتويات ${link.name}") },
            text = {
                Column {
                    Text(
                        "عرض آمن فقط: لم يُفك أي ملف على القرص ولم يُنفَّذ أي شيء.",
                        fontSize = 12.sp
                    )
                    Gap(6)
                    LazyColumn(modifier = Modifier.height(320.dp)) {
                        items(entries) { Text(it, fontSize = 13.sp) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { zipEntries = null }) { Text("إغلاق") }
            }
        )
    }
    pdfFile?.let { file ->
        PdfViewerDialog(link, file) { pdfFile = null }
    }
}

@Composable
private fun PdfViewerDialog(link: MediaLink, file: File, onClose: () -> Unit) {
    var page by remember(file) { mutableStateOf(0) }
    var count by remember(file) { mutableStateOf(0) }
    var bmp by remember(file) { mutableStateOf<Bitmap?>(null) }
    var error by remember(file) { mutableStateOf("") }
    LaunchedEffect(file, page) {
        try {
            val rendered = withContext(Dispatchers.IO) {
                val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(fd)
                val total = renderer.pageCount
                val p = renderer.openPage(page.coerceIn(0, (total - 1).coerceAtLeast(0)))
                val w = 1080
                val h = (w.toFloat() * p.height / p.width.coerceAtLeast(1)).toInt()
                    .coerceIn(200, 2400)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                p.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                p.close(); renderer.close(); fd.close()
                total to bitmap
            }
            count = rendered.first; bmp = rendered.second
        } catch (e: Exception) {
            error = "تعذر عرض هذا PDF داخل التطبيق، نزّله مباشرة وافتحه بعارض هاتفك."
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.background).padding(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "📕 ${link.name}", fontWeight = FontWeight.Bold, fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClose) { Text("✖ إغلاق") }
            }
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.TopCenter
            ) {
                val b = bmp
                when {
                    error.isNotBlank() -> Text(error, fontSize = 14.sp)
                    b != null -> Image(
                        bitmap = b.asImageBitmap(), contentDescription = "صفحة ${page + 1}",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth()
                    )
                    else -> CircularProgressIndicator(modifier = Modifier.padding(20.dp))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    enabled = page > 0, onClick = { page-- }
                ) { Text("⬅ السابق") }
                Text(
                    if (count > 0) "صفحة ${page + 1} من $count" else "…",
                    fontSize = 13.sp
                )
                OutlinedButton(
                    enabled = page < count - 1, onClick = { page++ }
                ) { Text("التالي ➡") }
            }
        }
    }
}
