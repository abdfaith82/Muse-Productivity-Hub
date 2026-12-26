package com.abd.musehub

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Switch
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material3.OutlinedTextField
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.launch

internal enum class Screen { DASHBOARD, TEAM, BOT, ACCOUNTS, TASKS, ROOMS, MORE, RELAY, TELEGRAM, TEMPLATES, RESULTS, MEDIA, SETTINGS, BROWSER, CHATROOMS, BOTS, ENGINE, HOSTED, TGBRIDGE, BOTFATHER, READYTEMPLATES, READINESS, MEMORY, SCHEDULE, SEARCH, INBOX, QUALITY, JOBS, STUDIO, MCP, MCPWIZARD, DIAGNOSTICS, SUPPORT }

internal fun multiProfileSupported(): Boolean = try {
    WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
} catch (e: Exception) {
    false
}

class MainActivity : ComponentActivity() {
    private var pendingShare by mutableStateOf("")
    // v3.35: وجهة كبسة الإشعار — باردًا من onCreate ودافئًا من onNewIntent
    private var pendingNotif by mutableStateOf<NotifDest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingShare = extractShare(intent)
        pendingNotif = notifDestFromIntent(intent)
        setContent {
            HubApp(pendingShare, { pendingShare = "" }, pendingNotif) { pendingNotif = null }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val shared = extractShare(intent)
        if (shared.isNotBlank()) pendingShare = shared
        notifDestFromIntent(intent)?.let { pendingNotif = it }
    }

    override fun onResume() {
        super.onResume()
        OpenConversation.foreground = true
    }

    override fun onPause() {
        OpenConversation.foreground = false
        super.onPause()
    }

    private fun extractShare(intent: Intent?): String {
        if (intent?.action != Intent.ACTION_SEND &&
            intent?.action != Intent.ACTION_SEND_MULTIPLE) return ""
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        @Suppress("DEPRECATION")
        val streams: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: emptyList()
            else -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        }
        if (streams.isNotEmpty()) {
            // ملفات مشاركة (v3.11، متعددة v3.12): تُستورد مرفقات واردة جاهزة للدراسة
            val imported = mutableListOf<RoomAttachment>()
            var error = ""
            for (stream in streams.take(ATTACH_MAX_FILES)) {
                try {
                    imported += AttachmentStore.importUri(this, stream, "pending", "")
                } catch (e: Exception) {
                    error = e.message ?: ""
                }
            }
            if (imported.isNotEmpty()) {
                val data = Store.load(this)
                Store.save(this, data.copy(attachments =
                    (data.attachments.filter { old -> imported.none { it.id == old.id } } + imported)
                        .takeLast(200)))
                val names = imported.joinToString("، ") {
                    "«${it.fileName}» (${attachKindAr(it.kind)}، ${fmtSize(it.sizeBytes)})"
                }
                return listOf(
                    subject,
                    "📎 وصلت ملفات مشاركة: $names جاهزة لدراسة الفريق: " +
                        "افتح غرفة واضغط «📎 ملفات الغرفة» ثم «إعادة دراسة».",
                    error
                ).filter { it.isNotBlank() }.joinToString("\n\n")
            }
            return listOf(subject, text, error)
                .filter { it.isNotBlank() }.joinToString("\n\n")
        }
        return listOf(subject, text).filter { it.isNotBlank() }.joinToString("\n\n")
    }
}

