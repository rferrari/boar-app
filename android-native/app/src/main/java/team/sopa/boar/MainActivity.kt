package team.sopa.boar

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import team.sopa.boar.engine.settings.AppSettings
import team.sopa.boar.ui.settings.DisplayPrefs
import team.sopa.boar.ui.settings.SettingsScreen
import team.sopa.boar.setup.SetupViewModel
import team.sopa.boar.models.ModelsViewModel
import team.sopa.boar.documents.DocumentsViewModel
import team.sopa.boar.ui.documents.DocumentsScreen
import team.sopa.boar.ui.about.AboutScreen
import team.sopa.boar.ui.drawer.BoarDrawer
import team.sopa.boar.ui.drawer.DrawerItem
import team.sopa.boar.ui.eval.EvaluationScreen
import team.sopa.boar.eval.EvaluationViewModel
import team.sopa.boar.ui.models.BrowseScreen
import team.sopa.boar.ui.models.KnowledgePacks
import team.sopa.boar.ui.models.ModelsScreen
import team.sopa.boar.ui.setup.SetupScreen
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import java.io.File
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import team.sopa.boar.app.BoarServices
import team.sopa.boar.chat.ChatViewModel
import team.sopa.boar.engine.chat.ChatSession
import team.sopa.boar.ui.chat.ChatScreen
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar
import team.sopa.boar.ui.theme.BoarTheme