@Composable
private fun HubApp(
    pendingShare: String, consumeShare: () -> Unit,
    pendingNotif: NotifDest? = null, consumeNotif: () -> Unit = {}
) {
    val ctx = LocalContext.current
    // v3.32: حالة إيقاف المنظومة المحفوظة محليًا تبقى بعد إعادة الفتح
    remember { EnginePauseStore.init(ctx); 0 }
    var data by remember { mutableStateOf(Store.load(ctx).syncQueueToMessages()) }
    var screen by remember { mutableStateOf(Screen.DASHBOARD) }
    var browserAccountId by remember { mutableStateOf<String?>(null) }
    var activeSessions by remember { mutableStateOf<Set<String>>(emptySet()) }
    var unlocked by remember { mutableStateOf(data.settings.pinHash.isEmpty()) }
    var notice by remember { mutableStateOf<String?>(null) }
    // مكدس تنقل لزر الرجوع: كل انتقال يدفع الشاشة الحالية، والرجوع يفرّغ المكدس أولًا
    var backStack by remember { mutableStateOf<List<Screen>>(emptyList()) }
    var lastRootBackAt by remember { mutableStateOf(0L) }
    // القائمة الجانبية (v3.7) وحواراها
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showGuide by remember { mutableStateOf(false) }
    var showImportProxies by remember { mutableStateOf(false) }
    var showAddAccount by remember { mutableStateOf(false) }
    var pendingChatRoomId by remember { mutableStateOf<String?>(null) }
    // v3.29: داخل محادثة غرفة تختفي أشرطة التطبيق (كتيليجرام)
    var inConversation by remember { mutableStateOf(false) }
    var pendingHostedRoomId by remember { mutableStateOf<String?>(null) }
    // v3.35: رسالة الإشعار للتمرير إليها داخل المحادثة
    var pendingMsgId by remember { mutableStateOf("") }
    var pendingRoomSearch by remember { mutableStateOf("") }
    // v3.17: إعادة تشغيل خدمة الخلفية إن كانت مفعلة
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (data.settings.backgroundEnabled) {
            try { HubBackgroundService.start(ctx) } catch (e: Exception) { }
        }
    }
    // v3.33: مزامنة علم إيقاف المنظومة مع المحرك مرة واحدة عند الفتح —
    // إيقاف من مكان آخر يفعّل المحلي والشريط، واستئناف خارجي يلغي
    // الإيقاف المحلي ويسحب المحفوظ. فحص واحد، لا polling جديد.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        syncHubPauseOnOpen(
            ctx, data.settings.hostedUrl,
            SecureStore.secret(ctx, "hosted-admin"), scope
        ) { notice = it }
    }

    fun navigate(to: Screen) {
        if (to == screen) return
        backStack = backStack + screen
        screen = to
    }

    fun parentScreen(s: Screen): Screen = when (s) {
        Screen.BROWSER -> Screen.ACCOUNTS
        Screen.ENGINE, Screen.HOSTED, Screen.TGBRIDGE, Screen.BOT, Screen.ROOMS, Screen.RELAY,
        Screen.TELEGRAM, Screen.TASKS, Screen.TEMPLATES, Screen.RESULTS,
        Screen.MEDIA, Screen.SETTINGS, Screen.BOTS, Screen.READYTEMPLATES, Screen.READINESS, Screen.MEMORY, Screen.SCHEDULE, Screen.SEARCH, Screen.INBOX, Screen.QUALITY, Screen.JOBS, Screen.STUDIO, Screen.MCP, Screen.MCPWIZARD, Screen.DIAGNOSTICS, Screen.SUPPORT, Screen.TEAM -> Screen.BOTFATHER
        Screen.BOTFATHER -> Screen.DASHBOARD
        else -> Screen.DASHBOARD
    }

    fun handleBack() {
        if (drawerState.isOpen) { scope.launch { drawerState.close() }; return }
        if (notice != null) { notice = null; return }
        if (screen == Screen.DASHBOARD) {
            val now = System.currentTimeMillis()
            if (now - lastRootBackAt < 2000) {
                (ctx as? Activity)?.finish()
            } else {
                lastRootBackAt = now
                Toast.makeText(ctx, "اضغط مرة أخرى للخروج", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val prev = backStack.lastOrNull()
        if (prev != null) {
            backStack = backStack.dropLast(1)
            screen = prev
        } else {
            screen = parentScreen(screen)
        }
    }

    fun update(newData: AppData) {
        data = newData
        Store.save(ctx, newData)
    }

    var lastFileStamp by remember { mutableStateOf(Store.lastModified(ctx)) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        // مزامنة مع خدمة تيليجرام الخلفية إن كتبت بيانات جديدة
        while (true) {
            kotlinx.coroutines.delay(if (data.settings.performanceMode) 8000 else 3000)
            val stamp = Store.lastModified(ctx)
            if (stamp > lastFileStamp) {
                lastFileStamp = stamp
                data = Store.load(ctx).syncQueueToMessages()
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        // v3.23: مجدول وتذكيرات أثناء فتح التطبيق (الخلفية تتكفل بها عند تفعيلها)
        while (true) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try { Scheduler.tick(ctx) } catch (e: Exception) { }
            }
            kotlinx.coroutines.delay(30000)
        }
    }
    androidx.compose.runtime.LaunchedEffect(pendingShare) {
        if (pendingShare.isNotBlank()) navigate(if (pendingShare.contains("📎")) Screen.CHATROOMS else Screen.RELAY)
    }
    // v3.35: كبسة الإشعار تفتح محادثتها/شاشتها بعينها — باردًا أو دافئًا
    // أو مفتوحًا على شاشة أخرى. الرجوع بعدها: قائمة الغرف ثم اللوحة ثم
    // خروج مزدوج، مهما كانت الشاشة التي كنا عليها.
    androidx.compose.runtime.LaunchedEffect(pendingNotif) {
        val dest = pendingNotif ?: return@LaunchedEffect
        val plan = notifNavPlan(dest, data.chatRooms.map { it.id }.toSet())
        if (plan.clearAllMessageNotifs) clearAllMessageNotifs(ctx)
        if (dest.isConversation) clearConversationNotif(ctx, dest.kind, dest.id)
        pendingChatRoomId = plan.localRoomId
        pendingHostedRoomId = plan.hostedRoomId
        pendingMsgId = plan.msgId
        backStack = plan.backStack.mapNotNull {
            try { Screen.valueOf(it) } catch (e: Exception) { null }
        }
        screen = try { Screen.valueOf(plan.screen) } catch (e: Exception) { Screen.INBOX }
        plan.notice?.let { notice = it }
        consumeNotif()
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (data.settings.localAlerts) {
            val stuck = data.stuckMessages()
            val overdue = data.tasks.filter { it.due.isNotEmpty() && it.due < todayStr() && it.status != "منجزة" }
            if (stuck.isNotEmpty() || overdue.isNotEmpty()) {
                notifyLocal(
                    ctx, 1003, "منظومة الإنتاجية تحتاج انتباهك",
                    "رسائل متعثرة: ${stuck.size} • مهام متأخرة: ${overdue.size}. اضغط لفتح صندوق الوارد.",
                    dest = NotifDest.inbox()
                )
            }
        }
    }

    val dark = data.settings.darkMode ?: isSystemInDarkTheme()
    val activity = ctx as? Activity
    SideEffect {
        val window = activity?.window
        if (window != null) {
            if (data.settings.secureScreen) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    fun openAccount(account: Account) {
        if (account.id !in activeSessions && activeSessions.size >= data.settings.maxActiveSessions) {
            notice = "وصلت إلى حد الجلسات النشطة (${data.settings.maxActiveSessions}). أوقف حسابًا نشطًا من شاشة الحسابات أو ارفع الحد من الإعدادات."
            return
        }
        activeSessions = activeSessions + account.id
        update(data.copy(accounts = data.accounts.map {
            if (it.id == account.id) it.copy(lastOpened = System.currentTimeMillis()) else it
        }))
        browserAccountId = account.id
        scope.launch { drawerState.close() }
        navigate(Screen.BROWSER)
    }

    AccessibilityPrefs.apply(data.settings)
    val baseDensity = LocalDensity.current
    val effectiveDensity = if (data.settings.largeText) {
        Density(baseDensity.density, baseDensity.fontScale * 1.18f)
    } else baseDensity
    MaterialTheme(
        colorScheme = when {
            dark && data.settings.highContrast -> darkColorScheme(
                primary = Color(0xFF7CFFDE), onPrimary = Color.Black,
                primaryContainer = Color(0xFF005C46), onPrimaryContainer = Color.White,
                secondaryContainer = Color(0xFF263238), onSecondaryContainer = Color.White,
                surfaceVariant = Color(0xFF1C1C1C), onSurfaceVariant = Color.White,
                background = Color.Black, onBackground = Color.White,
                surface = Color(0xFF0A0A0A), onSurface = Color.White,
                error = Color(0xFFFFB4AB), onError = Color.Black
            )
            dark -> darkColorScheme(
                primary = Color(0xFF4FD1B5), onPrimary = Color(0xFF00332A),
                primaryContainer = Color(0xFF14532D), secondaryContainer = Color(0xFF2A2F3A),
                surfaceVariant = Color(0xFF232833), background = Color(0xFF10131A),
                surface = Color(0xFF171B24)
            )
            data.settings.highContrast -> lightColorScheme(
                primary = Color(0xFF004D3B), onPrimary = Color.White,
                primaryContainer = Color(0xFFB9F2DF), onPrimaryContainer = Color.Black,
                secondaryContainer = Color(0xFFDDE3F0), onSecondaryContainer = Color.Black,
                surfaceVariant = Color(0xFFE2E2E2), onSurfaceVariant = Color.Black,
                background = Color.White, onBackground = Color.Black,
                surface = Color.White, onSurface = Color.Black,
                error = Color(0xFF8C0000), onError = Color.White
            )
            else -> lightColorScheme(
                primary = Color(0xFF0E7C66), onPrimary = Color.White,
                primaryContainer = Color(0xFFD9F2E8), secondaryContainer = Color(0xFFE8ECF5),
                surfaceVariant = Color(0xFFF0F2F7), background = Color(0xFFF8F9FC),
                surface = Color.White
            )
        }
    ) {
        CompositionLocalProvider(
            LocalLayoutDirection provides LayoutDirection.Rtl,
            LocalDensity provides effectiveDensity
        ) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                BackHandler(enabled = unlocked) { handleBack() }
                if (!unlocked) {
                    LockScreen(
                        pinHash = data.settings.pinHash,
                        onUnlock = { unlocked = true }
                    )
                } else {
                    ModalNavigationDrawer(
                        drawerState = drawerState,
                        gesturesEnabled = screen != Screen.BROWSER && !data.settings.performanceMode,
                        drawerContent = {
                            SideDrawerContent(
                                data = data,
                                current = screen,
                                activeSessions = activeSessions,
                                browserAccountId = browserAccountId,
                                onNavigate = { to ->
                                    scope.launch { drawerState.close() }
                                    navigate(to)
                                },
                                onOpenLocalRoom = { id ->
                                    scope.launch { drawerState.close() }
                                    pendingChatRoomId = id
                                    navigate(Screen.CHATROOMS)
                                },
                                onOpenHostedRoom = { id ->
                                    scope.launch { drawerState.close() }
                                    pendingHostedRoomId = id
                                    navigate(Screen.CHATROOMS)
                                },
                                onOpenAccount = { openAccount(it) },
                                onAddAccount = {
                                    scope.launch { drawerState.close() }
                                    showAddAccount = true
                                },
                                onGuide = {
                                    scope.launch { drawerState.close() }
                                    showGuide = true
                                },
                                onImportProxies = {
                                    scope.launch { drawerState.close() }
                                    showImportProxies = true
                                }
                            )
                        }
                    ) {
                    if (screen == Screen.BROWSER) {
                    val account = data.accounts.firstOrNull { it.id == browserAccountId }
                    if (account == null) {
                        screen = Screen.ACCOUNTS
                    } else {
                        key(account.id) {
                        BrowserScreen(
                            account = account,
                            performanceMode = data.settings.performanceMode,
                            onBack = { handleBack() },
                            onOpenDrawer = { scope.launch { drawerState.open() } },
                            onStopSession = {
                                BrowserWebViewCache.destroy(account.id)
                                clearProxyOverrideQuietly()
                                activeSessions = activeSessions - account.id
                                handleBack()
                            }
                        )
                        }
                    }
                    } else {
                    // v3.29: شاشة محادثة كتيليجرام — لا شريط علوي عام ولا تبويبات سفلية
                    val chatFullScreen = inConversation && screen in listOf(Screen.CHATROOMS, Screen.HOSTED)
                    Scaffold(
                        topBar = {
                            if (!chatFullScreen) {
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconActionButton("☰", onClick = { scope.launch { drawerState.open() } })
                                HGap(8)
                                Text("منظومة الإنتاجية", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                            }
                        },
                        bottomBar = {
                            if (!chatFullScreen) NavigationBar {
                                val items = listOf(
                                    Triple(Screen.DASHBOARD, "🏠", "اللوحة"),
                                    Triple(Screen.CHATROOMS, "💬", "الغرف"),
                                    Triple(Screen.BOTFATHER, "👑", "BotFather"),
                                    Triple(Screen.ACCOUNTS, "👤", "الحسابات"),
                                    Triple(Screen.MORE, "☰", "المزيد")
                                )
                                items.forEach { (s, icon, label) ->
                                    NavigationBarItem(
                                        selected = screen == s ||
                                            (s == Screen.MORE && screen in listOf(Screen.BOT, Screen.ROOMS, Screen.TASKS, Screen.RELAY, Screen.TELEGRAM, Screen.TEMPLATES, Screen.RESULTS, Screen.MEDIA, Screen.SETTINGS, Screen.ENGINE, Screen.HOSTED, Screen.TGBRIDGE, Screen.BOTS, Screen.READYTEMPLATES, Screen.READINESS, Screen.MEMORY, Screen.SCHEDULE, Screen.SEARCH, Screen.INBOX, Screen.QUALITY, Screen.JOBS, Screen.STUDIO, Screen.MCP, Screen.MCPWIZARD, Screen.DIAGNOSTICS, Screen.SUPPORT, Screen.TEAM)),
                                        onClick = { navigate(s) },
                                        icon = { Text(icon, fontSize = 19.sp) },
                                        label = { Text(label, fontSize = 12.sp) }
                                    )
                                }
                            }
                        }
                    ) { padding ->
                        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
                        // v3.32: شريط إيقاف المنظومة مع زر استئناف، والمحلي شغال
                        if (EnginePauseStore.hubPaused) {
                            EnginePauseBanner(
                                url = data.settings.hostedUrl,
                                token = { SecureStore.secret(ctx, "hosted-admin") },
                                showNotice = { notice = it },
                                goHosted = { navigate(Screen.HOSTED) }
                            )
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when (screen) {
                                Screen.DASHBOARD -> DashboardScreen(
                                    data = data,
                                    update = { update(it) },
                                    go = { navigate(it) },
                                    openAccount = { openAccount(it) },
                                    openRoom = { id -> pendingChatRoomId = id; navigate(Screen.CHATROOMS) },
                                    showNotice = { notice = it }
                                )
                                Screen.CHATROOMS -> ChatRoomsScreen(
                                    data = data,
                                    update = { update(it) },
                                    openAccount = { openAccount(it) },
                                    showNotice = { notice = it },
                                    goHosted = { navigate(Screen.HOSTED) },
                                    go = { navigate(it) },
                                    initialRoomId = pendingChatRoomId,
                                    consumeInitialRoom = { pendingChatRoomId = null },
                                    initialHostedRoomId = pendingHostedRoomId,
                                    consumeInitialHostedRoom = { pendingHostedRoomId = null },
                                    initialSearch = pendingRoomSearch,
                                    consumeInitialSearch = { pendingRoomSearch = "" },
                                    initialMsgId = pendingMsgId,
                                    consumeInitialMsg = { pendingMsgId = "" },
                                    onConversationOpenChange = { inConversation = it }
                                )
                                Screen.TEAM -> TeamEmployeesScreen(
                                    data = data,
                                    openAccount = { openAccount(it) },
                                    showNotice = { notice = it },
                                    goCreateBot = { navigate(Screen.BOTFATHER) },
                                    goBotSettings = { navigate(Screen.BOTS) }
                                )
                                Screen.BOTFATHER -> AbdBotFatherScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it },
                                    goBots = { navigate(Screen.BOTS) },
                                    goRooms = { navigate(Screen.CHATROOMS) },
                                    goHosted = { navigate(Screen.HOSTED) },
                                    goBridge = { navigate(Screen.TGBRIDGE) }
                                )
                                Screen.READYTEMPLATES -> ReadyTemplatesScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it },
                                    goRooms = { navigate(Screen.CHATROOMS) }
                                )
                                Screen.MEMORY -> MemoryScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it }
                                )
                                Screen.SCHEDULE -> ScheduleScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it }
                                )
                                Screen.SEARCH -> HybridSearchScreen(
                                    data = data,
                                    openLocalRoom = { id, q ->
                                        pendingChatRoomId = id; pendingRoomSearch = q
                                        navigate(Screen.CHATROOMS)
                                    },
                                    openHostedRoom = { id, q ->
                                        pendingHostedRoomId = id; pendingRoomSearch = q
                                        navigate(Screen.CHATROOMS)
                                    },
                                    go = { navigate(it) }
                                )
                                Screen.INBOX -> UnifiedInboxScreen(
                                    data = data,
                                    update = { update(it) },
                                    openLocalRoom = { id, q ->
                                        pendingChatRoomId = id; pendingRoomSearch = q
                                        navigate(Screen.CHATROOMS)
                                    },
                                    openHostedRoom = { id, q ->
                                        pendingHostedRoomId = id; pendingRoomSearch = q
                                        navigate(Screen.CHATROOMS)
                                    },
                                    go = { navigate(it) }
                                )
                                Screen.QUALITY -> BotQualityScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it }
                                )
                                Screen.JOBS -> JobsBoardScreen(
                                    data = data,
                                    update = { update(it) },
                                    go = { navigate(it) },
                                    showNotice = { notice = it }
                                )
                                Screen.STUDIO -> StudioScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it },
                                    go = { navigate(it) }
                                )
                                Screen.MCP -> McpScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it },
                                    go = { navigate(it) }
                                )
                                Screen.MCPWIZARD -> McpWizardScreen(
                                    data = data,
                                    update = { update(it) },
                                    go = { navigate(it) },
                                    showNotice = { notice = it }
                                )
                                Screen.SUPPORT -> SupportEngineScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it }
                                )
                                Screen.DIAGNOSTICS -> DiagnosticsScreen(
                                    data = data,
                                    update = { update(it) },
                                    go = { navigate(it) },
                                    showNotice = { notice = it }
                                )
                                Screen.READINESS -> ReadinessScreen(
                                    data = data,
                                    update = { update(it) },
                                    go = { navigate(it) },
                                    showNotice = { notice = it }
                                )
                                Screen.BOTS -> BotsScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it }
                                )
                                Screen.ENGINE -> EngineScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it },
                                    goHosted = { navigate(Screen.HOSTED) }
                                )
                                Screen.HOSTED -> HostedScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it },
                                    onConversationOpenChange = { inConversation = it }
                                )
                                Screen.BOT -> BotScreen(
                                    data = data,
                                    update = { update(it) },
                                    openAccount = { openAccount(it) },
                                    goRelay = { navigate(Screen.RELAY) }
                                )
                                Screen.RELAY -> RelayScreen(
                                    data = data,
                                    update = { update(it) },
                                    openAccount = { openAccount(it) },
                                    showNotice = { notice = it },
                                    pendingShare = pendingShare,
                                    consumeShare = consumeShare
                                )
                                Screen.TGBRIDGE -> TelegramBridgeScreen(
                                    data = data,
                                    showNotice = { notice = it },
                                    goHosted = { navigate(Screen.HOSTED) }
                                )
                                Screen.TELEGRAM -> TelegramScreen(
                                    data = data,
                                    update = { update(it) },
                                    showNotice = { notice = it }
                                )
                                Screen.ACCOUNTS -> AccountsScreen(
                                    data = data,
                                    update = { update(it) },
                                    activeSessions = activeSessions,
                                    onStopSession = { activeSessions = activeSessions - it },
                                    openAccount = { openAccount(it) },
                                    showNotice = { notice = it },
                                    onImportProxies = { showImportProxies = true }
                                )
                                Screen.TASKS -> TasksScreen(data = data, update = { update(it) })
                                Screen.ROOMS -> RoomsScreen(
                                    data = data,
                                    update = { update(it) },
                                    openAccount = { openAccount(it) }
                                )
                                Screen.MORE -> MoreScreen(go = { navigate(it) })
                                Screen.TEMPLATES -> TemplatesScreen(data = data, update = { update(it) })
                                Screen.RESULTS -> ResultsScreen(data = data, update = { update(it) })
                                Screen.MEDIA -> MediaScreen()
                                Screen.SETTINGS -> SettingsScreen(
                                    data = data,
                                    update = { update(it) },
                                    replaceAll = { update(it) }
                                )
                                Screen.BROWSER -> {}
                            }
                        }
                        }
                    }
                    }
                    }
                }
                if (showGuide) {
                    GuideDialog(onDismiss = { showGuide = false })
                }
                if (showImportProxies) {
                    ImportProxiesDialog(
                        data = data,
                        update = { update(it) },
                        showNotice = { notice = it },
                        onDismiss = { showImportProxies = false }
                    )
                }
                if (showAddAccount) {
                    AccountFormDialog(
                        initial = null,
                        proxies = data.proxies,
                        onDismiss = { showAddAccount = false },
                        onSave = { saved, proxyPass ->
                            if (proxyPass.isNotBlank()) {
                                SecureStore.saveSecret(ctx, "proxy:${saved.id}", proxyPass)
                            }
                            update(data.copy(accounts = data.accounts + saved))
                            showAddAccount = false
                            notice = "أُضيف حساب ${saved.name}. افتحه من القائمة الجانبية وسجّل الدخول بنفسك داخل جلسته المعزولة."
                        }
                    )
                }
                if (notice != null) {
                    AlertDialog(
                        onDismissRequest = { notice = null },
                        title = { Text("تنبيه") },
                        text = { Text(notice ?: "") },
                        confirmButton = { Button(onClick = { notice = null }) { Text("حسنًا") } }
                    )
                }
            }
        }
    }
}

@Composable
private fun LockScreen(pinHash: String, onUnlock: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("منظومة الإنتاجية", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Gap(8)
        Text("أدخل رمز PIN لفتح التطبيق")
        Gap(16)
        OutlinedTextField(
            value = pin,
            onValueChange = { pin = it.filter { c -> c.isDigit() }.take(8) },
            label = { Text("PIN") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (error.isNotEmpty()) {
            Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }
        Gap(16)
        Button(
            onClick = {
                if (sha256(pin) == pinHash) onUnlock() else error = "رمز غير صحيح"
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("فتح") }
    }
}

@Composable
private fun MoreScreen(go: (Screen) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item { SectionTitle("المزيد") }
        val entries = listOf(
            Screen.TEAM to ("فريق الموظفين والمهام 👥" to "موظفون بهوية وذاكرة ومهارات، مهام مرقمة وطابور ودفعات ومكتبة نتائج ولقطات — بوت API تلقائي وحساب Muse يدوي"),
            Screen.BOTFATHER to ("BotFather عبد 👑" to "نظامك المستقل: أنشئ بوتاتك وأصدر توكناتها وأدرها بأوامر /newbot و/mybots دون أي حساب خارجي"),
            Screen.READYTEMPLATES to ("القوالب الجاهزة 🧩" to "فرق بوتات وبوتات وغرف ورسائل اختبار بضغطة واحدة، وقوالبك الخاصة بلا أسرار"),
            Screen.READINESS to ("جاهزية المنظومة ✅" to "فحص فعلي للحسابات والمفاتيح والنماذج والمحرك والجسر والميكروفون، مع زر إصلاح لكل نقص"),
            Screen.MEMORY to ("ماذا يتذكر عني؟ 🧠" to "حقائق وتفضيلات وقرارات وقواعد وافقت عليها، تصل بوتات API مختصرة بحسب الغرفة"),
            Screen.SCHEDULE to ("الجدولة والموافقات 🕐" to "رسائل ومهام فريق مجدولة وقوالب سير عمل، ونقطة موافقة قبل أي إرسال"),
            Screen.INBOX to ("صندوق الوارد الموحد 📥" to "ما يحتاجك الآن: موافقات وأسئلة ومهام وأخطاء وغير مقروء مرتبًا بالأهمية"),
            Screen.SEARCH to ("بحث هجين 🔎" to "بحث بالكلمات والمعنى التقريبي في الرسائل والملفات والذاكرة، محليًا في هاتفك"),
            Screen.QUALITY to ("جودة وتكلفة البوتات 📊" to "زمن وتكلفة تقديرية وأخطاء وتقييمك واختبار ثابت لكل بوت ونموذج"),
            Screen.JOBS to ("لوحة المهام الموحدة 🧾" to "كل عمل في مكان واحد: انتظار ويعمل واكتمل وفشل وتنزيل جاهز وموافقة، مع مصدره وإعادة محاولة"),
            Screen.STUDIO to ("استوديو محتوى Arab AI Lab 🎬" to "شخصيات وأصوات وأساليب وقوالب ريلز وقصص ومنشورات، مسودات بمراجعتك وموافقتك بلا نشر تلقائي"),
            Screen.MCP to ("MCP آمن خاص بنا 🔌" to "توكنات MCP مستقلة بقراءة فقط افتراضيًا، وموافقتك قبل أي كتابة، وسجل تدقيق"),
            Screen.MCPWIZARD to ("معالج ربط MCP 🧭" to "بضغطة واحدة: مفتاح عامل ومزامنة واختبار فعلي وإعداد ربط جاهز"),
            Screen.DIAGNOSTICS to ("تشخيص صحة المحرك 🩺" to "المحرك والغرف وMCP والحصة والتجدد، ولوحة مفاتيح العمال وخزنتها"),
            Screen.SUPPORT to ("محرك الدعم 🛟" to "مرآة Turso وملفات R2 وقراءة احتياطية وطابور رسائل عند استنفاد الحصة"),
            Screen.BOTS to ("بوتات النماذج" to "ضبط مزودي النماذج ومفاتيح API وWebhook لكل بوت"),
            Screen.ENGINE to ("لوحة محرك البوتات" to "حماية حلقات، Bot API محلي، سجل المحرك وإيقاف الكل"),
            Screen.HOSTED to ("المحرك المستضاف" to "نفس المحرك على Cloudflare: غرف لا تنام وBot API عبر الإنترنت"),
            Screen.TGBRIDGE to ("جسر تيليجرام ↔ الغرف" to "مجموعة تيليجرام باب لغرفة المحرك: ترحيل باتجاهين وبوتات النماذج ترد من تيليجرام"),
            Screen.BOT to ("البوت المنسق" to "أوامر محلية تربط حسابات Muse بسلسلة تراسل"),
            Screen.ROOMS to ("غرف العمل القديمة" to "غرف أدوار وقائمة إرسال يدوية لحسابات Muse"),
            Screen.RELAY to ("التراسل والتفاعل" to "ناقل رسائل بين الحسابات وحزم سياق وخط زمني للفريق"),
            Screen.TELEGRAM to ("بوت التحكم بتيليجرام" to "بوتك الرسمي غرفة تحكم داخل الهاتف: أوامر وتنبيهات وأزرار"),
            Screen.TASKS to ("المهام والمهمات" to "أولويات ومواعيد وقوائم تحقق واعتماديات"),
            Screen.TEMPLATES to ("مكتبة قوالب الأوامر" to "قوالب عربية جاهزة وقابلة للتعديل مع متغيرات"),
            Screen.RESULTS to ("صندوق النتائج" to "لصق النتائج وتقييمها ومقارنتها وتصديرها"),
            Screen.MEDIA to ("الوسائط والتنزيلات" to "ملفات نُزّلت من داخل حساباتك"),
            Screen.SETTINGS to ("الإعدادات والأمان" to "المظهر، القفل، النسخ الاحتياطي، والحدود الصادقة")
        )
        items(entries) { (screen, pair) ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).clickable { go(screen) }
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(pair.first, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(pair.second, fontSize = 14.sp)
                }
            }
        }
    }
}