/** The app: first-run setup until the required models are on disk, then the chat with past chats and settings in the drawer. */
class MainActivity : ComponentActivity() {
    /** The app language from settings ("en", "pt"), else the phone's. */
    override fun attachBaseContext(base: Context) {
        val lang = AppSettings(File(base.filesDir, "settings.json")).languageId
        if (lang == null) return super.attachBaseContext(base)
        val config = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    /** With a PIN: locked at start (the chats' key isn't in memory yet) and after a minute in the background. */
    private val locked = mutableStateOf(false)
    private var stoppedAt = 0L

    /**
     * With a PIN, the screen is secure: blank in recent apps, screenshots and screen recordings, so chats can't be seen
     * there without the PIN. Without one, screenshots work as usual. Checked on every resume and pause, so a PIN set or
     * removed in Settings applies before the recent-apps picture is taken.
     */
    private fun applySecure() {
        val flag = android.view.WindowManager.LayoutParams.FLAG_SECURE
        if (BoarServices.get(this).pinLock.isSet) window.addFlags(flag) else window.clearFlags(flag)
    }

    override fun onResume() {
        super.onResume()
        applySecure()
    }

    override fun onPause() {
        applySecure()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        team.sopa.boar.app.DebugLog.foreground(false)
        // A rotation or font change stops and starts the activity: that isn't leaving BOAR.
        if (!isChangingConfigurations) BoarServices.get(this).onBackground()
        stoppedAt = android.os.SystemClock.elapsedRealtime() // not the wall clock: changing the time can't skip the lock
        // The equipped boar goes on the launcher now that BOAR is off screen (switching it while open closes the app).
        if (!isChangingConfigurations) BoarServices.get(this).vault.applyIcon()
    }

    override fun onStart() {
        super.onStart()
        team.sopa.boar.app.DebugLog.foreground(true)
        BoarServices.get(this).onForeground()
        val services = BoarServices.get(this)
        // A PIN set during setup doesn't lock it while it downloads: there's no chat yet to protect, and the file picker
        // or a long download away would otherwise drop the user out of setup's pages.
        val setupOnly = SetupViewModel.running && runCatching { services.chats.listSessions().isEmpty() }.getOrDefault(false)
        if (stoppedAt > 0 && services.pinLock.isSet && !setupOnly && android.os.SystemClock.elapsedRealtime() - stoppedAt > RELOCK_AFTER_MS) locked.value = true
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        team.sopa.boar.app.DebugLog.trimMemory(level)
        BoarServices.get(this).onTrimMemory(level)
    }

    /** Settings → Screen rotation: Auto follows the phone's own rotation lock; Portrait and Landscape hold it. */
    private fun applyOrientation(mode: String) {
        requestedOrientation = when (mode) {
            "portrait" -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            "landscape" -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val services = BoarServices.get(this)
        // A PIN set or removed in Settings protects the screen now, not only after BOAR next pauses.
        services.pinLock.onChange = { runOnUiThread { applySecure() } }
        team.sopa.boar.labs.LabHooks.init(this)
        // A new process has no chat key yet; a recreated activity (rotation, font size) in the same process keeps it.
        if (services.pinLock.isSet && services.chats.cipher == team.sopa.boar.engine.security.PlainCipher) locked.value = true
        kotlin.concurrent.thread(name = "vault") { services.checkVault() }
        applyOrientation(services.settings.screenOrientation)
        setContent {
            val equipped by services.vault.icon.collectAsState()
            val avatarsOn by services.vault.enabled.collectAsState()
            val truffle = equipped.takeIf { avatarsOn }
            var theme by remember { mutableStateOf(services.settings.themeId) }
            var fontScale by remember { mutableStateOf(services.settings.fontScale) }
            val prefs = object : DisplayPrefs {
                override fun setTheme(id: String) { theme = id }
                override fun setFontScale(scale: String) { fontScale = scale }
                override fun setOrientation(mode: String) { applyOrientation(mode) }
                override fun setLanguage(id: String?) { recreate() }
            }
            androidx.compose.runtime.CompositionLocalProvider(team.sopa.boar.appearance.LocalTruffle provides truffle) {
                // Every theme applies, whatever Boar Avatars is (adam, Dec 3).
                BoarTheme(theme, fontScale) {
                    if (locked.value) team.sopa.boar.ui.security.LockScreen(services.pinLock) { locked.value = false }
                    else androidx.compose.foundation.layout.Box {
                        App(services, prefs)
                        team.sopa.boar.ui.appearance.FreshTruffle(services.vault)
                        // The one toast, over every screen (Toasts).
                        team.sopa.boar.ui.ToastHost(Modifier.align(androidx.compose.ui.Alignment.TopCenter))
                    }
                }
            }
        }
    }

    private companion object { const val RELOCK_AFTER_MS = 60_000L }
}

/**
 * Where setup leads: the PIN offer, unless a PIN is already set (setup run again from Settings → Recovery) or setup's
 * own PIN page was already shown ([offered]: Open BOAR can come before the user reaches it).
 */
internal fun afterSetup(pinSet: Boolean, offered: Boolean = false) = if (pinSet || offered) "chat" else "pinOffer"

@Composable
private fun App(services: BoarServices, prefs: DisplayPrefs, vm: ChatViewModel = viewModel(), setup: SetupViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    // While setup's install step runs, setup stays: also when this composition was dropped for the lock screen.
    var screen by rememberSaveable { mutableStateOf(if (setup.openedEarlyAtStart || (setup.ready() && !setup.unfinished && !SetupViewModel.running)) "chat" else "setup") }
    // USB offline setup (scripts/usb-setup.mjs): files a computer pushed are moved in and checked before anything else,
    // with no network. On a first setup it also indexes what setup would, so the chat opens; later it only adds them.
    val context = androidx.compose.ui.platform.LocalContext.current
    val usb = remember { team.sopa.boar.app.UsbImporter(services, context.applicationContext) }
    var importing by rememberSaveable { mutableStateOf(usb.pending()) }
    // Files can land while BOAR is already open (the computer then brings it to the front): look again on every resume.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { if (!importing && usb.pending()) importing = true }
    if (importing) {
        // Kept across a rotation: once the files are in, ready() is true even while the index is still being built.
        // Also after a restart half way: the marker says the index of a first setup hasn't finished (PR 206 review).
        val firstSetup = rememberSaveable { (usb.firstSetupPending() || !setup.ready()).also { if (it) usb.markFirstSetup() } }
        // The language picked on the computer is set before the index, so the guide indexed is in that language.
        val newLanguage = remember { usb.languageToApply(usb.manifest().language) }
        team.sopa.boar.ui.setup.UsbImportScreen(usb, beforeImport = { setup.stopForUsbImport() }, ready = { setup.ready() }, prepare = {
            newLanguage?.let { services.settings.languageId = it }
            if (firstSetup) setup.finishUsbImport() else true
        }, onNotNow = {
            if (!firstSetup) setup.resumeAfterUsbImport()
            // A first setup whose index didn't finish goes back to setup, which builds it; a later push only closes.
            screen = if (!firstSetup && setup.ready() && !setup.unfinished) "chat" else "setup"
            importing = false
        }) {
            // The chat read its model before the import: read it again.
            vm.refreshModel()
            if (!firstSetup) setup.resumeAfterUsbImport()
            screen = if (setup.ready()) "chat" else "setup"
            importing = false
            // The activity restarts in the new language, as it does when Settings changes it.
            if (newLanguage != null) (context as? android.app.Activity)?.recreate()
        }
        return
    }
    // The source a "Read the whole article" opened (SourceReaderScreen): kept across rotation, as the screen is.
    var readDoc by rememberSaveable { mutableStateOf("") }
    // Where Evaluation was opened from: Back returns there (the Model Catalog's card, or the menu in builder builds).
    var evalFrom by rememberSaveable { mutableStateOf("chat") }
    // Discover GGUF models comes back to where it was opened from: Models, or the Evaluation wizard's first step.
    var browseFrom by rememberSaveable { mutableStateOf("models") }
    // Where "Licence and sources" goes back to: About, or a pack's card on Knowledge.
    var licencesFrom by rememberSaveable { mutableStateOf("about") }
    var readTitle by rememberSaveable { mutableStateOf("") }
    var readBody by rememberSaveable { mutableStateOf("") }
    var readSource by rememberSaveable { mutableStateOf("") }
    // A plugin page's Try row: a new chat that asks it, or the question in the input box to edit (adam, Nov 12). Set before
    // any screen returns, so a plugin page restored after rotation has it too; cleared with this composition (CodeRabbit).
    androidx.compose.runtime.DisposableEffect(vm) {
        team.sopa.boar.plugins.AskFromPlugin.handler = { q, send -> vm.newChat(); if (send) vm.send(q) else vm.prefillWith(q); screen = "chat" }
        onDispose { team.sopa.boar.plugins.AskFromPlugin.handler = { _, _ -> } }
    }
    if (screen == "reader") {
        BackHandler { screen = "chat" }
        team.sopa.boar.ui.chat.SourceReaderScreen(services, readDoc, readTitle, readBody, readSource) { screen = "chat" }
        return
    }
    if (screen == "setup") {
        val setupState by setup.state.collectAsState()
        // Downloads pause in the background on MIUI: the screen stays on while setup runs.
        val view = LocalView.current
        DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
        // Reopened from Settings (the app already works): step 1 offers the way back to the chat.
        val wasReady = remember { setup.ready() }
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_START) setup.onForeground() }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        // "Discover GGUF models" from the model step: the Hugging Face page on top of setup; a model added there is
        // listed in setup and chosen, and setup comes back.
        var browsing by rememberSaveable { mutableStateOf(false) }
        val setupModels: ModelsViewModel = viewModel()
        if (browsing) {
            val modelsState by setupModels.state.collectAsState()
            LaunchedEffect(modelsState.hfAddedId) { modelsState.hfAddedId?.let { id -> setupModels.toastShown(); setup.pickDiscovered(id); browsing = false } }
            BackHandler { browsing = false }
            BrowseScreen(modelsState, setupModels, rowActions = false) { browsing = false }
            return
        }
        SetupScreen(setupState, setup, team.sopa.boar.ui.setup.currentLanguage(services.settings.languageId),
            onLanguage = { id -> services.settings.languageId = id; prefs.setLanguage(id) },
            // Settings too: after "Reset settings" the chat must show the default style and Deep Research off.
            onSkip = if (wasReady) ({ setup.forget(); vm.refreshSettings(); screen = "chat" }) else null,
            // Cleared first: a model added earlier from Models must not be picked the moment the page opens.
            onBrowse = { setupModels.clearAdded(); browsing = true },
            // The tour's theme card: the same write as Settings → Display & Theme.
            themeId = services.settings.themeId,
            onTheme = { id -> services.settings.themeId = id; prefs.setTheme(id); services.vault.record { f -> f.copy(themeChanged = true) } },
            onFontScale = { scale -> services.settings.fontScale = scale; prefs.setFontScale(scale) },
        ) {
            // Open BOAR after a failure: setup keeps going, the chat shows it and doesn't answer yet (adam, Dec 7).
            if (!setupState.finished) { setup.openEarly(); screen = "chat" }
            else {
            val pinPage = setupState.pages.indexOf(team.sopa.boar.engine.models.SetupGuide.Page.PIN)
            setup.forget(); vm.refreshSettings(); vm.refreshModel()
            screen = afterSetup(services.pinLock.isSet, offered = pinPage in 0..setupState.guidePage)
            }
        }
        return
    }
    if (screen == "pinOffer") {
        team.sopa.boar.ui.security.PinOffer(onSet = { screen = "pin:NEW:chat" }, onSkip = { screen = "chat" })
        return
    }
    if (screen.startsWith("pin:")) {
        // pin:<flow>:<screen to return to>
        val (_, flow, back) = screen.split(":")
        BackHandler { screen = back }
        team.sopa.boar.ui.security.PinSetup(services.pinLock, team.sopa.boar.ui.security.PinFlow.valueOf(flow),
            onDone = { vm.refreshSettings(); services.checkVault(); screen = back }, onCancel = { screen = back })
        return
    }
    if (screen == "models") {
        val models: ModelsViewModel = viewModel()
        val modelsState by models.state.collectAsState()
        BackHandler { vm.refreshModel(); services.checkVault(); screen = "chat" }
        ModelsScreen(modelsState, models, onBrowse = { browseFrom = "models"; screen = "browse" }, onEvaluation = { evalFrom = "models"; screen = "evaluation" }) { vm.refreshModel(); services.checkVault(); screen = "chat" }
        return
    }
    if (screen == "browse") {
        val models: ModelsViewModel = viewModel()
        val modelsState by models.state.collectAsState()
        BackHandler { screen = browseFrom }
        BrowseScreen(modelsState, models) { screen = browseFrom }
        return
    }
    // "documents" from the menu (both sections folded); "documents:packs" or "documents:personal" from Settings opens that one.
    // "Licence and sources" (licence audit, Dec 5): every installed pack from About, one pack from its card on Knowledge.
    if (screen.startsWith("licences")) {
        val focus = screen.substringAfter(':', "").ifEmpty { null }
        BackHandler { screen = licencesFrom }
        team.sopa.boar.ui.about.LicencesScreen(services, focus) { screen = licencesFrom }
        return
    }
    if (screen.startsWith("documents")) {
        val focus = screen.substringAfter(':', "")
        val docs: DocumentsViewModel = viewModel()
        val docsState by docs.state.collectAsState()
        val models: ModelsViewModel = viewModel()
        val modelsState by models.state.collectAsState()
        BackHandler { screen = "chat" }
        DocumentsScreen(docsState, docs, focus = focus, packs = { KnowledgePacks(modelsState, models, startOpen = focus == "packs", onLicence = { id -> licencesFrom = "documents:packs"; screen = "licences:$id" }) },
            // "Ask about them": a new chat in Personal Files, the style that answers from the user's files.
            onAskFiles = { vm.setTone("personal"); vm.newChat(); screen = "chat" }) { screen = "chat" }
        return
    }
    if (screen == "evaluation") {
        val eval: EvaluationViewModel = viewModel()
        val evalState by eval.state.collectAsState()
        // A run takes many minutes: the screen stays on, and back does nothing until it ends (as Done hides).
        val view = LocalView.current
        DisposableEffect(evalState.running) { view.keepScreenOn = evalState.running; onDispose { view.keepScreenOn = false } }
        BackHandler { if (!evalState.running) { vm.refreshModel(); screen = evalFrom } }
        EvaluationScreen(evalState, eval, chatBusy = state.answeringId != null, deviceSetup = { team.sopa.boar.ui.eval.DeviceSetup(services) },
            onBrowse = { browseFrom = "evaluation"; screen = "browse" },
            onExit = { eval.leave(); vm.refreshModel(); screen = "chat" }) { vm.refreshModel(); screen = evalFrom }
        return
    }
    if (screen == "vault") {
        BackHandler { screen = "settings" }
        team.sopa.boar.ui.appearance.VaultScreen(services.vault) { screen = "settings" }
        return
    }
    if (team.sopa.boar.labs.LabHooks.handles(screen)) {
        // Back in the chat from Labs: a lab may have changed the answer model (Big Boar's "Answer with this model").
        BackHandler { val to = team.sopa.boar.labs.LabHooks.backFrom(screen); if (to == "chat") vm.refreshSettings(); screen = to }
        team.sopa.boar.labs.LabHooks.Screen(screen) { if (it == "chat") vm.refreshSettings(); screen = it }
        return
    }
    if (screen == "about" || screen == "about:settings") {
        // From Settings' About row, Done goes back to Settings; from the menu, to the chat.
        val back = if (screen == "about:settings") "settings" else "chat"
        BackHandler { screen = back }
        AboutScreen(onLicences = { licencesFrom = screen; screen = "licences" }) { screen = back }
        return
    }
    if (screen == "settings") {
        BackHandler { vm.refreshSettings(); screen = "chat" }
        SettingsScreen(services, prefs, onPin = { flow -> screen = "pin:$flow:settings" }, onSetup = { setup.restart(); screen = "setup" }, onOpen = { screen = if (it == "about") "about:settings" else it }) { vm.refreshSettings(); screen = "chat" }
        return
    }
    // Setup opened early (a download failed): the chat shows it and doesn't answer until it finishes (adam, Dec 7).
    val setupState by setup.state.collectAsState()
    val pending = setupState.openedEarly && !setupState.finished
    // Finished in the background: setup ends there and the chat takes the model.
    LaunchedEffect(setupState.openedEarly, setupState.finished) {
        if (setupState.openedEarly && setupState.finished) { setup.forget(); vm.refreshSettings(); vm.refreshModel() }
    }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    // Back with the menu open closes the menu, not BOAR (#93): ModalNavigationDrawer doesn't handle Back itself.
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    var sessions by remember { mutableStateOf<List<ChatSession>>(emptyList()) }
    // Read again when a chat is really deleted: a deleted chat came back in the open menu after the Undo window (F3, Dec 22).
    LaunchedEffect(drawer.isOpen, state.answeringId, state.chatsChanged) {
        if (drawer.isOpen) sessions = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // Old "<think>" titles (named by a reasoning model before Oct 15) read as the chat's first question.
            services.chats.repairThinkingTitles()
            services.chats.listSessions()
        }
    }
    // Menu → Close BOAR: the answer stops (what it wrote is saved), the model is freed, the app closes. Chats are saved.
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    var confirmClose by remember { mutableStateOf(false) }
    // The chat the menu's 🗑️ is about to delete, while Settings asks to confirm first.
    var closing by remember { mutableStateOf(false) }
    // Boar Labs: green rain with each closing step for a moment, so closing reads as BOAR putting things away.
    var closeStage by remember { mutableStateOf<String?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun closeBoar() {
        if (closing) return
        closing = true
        val rain = team.sopa.boar.labs.LabHooks.closeAnimation(ctx)
        scope.launch {
            suspend fun stage(s: String) { closeStage = s; if (rain) kotlinx.coroutines.delay(STAGE_MS) }
            if (runCatching { vm.closeAndFreeMemory(::stage) }.getOrDefault(true)) { stage("closing"); activity?.finishAndRemoveTask() }
            else { closing = false; closeStage = null }
        }
    }
    if (closing && closeStage != null && team.sopa.boar.labs.LabHooks.closeAnimation(ctx)) team.sopa.boar.labs.LabHooks.ClosingOverlay(closeStage!!)
    if (confirmClose) androidx.compose.material3.AlertDialog({ confirmClose = false },
        text = { Text(t("native.drawer.closeConfirm")) },
        confirmButton = { androidx.compose.material3.TextButton({ confirmClose = false; closeBoar() }) { Text(t("native.drawer.closeButton"), color = Boar.colors.crimson400) } },
        dismissButton = { androidx.compose.material3.TextButton({ confirmClose = false }) { Text(t("common.cancel")) } })
    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Boar.colors.bgCardElevated, modifier = Modifier.width(310.dp)) {
                fun go(target: () -> Unit) { target(); scope.launch { drawer.close() } }
                BoarDrawer(
                    sessions = sessions,
                    activeSessionId = state.sessionId,
                    // ChatScreen.tsx's items; Evaluation stands in for Execution Telemetry (not in the native app yet),
                    // and the model catalog has its own entry (the Expo app reaches it through Settings).
                    items = listOf(
                        DrawerItem("knowledge", t("nav.knowledge")) { go { screen = "documents" } },
                        DrawerItem("models", t("modelCatalogScreen.title")) { go { screen = "models" } },
                        DrawerItem("close", t("native.drawer.close")) { go { if (state.answeringId != null) confirmClose = true else closeBoar() } },
                    ).let { items ->
                        // Evaluation is for builders (SHOW_EVAL_IN_MENU); otherwise it is in the Model Catalog (its card, 2.1.0).
                        if (!team.sopa.boar.BuildConfig.SHOW_EVAL_IN_MENU) items
                        else items.take(2) + DrawerItem("evaluation", t("evaluation.title")) { go { evalFrom = "chat"; screen = "evaluation" } } + items.drop(2)
                    }.let { items ->
                        // Boar Labs, then Settings, then Close BOAR last (Oct 18); About opens from the BOAR mark at the top.
                        val labs = team.sopa.boar.labs.LabHooks.drawerItems().map { (route, label) -> DrawerItem(route, t(label)) { go { screen = route } } }
                        val last = setOf("settings", "close")
                        items.filter { it.key !in last } + labs + items.filter { it.key in last }
                    },
                    onAbout = { go { screen = "about" } },
                    onSettings = { go { screen = "settings" } },
                    storageUsed = { services.storageUsedBytes() },
                    downloading = { team.sopa.boar.engine.models.AssetStore.downloadingBytes(services.filesDir) },
                    storageBudgetBytes = team.sopa.boar.engine.models.StorageBudget.limit(services.catalog.storageBudgetBytes),
                    showStats = state.technicalDetails,
                    answering = state.answeringId != null,
                    onNewChat = { go { vm.newChat() } },
                    onSelect = { id -> go { vm.openSession(id) } },
                    // Delete with Undo, no confirm dialog (adam, Nov 12); the list hides it at once and drops it after the delete.
                    onDelete = { id -> vm.deleteWithUndo(id, sessions.firstOrNull { it.id == id }?.title.orEmpty()) },
                    onRename = { id, title -> vm.renameSession(id, title); sessions = sessions.map { if (it.id == id) it.copy(title = title.trim()) else it } },
                    pendingDelete = state.pendingDelete,
                    deleted = state.deletedChats,
                    onUndo = vm::undoDelete,
                )
            }
        },
    ) {
        ChatScreen(
            state,
            // Not answered yet: the question goes back in the box (CodeRabbit).
            onSend = { q -> if (pending) { vm.prefillWith(q); team.sopa.boar.ui.Toasts.show(team.sopa.boar.ui.I18n.t(ctx, "native.setup.pendingNoAnswer")) } else vm.send(q) },
            setupBanner = if (pending) ({ SetupPendingBanner(setupState, onRetry = setup::retry) { setup.showDetails(true); screen = "setup" } }) else null,
            onStop = vm::stop,
            onRemoveQueued = vm::removeQueued,
            onClearQueue = vm::clearQueue,
            onMergeQueue = vm::mergeQueue,
            onSkipTyping = vm::skipTyping,
            onNewChat = vm::newChat,
            onMenu = { scope.launch { drawer.open() } },
            onSetTone = vm::setTone,
            onSetDeepResearch = vm::setDeepResearch,
            onRate = vm::rate,
            onRedo = vm::redoWithLimit,
            onRetry = vm::retry,
            onAskModel = vm::askModel,
            onKeepGoing = vm::keepGoing,
            onDismissLoadNote = vm::dismissLoadNote,
            onPruneKeepAll = vm::pruneKeepAll,
            onPruneDelete = vm::pruneDelete,
            onPruneCancel = vm::pruneCancel,
            onRetryLoad = vm::retryLoad,
            onLoadAnyway = vm::loadAnyway,
            onOpenModels = { vm.openedCatalog(); screen = "models" },
            onReused = { vm.showToast("chatScreen.messageReused") },
            onToastHidden = vm::hideToast,
            onReadSource = { src -> readDoc = src.docId.orEmpty(); readTitle = src.title; readBody = src.body; readSource = src.source.orEmpty(); screen = "reader" },
            onPrefilled = vm::prefilled,
            voiceEnabled = services.settings.voiceInputEnabled,
            onOpenRoute = { screen = it },
        )
    }
}

/** How long each closing step shows in the Boar Labs animation: about 1.6 s for the four. */
private const val STAGE_MS = 350L

/**
 * Setup still running under the chat (opened after a failed download, adam Dec 7): where it is, or what failed with
 * Try again; a tap opens the download's details.
 */
@Composable
private fun SetupPendingBanner(s: team.sopa.boar.setup.SetupState, onRetry: () -> Unit, onOpen: () -> Unit) {
    val c = Boar.colors
    val failed = s.failed.isNotEmpty() || s.indexPhase == team.sopa.boar.setup.IndexPhase.ERROR
    val pct = if (s.totalBytes > 0) (s.doneBytes * 100 / s.totalBytes).toInt() else 0
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().background(if (failed) c.crimsonBgSubtle else c.amberBgSubtle).clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        Text(if (failed) t("native.setup.pendingFailed") else t("native.setup.pendingRunning", "pct" to pct),
            style = Boar.type.caption, color = if (failed) c.crimson400 else c.textAccentAmber, modifier = Modifier.weight(1f))
        if (s.failed.isNotEmpty()) Text(t("flows.row.retry"), style = Boar.type.caption, color = c.textAccentEmerald,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.clickable(onClick = onRetry).padding(6.dp))
    }
}