// ---------- لوحة القيادة ----------

@Composable
private fun DashboardScreen(data: AppData, update: (AppData) -> Unit, go: (Screen) -> Unit, openAccount: (Account) -> Unit, openRoom: (String) -> Unit = {}, showNotice: (String) -> Unit = {}) {
    var query by remember { mutableStateOf("") }
    val today = todayStr()
    val todayTasks = data.tasks.filter { it.due == today && it.status != "منجزة" }
    val overdue = data.tasks.filter { it.due.isNotEmpty() && it.due < today && it.status != "منجزة" }
    val doneCount = data.tasks.count { it.status == "منجزة" }
    val completion = if (data.tasks.isEmpty()) 0 else doneCount * 100 / data.tasks.size
    val nextQueue = data.queue.filter { it.status == "بانتظار الإرسال" }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            Text("منظومة الإنتاجية", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("Muse Productivity Hub v3.28 — محرك دعم بمرآة Turso وملفات R2، والإرسال داخل حسابات Muse بيدك دائمًا", fontSize = 14.sp)
            Gap(12)
            Row(modifier = Modifier.fillMaxWidth()) {
                StatCard("حسابات", data.accounts.size.toString(), Modifier.weight(1f))
                StatCard("مهام اليوم", todayTasks.size.toString(), Modifier.weight(1f))
                StatCard("متأخرة", overdue.size.toString(), Modifier.weight(1f))
                StatCard("إنجاز", "$completion%", Modifier.weight(1f))
            }
            if (data.tasks.isNotEmpty()) {
                LinearProgressIndicator(
                    progress = completion / 100f,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                )
            }
            if (data.settings.dailySummaryEnabled) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("🌅 ملخص اليوم", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(dailySummaryText(data), fontSize = 14.sp)
                        Text(
                            if (data.settings.backgroundEnabled) "🌙 العمل في الخلفية مفعّل — الجسر والإشعارات يعملان والشاشة مغلقة."
                            else "🌙 العمل في الخلفية متوقف — فعّله من الإعدادات ليرد الفريق والشاشة مغلقة.",
                            fontSize = 13.sp
                        )
                    }
                }
            }
            val waitingCount = data.messages.count { it.status == "waiting" }
            val queuedCount = data.messages.count { it.status in listOf("queued", "copied", "opened") }
            val stuckCount = data.stuckMessages().size
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).clickable { go(Screen.RELAY) },
                colors = CardDefaults.cardColors(
                    containerColor = if (stuckCount > 0) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("🔗 تفاعل الحسابات — محرك التراسل", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        "بانتظار اعتمادك: $queuedCount • بانتظار نتيجة: $waitingCount • متعثرة: $stuckCount",
                        fontSize = 14.sp
                    )
                    val nextMsg = data.nextRelayMessage()
                    Text(
                        if (nextMsg == null) "لا خطوة معلقة — ابدأ من البوت المنسق."
                        else "التالي: ${nextMsg.kind} ← ${data.accountName(nextMsg.toAccountId)} (${nextMsg.toRole}) — ${relayStatusAr(nextMsg.status)}",
                        fontSize = 14.sp
                    )
                }
            }
            VoiceCommanderButton(
                data = data, update = update, go = go,
                openAccount = openAccount, openRoom = openRoom, showNotice = showNotice
            )
            OutlinedButton(
                onClick = { go(Screen.READINESS) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) { Text("✅ جاهزية المنظومة — افحص ما ينقصك وأصلحه") }
            Button(
                onClick = { go(Screen.TEAM) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) { Text("👥 فريق الموظفين والمهام — مهام مرقمة وطابور ومكتبة نتائج") }
            Button(
                onClick = { go(Screen.BOTFATHER) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) { Text("👑 BotFather عبد — أنشئ بوتاتك وتوكناتك بنظامك المستقل") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { go(Screen.MEMORY) }, modifier = Modifier.weight(1f)) { Text("🧠 ماذا يتذكر عني؟") }
                OutlinedButton(onClick = { go(Screen.SCHEDULE) }, modifier = Modifier.weight(1f)) {
                    Text("🕐 الجدولة" + if (data.pendingApprovals.isNotEmpty()) " (⏳${data.pendingApprovals.size})" else "")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { go(Screen.INBOX) }, modifier = Modifier.weight(1f)) { Text("📥 صندوق الوارد") }
                OutlinedButton(onClick = { go(Screen.SEARCH) }, modifier = Modifier.weight(1f)) { Text("🔎 بحث هجين") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { go(Screen.JOBS) }, modifier = Modifier.weight(1f)) {
                    val jc = jobCounts(data)
                    Text("🧾 المهام" + if ((jc["approval"] ?: 0) + (jc["failed"] ?: 0) > 0)
                        " (🖐${jc["approval"] ?: 0} ⚠️${jc["failed"] ?: 0})" else "")
                }
                OutlinedButton(onClick = { go(Screen.STUDIO) }, modifier = Modifier.weight(1f)) {
                    Text("🎬 الاستوديو")
                }
                OutlinedButton(onClick = { go(Screen.MCP) }, modifier = Modifier.weight(1f)) {
                    Text("🔌 MCP")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { go(Screen.MCPWIZARD) }, modifier = Modifier.weight(1f)) {
                    Text("🧭 اربط MCP بضغطة")
                }
                OutlinedButton(onClick = { go(Screen.DIAGNOSTICS) }, modifier = Modifier.weight(1f)) {
                    Text("🩺 تشخيص المحرك")
                }
            }
            Button(
                onClick = { go(Screen.SUPPORT) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) { Text("🛟 محرك الدعم — مرآة Turso وملفات R2 وقراءة احتياطية") }
            OutlinedButton(
                onClick = { go(Screen.QUALITY) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) { Text("📊 جودة وتكلفة البوتات — قياس واختبار ثابت") }
            OutlinedButton(
                onClick = { go(Screen.READYTEMPLATES) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) { Text("🧩 القوالب الجاهزة — فريق كامل بضغطة واحدة") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { go(Screen.BOT) }, modifier = Modifier.weight(1f)) { Text("🤖 البوت المنسق") }
                OutlinedButton(onClick = { go(Screen.RELAY) }, modifier = Modifier.weight(1f)) { Text("🔗 التراسل") }
            }
            Gap(8)
            Field("بحث شامل: حساب، بوت، غرفة، رسالة، مهمة، قالب، نتيجة", query, { query = it })
        }

        if (query.isNotBlank()) {
            val q = query.trim()
            val foundAccounts = data.accounts.filter { it.name.contains(q, true) || it.emailLabel.contains(q, true) || it.group.contains(q, true) }
            val foundTasks = data.tasks.filter { it.title.contains(q, true) || it.goal.contains(q, true) }
            val foundTemplates = data.templates.filter { it.title.contains(q, true) || it.body.contains(q, true) }
            val foundResults = data.results.filter { it.title.contains(q, true) || it.body.contains(q, true) || it.tags.contains(q, true) }
            val foundBots = data.bots.filter { it.name.contains(q, true) || it.username.contains(q, true) || it.role.contains(q, true) }
            val foundRooms = data.chatRooms.filter { it.name.contains(q, true) || it.topic.contains(q, true) }
            val foundMsgs = data.chatMsgs.filter { it.text.contains(q, true) }.takeLast(20).reversed()
            item { SectionTitle("نتائج البحث") }
            if (foundAccounts.isEmpty() && foundTasks.isEmpty() && foundTemplates.isEmpty() && foundResults.isEmpty() && foundBots.isEmpty() && foundRooms.isEmpty() && foundMsgs.isEmpty()) {
                item { EmptyHint("لا نتائج مطابقة لـ «$q»") }
            }
            items(foundAccounts) { a ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { openAccount(a) }) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ColorDot(a.colorHex); HGap()
                        Column {
                            Text("حساب: ${a.name}", fontWeight = FontWeight.Bold)
                            Text("${a.role} • ${a.group} • اضغط للفتح", fontSize = 13.sp)
                        }
                    }
                }
            }
            items(foundBots) { b ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { go(Screen.BOTFATHER) }) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("بوت: ${b.icon} ${b.name} @${b.username}", fontWeight = FontWeight.Bold)
                        Text("${b.role} • ${b.kind}", fontSize = 13.sp)
                    }
                }
            }
            items(foundRooms) { r ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { openRoom(r.id) }) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("غرفة: 💬 ${r.name}", fontWeight = FontWeight.Bold)
                        Text("${r.mode} • اضغط لفتح المحادثة", fontSize = 13.sp)
                    }
                }
            }
            items(foundMsgs) { m ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { openRoom(m.roomId) }) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("رسالة من ${m.fromName}", fontWeight = FontWeight.Bold)
                        Text(m.text.take(140), fontSize = 13.sp)
                    }
                }
            }
            items(foundTasks) { t ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { go(Screen.TASKS) }) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("مهمة: ${t.title}", fontWeight = FontWeight.Bold)
                        Text("${t.status} • أولوية ${t.priority}", fontSize = 13.sp)
                    }
                }
            }
            items(foundTemplates) { t ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { go(Screen.TEMPLATES) }) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("قالب: ${t.title}", fontWeight = FontWeight.Bold)
                        Text(t.category, fontSize = 13.sp)
                    }
                }
            }
            items(foundResults) { r ->
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { go(Screen.RESULTS) }) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("نتيجة: ${r.title}", fontWeight = FontWeight.Bold)
                        Text(r.tags, fontSize = 13.sp)
                    }
                }
            }
        }

        item { SectionTitle("قائمة الإرسال التالية") }
        if (nextQueue.isEmpty()) {
            item { EmptyHint("لا أوامر بانتظار الإرسال. أنشئ غرفة عمل وولّد قائمة إرسال من تبويب «الغرف».") }
        } else {
            items(nextQueue.take(5)) { q ->
                val account = data.accounts.firstOrNull { it.id == q.accountId }
                val room = data.rooms.firstOrNull { it.id == q.roomId }
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { go(Screen.ROOMS) }) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("${account?.name ?: "حساب محذوف"} — ${q.role}", fontWeight = FontWeight.Bold)
                        Text("غرفة: ${room?.name ?: "—"} • اضغط لمتابعة الإرسال اليدوي", fontSize = 13.sp)
                    }
                }
            }
        }

        item { SectionTitle("عبء كل حساب") }
        if (data.accounts.isEmpty()) {
            item {
                EmptyHint("لا حسابات بعد. أضف أول حساب من تبويب «الحسابات»: الاسم والدور فقط، وسجّل الدخول بنفسك داخل جلسته المعزولة. التطبيق لا يطلب كلمة مرور أبدًا.")
                Button(onClick = { go(Screen.ACCOUNTS) }, modifier = Modifier.fillMaxWidth()) { Text("إضافة حساب") }
            }
        } else {
            items(data.accounts) { a ->
                val open = data.tasks.count { it.accountId == a.id && it.status != "منجزة" }
                val waiting = data.queue.count { it.accountId == a.id && it.status == "بانتظار الإرسال" }
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ColorDot(a.colorHex); HGap()
                        Column(modifier = Modifier.weight(1f)) {
                            Text(a.name, fontWeight = FontWeight.Bold)
                            Text("${a.role} • مهام مفتوحة: $open • أوامر بانتظار الإرسال: $waiting", fontSize = 13.sp)
                        }
                        OutlinedButton(onClick = { openAccount(a) }) { Text("فتح") }
                    }
                }
            }
        }

        if (overdue.isNotEmpty()) {
            item { SectionTitle("مهام متأخرة") }
            items(overdue) { t ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { go(Screen.TASKS) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(t.title, fontWeight = FontWeight.Bold)
                        Text("الموعد: ${t.due} • ${t.status}", fontSize = 13.sp)
                    }
                }
            }
        }
        item { Gap(24) }
    }
}

// ---------- الحسابات ----------

@Composable
private fun AccountsScreen(
    data: AppData,
    update: (AppData) -> Unit,
    activeSessions: Set<String>,
    onStopSession: (String) -> Unit,
    openAccount: (Account) -> Unit,
    showNotice: (String) -> Unit,
    onImportProxies: () -> Unit = {}
) {
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf<Account?>(null) }
    var showForm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Account?>(null) }
    val supported = remember { multiProfileSupported() }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            SectionTitle("الحسابات المعزولة")
            if (supported) {
                Text(
                    "جهازك يدعم جلسات WebView معزولة (MULTI_PROFILE): لكل حساب كوكيز وتخزين مستقلان.",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                ) {
                    Text(
                        "تنبيه صادق: WebView في جهازك لا يدعم عزل البروفايلات (MULTI_PROFILE)، لذا ستتشارك الحسابات جلسة واحدة وقد يطرد تسجيل دخول حسابٍ حسابًا آخر. حدّث Android System WebView ثم أعد المحاولة.",
                        modifier = Modifier.padding(12.dp),
                        fontSize = 14.sp
                    )
                }
            }
            Text(
                "الجلسات النشطة الآن: ${activeSessions.size} من ${data.settings.maxActiveSessions} — WebView واحد حي في كل مرة لتوفير الذاكرة.",
                fontSize = 14.sp
            )
            Gap(8)
            Button(
                onClick = { editing = null; showForm = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text("＋ إضافة حساب") }
            Gap(6)
            OutlinedButton(
                onClick = onImportProxies,
                modifier = Modifier.fillMaxWidth()
            ) { Text("🌐 استيراد بروكسيات دفعة واحدة TXT") }
            Gap(8)
        }
        if (data.accounts.isEmpty()) {
            item {
                EmptyHint("لا حسابات بعد. أضف حسابًا بالاسم والدور والمجموعة، ثم افتحه وسجّل الدخول بنفسك داخل muse.ai. لن يطلب التطبيق كلمة مرورك أو أي كود.")
            }
        }
        items(data.accounts) { a ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ColorDot(a.colorHex, 22); HGap()
                        Column(modifier = Modifier.weight(1f)) {
                            Text(a.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(
                                listOf(a.emailLabel, a.role, a.group, a.status).filter { it.isNotBlank() }.joinToString(" • "),
                                fontSize = 13.sp
                            )
                            Text("آخر فتح: ${fmtDate(a.lastOpened)}" + if (a.id in activeSessions) " • جلسة نشطة" else "", fontSize = 13.sp)
                            Text(accountProxyStatus(a), fontSize = 13.sp)
                        }
                    }
                    if (a.notes.isNotBlank()) Text(a.notes, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
                    Gap(8)
                    SmallButtons(
                        "فتح الحساب" to { openAccount(a) },
                        "تعديل" to { editing = a; showForm = true },
                        "إيقاف الجلسة" to { onStopSession(a.id); Toast.makeText(ctx, "أُوقفت جلسة ${a.name} في هذه الجلسة", Toast.LENGTH_SHORT).show() },
                        "حذف" to { deleting = a }
                    )
                }
            }
        }
        item { Gap(24) }
    }

    if (showForm) {
        AccountFormDialog(
            initial = editing,
            proxies = data.proxies,
            onDismiss = { showForm = false },
            onSave = { saved, proxyPass ->
                SecureStore.saveSecret(ctx, "proxy:${saved.id}", proxyPass)
                val list = if (editing == null) data.accounts + saved
                else data.accounts.map { if (it.id == saved.id) saved else it }
                update(data.copy(accounts = list))
                showForm = false
            }
        )
    }

    if (deleting != null) {
        val target = deleting!!
        ConfirmDialog(
            title = "حذف حساب ${target.name}؟",
            text = "سيُحذف من قائمتك. إن دعم الجهاز عزل البروفايلات سنحاول حذف بيانات جلسته أيضًا؛ قد يتطلب ذلك إعادة تشغيل التطبيق أولًا إن كانت الجلسة محمّلة في الذاكرة.",
            confirmLabel = "حذف",
            onDismiss = { deleting = null },
            onConfirm = {
                var msg = "حُذف الحساب من القائمة."
                if (supported && target.id !in activeSessions) {
                    msg = try {
                        val deleted = ProfileStore.getInstance().deleteProfile("acct-" + target.id)
                        if (deleted) "حُذف الحساب وبيانات جلسته المعزولة."
                        else "حُذف الحساب من القائمة؛ لم توجد بيانات جلسة لحذفها."
                    } catch (e: Exception) {
                        "حُذف الحساب من القائمة، لكن تعذر حذف بيانات الجلسة الآن (${e.message}). أعد تشغيل التطبيق ثم احذف حسابًا بنفس الاسم إن أردت مسحها."
                    }
                } else if (target.id in activeSessions) {
                    msg = "حُذف الحساب من القائمة. جلسته كانت نشطة، فلم تُمسح بياناتها؛ أعد تشغيل التطبيق لمسحها لاحقًا إن لزم."
                }
                onStopSession(target.id)
                SecureStore.saveSecret(ctx, "proxy:${target.id}", "")
                update(data.copy(
                    accounts = data.accounts.filter { it.id != target.id },
                    queue = data.queue.filter { it.accountId != target.id }
                ))
                deleting = null
                showNotice(msg)
            }
        )
    }
}

@Composable
private fun AccountFormDialog(
    initial: Account?,
    proxies: List<ProxyEntry> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (Account, String) -> Unit
) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var email by remember { mutableStateOf(initial?.emailLabel ?: "") }
    var role by remember { mutableStateOf(initial?.role ?: "منفذ") }
    var group by remember { mutableStateOf(initial?.group ?: "عام") }
    var color by remember { mutableStateOf(initial?.colorHex ?: ACCOUNT_COLORS[0]) }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    var status by remember { mutableStateOf(initial?.status ?: "جاهز") }
    var proxyEnabled by remember { mutableStateOf(initial?.proxyEnabled ?: false) }
    var proxyType by remember { mutableStateOf(initial?.proxyType ?: "http") }
    var proxyHost by remember { mutableStateOf(initial?.proxyHost ?: "") }
    var proxyPort by remember { mutableStateOf(if ((initial?.proxyPort ?: 0) > 0) initial!!.proxyPort.toString() else "") }
    var proxyUser by remember { mutableStateOf(initial?.proxyUser ?: "") }
    var proxyPass by remember {
        mutableStateOf(if (initial != null) SecureStore.secret(ctx, "proxy:${initial.id}") else "")
    }
    val portNum = proxyPort.toIntOrNull() ?: 0
    val proxyValid = !proxyEnabled || (proxyHost.isNotBlank() && portNum in 1..65535)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "حساب جديد" else "تعديل حساب") },
        text = {
            LazyColumn {
                item {
                    Field("اسم الحساب *", name, { name = it })
                    Field("البريد (تسمية فقط، اختياري)", email, { email = it })
                    Text("الدور", fontWeight = FontWeight.Bold)
                    ChipRow(ROLES, role) { role = it }
                    Field("المجموعة", group, { group = it })
                    Text("اللون", fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ACCOUNT_COLORS.forEach { hex ->
                            Box(
                                modifier = Modifier
                                    .background(parseColor(hex), shape = androidx.compose.foundation.shape.CircleShape)
                                    .clickable { color = hex }
                                    .padding(if (hex == color) 4.dp else 0.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .background(parseColor(hex), shape = androidx.compose.foundation.shape.CircleShape)
                                        .padding(11.dp)
                                )
                            }
                        }
                    }
                    Text("الحالة", fontWeight = FontWeight.Bold)
                    ChipRow(ACCOUNT_STATUSES, status) { status = it }
                    Field("ملاحظات", notes, { notes = it }, singleLine = false, minLines = 2)
                    Gap(6)
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("استخدم بروكسي لهذا الحساب", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                if (proxyEnabled) "يفتح الحساب عبر البروكسي، وإن فشل لن يفتح مباشرة بصمت"
                                else "اتصال مباشر بعنوان IP جهازك",
                                fontSize = 12.sp
                            )
                        }
                        Switch(checked = proxyEnabled, onCheckedChange = { proxyEnabled = it })
                    }
                    if (proxyEnabled) {
                        if (proxies.isNotEmpty()) {
                            Text("اختر من بروكسياتك المحفوظة", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            ChipRow(
                                proxies.map { "${it.host}:${it.port}" },
                                "$proxyHost:$proxyPort"
                            ) { label ->
                                val entry = proxies.firstOrNull { "${it.host}:${it.port}" == label }
                                if (entry != null) {
                                    proxyType = entry.type
                                    proxyHost = entry.host
                                    proxyPort = entry.port.toString()
                                    proxyUser = entry.user
                                    proxyPass = SecureStore.secret(ctx, "proxyentry:${entry.id}")
                                }
                            }
                        }
                        Text("نوع البروكسي", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        ChipRow(listOf("http", "socks5"), proxyType) { proxyType = it }
                        Field("مضيف البروكسي *", proxyHost, { proxyHost = it.trim() })
                        Field("المنفذ *", proxyPort, { proxyPort = it.filter { c -> c.isDigit() }.take(5) })
                        Field("اسم مستخدم البروكسي (اختياري)", proxyUser, { proxyUser = it })
                        OutlinedTextField(
                            value = proxyPass,
                            onValueChange = { proxyPass = it },
                            label = { Text("كلمة مرور البروكسي (اختيارية، مشفرة في هاتفك)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        )
                        if (!proxyValid) {
                            Text(
                                "أدخل مضيفًا ومنفذًا صحيحًا (1–65535) أو أطفئ البروكسي.",
                                color = MaterialTheme.colorScheme.error, fontSize = 13.sp
                            )
                        }
                        if (!proxyOverrideSupported()) {
                            Text(
                                "تنبيه: جهازك لا يدعم ضبط بروكسي WebView حاليًا — حدّث Android System WebView، وإلا سيظهر تنبيه عند فتح الحساب ولن يفتح مباشرة بصمت.",
                                color = MaterialTheme.colorScheme.error, fontSize = 13.sp
                            )
                        }
                    }
                    Text("لا تُدخل كلمة مرور Muse هنا أبدًا — تسجيل الدخول يتم داخل muse.ai فقط.", fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && proxyValid,
                onClick = {
                    onSave(
                        (initial ?: Account(id = newId(), name = name.trim())).copy(
                            name = name.trim(), emailLabel = email.trim(), role = role,
                            group = group.trim().ifBlank { "عام" }, colorHex = color,
                            notes = notes.trim(), status = status,
                            proxyEnabled = proxyEnabled, proxyType = proxyType,
                            proxyHost = proxyHost.trim(), proxyPort = portNum,
                            proxyUser = proxyUser.trim()
                        ),
                        if (proxyEnabled) proxyPass else ""
                    )
                }
            ) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

// ---------- المتصفح المعزول ----------

@Composable
private fun BrowserScreen(
    account: Account,
    performanceMode: Boolean = false,
    onBack: () -> Unit,
    onOpenDrawer: () -> Unit = {},
    onStopSession: () -> Unit
) {
    val ctx = LocalContext.current
    val supported = remember { multiProfileSupported() }
    var pageTitle by remember { mutableStateOf("muse.ai") }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var fileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    // ضبط الاتصال قبل أي تحميل: بروكسي الحساب أو إزالته للمباشر، بلا تسرب صامت
    var proxyPhase by remember { mutableStateOf("applying") } // applying/ready/failed
    var proxyError by remember { mutableStateOf("") }
    var directOverride by remember { mutableStateOf(false) }
    var proxyRetry by remember { mutableStateOf(0) }
    var authTried by remember { mutableStateOf(false) }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) wv.goBack() else onBack()
    }

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val cb = fileCallback
        fileCallback = null
        if (cb != null) {
            cb.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
        }
    }

    androidx.compose.runtime.LaunchedEffect(account.id, directOverride, proxyRetry) {
        proxyPhase = "applying"
        val effective = if (directOverride) account.copy(proxyEnabled = false) else account
        applyAccountProxy(effective) { ok, msg ->
            if (ok) {
                proxyPhase = "ready"
                // v3.15: لا إعادة تحميل عند العودة للحساب نفسه بنفس الاتصال
                val wv = webViewRef
                val key = proxyKeyOf(effective)
                if (wv != null && (wv.url.isNullOrBlank() || wv.url == "about:blank" ||
                        BrowserWebViewCache.proxyKeys[account.id] != key)
                ) {
                    BrowserWebViewCache.proxyKeys[account.id] = key
                    wv.loadUrl("https://muse.ai")
                }
            } else {
                proxyPhase = "failed"
                proxyError = msg
                loading = false
            }
        }
    }

    val statusLine = when {
        proxyPhase == "applying" -> "جارٍ ضبط الاتصال…"
        proxyPhase == "failed" -> "⚠️ البروكسي لم يُطبق — لم يُفتح الحساب مباشرة"
        directOverride -> "IP — اتصال مباشر (باختيارك بعد تعذر البروكسي)"
        account.proxyEnabled -> "🌐 بروكسي ${account.proxyHost}:${account.proxyPort} — عبر البروكسي"
        else -> "IP — اتصال مباشر"
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = onOpenDrawer) { Text("☰", fontSize = 15.sp) }
            HGap(6)
            ColorDot(account.colorHex, 20); HGap()
            Column(modifier = Modifier.weight(1f)) {
                Text(account.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(statusLine, fontSize = 12.sp)
                Text(
                    if (supported) "جلسة معزولة • $pageTitle" else "بلا عزل بروفايل على هذا الجهاز • $pageTitle",
                    fontSize = 12.sp
                )
            }
            OutlinedButton(onClick = onStopSession) { Text("إيقاف", fontSize = 13.sp) }
            HGap(6)
            Button(onClick = onBack) { Text("رجوع", fontSize = 13.sp) }
        }
        if (loading && proxyPhase != "failed") LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (loadError != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth().padding(10.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("تعذر تحميل الصفحة: $loadError", fontSize = 14.sp)
                    Text("تحقق من اتصالك ثم اضغط زر التحديث العائم ↻. إن ظهرت صفحة انتظار أو تحقق، أكملها بنفسك داخل الموقع.", fontSize = 13.sp)
                }
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                // v3.15: إعادة استعمال WebView الحساب الحي — العودة بلا إعادة تحميل
                val cached = BrowserWebViewCache.views[account.id]
                if (cached != null) {
                    (cached.parent as? ViewGroup)?.removeView(cached)
                    webViewRef = cached
                    cached.onResume()
                    return@AndroidView cached
                }
                val webView = WebView(context)
                webView.layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                if (supported) {
                    try {
                        ProfileStore.getInstance().getOrCreateProfile("acct-" + account.id)
                        WebViewCompat.setProfile(webView, "acct-" + account.id)
                    } catch (e: Exception) {
                        Toast.makeText(context, "تعذر إنشاء بروفايل معزول: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
                webView.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mediaPlaybackRequiresUserGesture = false
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    builtInZoomControls = true
                    displayZoomControls = false
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    // v3.15: أداء تصفح آمن — كاش افتراضي وصور وترسيم مسبق
                    loadsImagesAutomatically = true
                    blockNetworkImage = false
                    setSupportZoom(true)
                    @Suppress("DEPRECATION") setRenderPriority(WebSettings.RenderPriority.HIGH)
                }
                webView.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                webView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        loading = true
                        loadError = null
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        loading = false
                        pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: (url ?: "muse.ai")
                        CookieManager.getInstance().flush()
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        if (request?.isForMainFrame == true) {
                            loading = false
                            loadError = error?.description?.toString() ?: "خطأ شبكة"
                        }
                    }

                    override fun onReceivedHttpAuthRequest(
                        view: WebView?,
                        handler: HttpAuthHandler?,
                        host: String?,
                        realm: String?
                    ) {
                        // مصادقة البروكسي ببيانات عبد المحفوظة مشفرة — مرة واحدة فقط
                        val pass = SecureStore.secret(ctx, "proxy:${account.id}")
                        if (account.proxyEnabled && !directOverride && !authTried &&
                            account.proxyUser.isNotBlank() && pass.isNotBlank()
                        ) {
                            authTried = true
                            handler?.proceed(account.proxyUser, pass)
                        } else {
                            handler?.cancel()
                        }
                    }
                }
                webView.webChromeClient = object : WebChromeClient() {
                    override fun onShowFileChooser(
                        webView: WebView?,
                        filePathCallback: ValueCallback<Array<Uri>>?,
                        fileChooserParams: FileChooserParams?
                    ): Boolean {
                        fileCallback?.onReceiveValue(null)
                        fileCallback = filePathCallback
                        return try {
                            fileLauncher.launch(arrayOf("*/*"))
                            true
                        } catch (e: Exception) {
                            fileCallback = null
                            false
                        }
                    }
                }
                webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                    try {
                        val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                        val request = DownloadManager.Request(Uri.parse(url)).apply {
                            setMimeType(mimeType)
                            addRequestHeader("User-Agent", userAgent)
                            setTitle(fileName)
                            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, fileName)
                        }
                        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                        dm.enqueue(request)
                        Toast.makeText(context, "بدأ تنزيل $fileName — تجده في «الوسائط والتنزيلات»", Toast.LENGTH_LONG).show()
                    } catch (e: Exception) {
                        Toast.makeText(context, "تعذر بدء التنزيل: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
                webViewRef = webView
                BrowserWebViewCache.views[account.id] = webView
                // التحميل يبدأ بعد نجاح ضبط البروكسي/المباشر في LaunchedEffect — لا تسرب
                if (proxyPhase == "ready") {
                    BrowserWebViewCache.proxyKeys[account.id] = proxyKeyOf(account)
                    webView.loadUrl("https://muse.ai")
                }
                webView
            }
        )
    }
    FloatingActionButton(
        onClick = {
            if (proxyPhase == "ready") webViewRef?.reload()
            else if (proxyPhase == "failed") proxyRetry++
        },
        modifier = Modifier.align(Alignment.BottomEnd).padding(18.dp)
    ) { Text("↻", fontSize = 22.sp) }
    }

    if (proxyPhase == "failed") {
        AlertDialog(
            onDismissRequest = { onBack() },
            title = { Text("تعذر تطبيق بروكسي ${account.name}") },
            text = {
                Text(
                    "$proxyError\n\nلم يُفتح الحساب مباشرة حتى لا يتسرب اتصالك دون علمك. " +
                        "أصلح البروكسي من تحرير الحساب، أو أعد المحاولة، أو افتح مباشرة باختيارك الصريح."
                )
            },
            confirmButton = {
                Button(onClick = { proxyRetry++ }) { Text("إعادة المحاولة") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { directOverride = true }) { Text("فتح مباشرة باختياري") }
                    TextButton(onClick = onBack) { Text("رجوع") }
                }
            }
        )
    }

    DisposableEffect(account.id) {
        onDispose {
            fileCallback?.onReceiveValue(null)
            fileCallback = null
            // v3.15: يبقى WebView حيًا في الذاكرة للعودة الفورية دون إعادة تحميل؛
            // يُدمَّر فقط عند إيقاف الجلسة من زر «إيقاف»
            webViewRef?.onPause()
            webViewRef = null
        }
    }
}

// v3.15: ذاكرة WebView لكل حساب — التنقل داخل التطبيق والعودة دون إعادة تحميل الصفحة
internal object BrowserWebViewCache {
    val views = mutableMapOf<String, WebView>()
    val proxyKeys = mutableMapOf<String, String>()
    fun destroy(accountId: String) {
        proxyKeys.remove(accountId)
        views.remove(accountId)?.apply {
            stopLoading()
            loadUrl("about:blank")
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
    }
}

internal fun proxyKeyOf(account: Account): String =
    if (account.proxyEnabled) "proxy:${account.proxyType}:${account.proxyHost}:${account.proxyPort}:${account.proxyUser}"
    else "direct"
