package app.sandesh

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import app.sandesh.data.Contacts
import app.sandesh.data.MessageStore
import app.sandesh.notify.Notifications
import app.sandesh.notify.TrackVisibleChat
import app.sandesh.notify.VisibleChat
import app.sandesh.security.BalanceLock
import app.sandesh.settings.Feature
import app.sandesh.settings.Prefs
import app.sandesh.ui.ConversationListScreen
import app.sandesh.ui.ConversationScreen
import app.sandesh.ui.FinanceScreen
import app.sandesh.ui.FinanceView
import app.sandesh.ui.HomeNavigationBar
import app.sandesh.ui.InboxViewModel
import app.sandesh.ui.NewMessageScreen
import app.sandesh.ui.SandeshTheme
import app.sandesh.ui.SettingsScreen
import app.sandesh.ui.SetupScreen
import app.sandesh.ui.SpamScreen
import app.sandesh.ui.UpcomingScreen
import app.sandesh.ui.activeSims
import app.sandesh.ui.isSandeshDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which screen is showing. Kept tiny on purpose: a few screens don't need a navigation library. */
sealed interface Screen {
    data object Inbox : Screen
    data class Thread(
        val threadId: Long,
        val address: String,
        val draft: String = "",
        val focusKey: String? = null,
        val back: Screen = Inbox,
        /** Changes when a link in another app brings new text to a chat that may be open already. */
        val link: Long = 0,
    ) : Screen
    data class New(val draft: String = "", val image: Uri? = null) : Screen
    data object Finance : Screen
    data object Upcoming : Screen
    data object Settings : Screen
    data class Spam(val back: Screen = Inbox) : Screen
    data object RecentlyDeleted : Screen
    data object Licenses : Screen
}

/**
 * Which screen is showing, and a link that arrived during setup. Kept in a view model so turning
 * the phone, a dark-mode switch or a font change (which rebuild the activity) don't send you back
 * to the inbox. Separate from InboxViewModel, which must not start before Sandesh is the default.
 */
class NavState : androidx.lifecycle.ViewModel() {
    var screen by mutableStateOf<Screen>(Screen.Inbox)
    var pendingIntent: Intent? = null
    /** Where the inbox was left (tab, search, scroll), for "Come back to where you were"; outlasts turning the phone too. */
    val inboxPlace = app.sandesh.ui.InboxPlace()
    /** Finance sub-tab and open account survive tab switches and configuration changes. */
    var financeView by mutableStateOf(FinanceView.SPENDING)
    var openAccountKey by mutableStateOf<String?>(null)
}

// FragmentActivity (a ComponentActivity) so the fingerprint / PIN prompt can attach to it.
class MainActivity : FragmentActivity() {
    private val viewModel: InboxViewModel by viewModels()
    // Created during setup too, unlike InboxViewModel, which reads SMS as soon as it starts.
    private val nav: NavState by viewModels()
    private var screen: Screen
        get() = nav.screen
        set(value) { nav.screen = value }
    private var isDefault by mutableStateOf(false)

    private val extraPermissions = buildList {
        add(Manifest.permission.READ_CONTACTS)     // show names instead of numbers
        add(Manifest.permission.READ_PHONE_STATE)  // list SIMs for dual-SIM phones
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Notifications.createChannels(this)
        app.sandesh.notify.BillReminders.createChannel(this)
        isDefault = DefaultSmsApp.isDefault(this)
        // Made before the first screen is drawn. The inbox loads in the background and would otherwise
        // make it midway through that drawing, and Compose crashes on state newer than the drawing.
        app.sandesh.data.SpamFilter.get(this)
        // Only on a fresh start: when the activity is rebuilt (the phone turned, dark mode changed)
        // the intent it started with has been handled already, and must not reopen that chat.
        if (savedInstanceState == null) {
            if (isDefault) handleIntent(intent) else pendingIntent = intent
        }

        setContent {
            val prefs = Prefs.get(this@MainActivity)
            val dark = isSandeshDark(prefs)
            // Keep status & navigation bar icons legible whenever the user overrides Dark/Light in-app.
            SideEffect {
                val bar = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bar, navigationBarStyle = bar)
            }
            SandeshTheme(prefs) {
                val askPermissions = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { Contacts.refresh(this@MainActivity); if (isDefault) viewModel.reload() }
                val askDefault = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) {
                    isDefault = DefaultSmsApp.isDefault(this)
                    // Only touch the SMS database once Android has made us the default app;
                    // before that we have no access and the query would crash.
                    if (isDefault) {
                        askPermissions.launch(extraPermissions)
                        viewModel.reload()
                        pendingIntent?.let { pendingIntent = null; handleIntent(it) }
                    }
                }
                // Balances hide again whenever Sandesh leaves the screen.
                LifecycleEventEffect(Lifecycle.Event.ON_STOP) { BalanceLock.lock() }
                // Amounts hide again once the unlock runs out, on whichever tab is open.
                LaunchedEffect(BalanceLock.unlocked) {
                    if (BalanceLock.unlocked) {
                        kotlinx.coroutines.delay(BalanceLock.remaining())
                        BalanceLock.lock()
                    }
                }
                // While balances are on screen, keep them out of the Recents preview and screenshots.
                val balancesOnScreen = BalanceLock.unlocked && isDefault &&
                    (screen == Screen.Finance || (screen == Screen.Upcoming && prefs.balanceLock))
                SideEffect {
                    if (balancesOnScreen) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    isDefault = DefaultSmsApp.isDefault(this@MainActivity)
                    // The role may have gone away and come back while we were paused, emptying
                    // the list while we had no access. Contact names refresh in the background.
                    val contactsAccessChanged = Contacts.refreshIfPermissionChanged(this@MainActivity)
                    if (!contactsAccessChanged) Contacts.refresh(this@MainActivity)
                    if (isDefault) {
                        if (contactsAccessChanged) viewModel.reload() else viewModel.refreshOnResume()
                        viewModel.scheduleMaintenance()
                        viewModel.checkBills()
                    }
                }

                if (!isDefault) {
                    SetupScreen(onMakeDefault = { askDefault.launch(DefaultSmsApp.requestIntent(this)) })
                    return@SandeshTheme
                }

                val scope = rememberCoroutineScope()
                val stars = remember { app.sandesh.data.Starred.get(this@MainActivity) }
                val drafts = remember { app.sandesh.data.Drafts.get(this@MainActivity) }
                val pins = remember { app.sandesh.data.Pinned.get(this@MainActivity) }

                BackHandler(enabled = screen != Screen.Inbox) {
                    when (val cur = screen) {
                        is Screen.Thread -> { viewModel.close(); screen = cur.back }
                        is Screen.Spam -> screen = cur.back
                        Screen.RecentlyDeleted, Screen.Licenses -> screen = Screen.Settings
                        else -> screen = Screen.Inbox
                    }
                }
                // Turning scam filtering on or off re-sorts the inbox right away (pure local SQLite reclassify).
                LaunchedEffect(prefs.hideSpam, prefs.isOn(Feature.SPAM)) { viewModel.spamSettingsChanged(prefs.hideSpam, prefs.isOn(Feature.SPAM)) }
                // A switched-off feature's screen can't stay open.
                LaunchedEffect(prefs.isOn(Feature.UPCOMING)) {
                    // The Spam folder stays: chats the user moved there are still in it.
                    if (screen == Screen.Upcoming && !prefs.isOn(Feature.UPCOMING)) screen = Screen.Inbox
                }
                val toBin = prefs.isOn(Feature.RECENTLY_DELETED)
                var inboxNotice by remember { mutableStateOf<app.sandesh.ui.InboxNotice?>(null) }
                val navBar: @Composable () -> Unit = { HomeNavigationBar(screen, prefs.isOn(Feature.UPCOMING)) { screen = it } }

                when (val s = screen) {
                    Screen.Inbox -> {
                        val conversations by viewModel.conversations.collectAsState()
                        val searchHits by viewModel.searchHits.collectAsState()
                        val found by viewModel.found.collectAsState()
                        val starred by viewModel.starred.collectAsState()
                        // A deleted chat's thread id can be reused by a new chat; it shouldn't arrive pinned.
                        LaunchedEffect(conversations) {
                            conversations?.let { list -> pins.retain(list.map { it.threadId }.toSet()) }
                        }
                        ConversationListScreen(
                            conversations = conversations,
                            searchHits = searchHits,
                            onSearch = viewModel::search,
                            onOpen = { screen = Screen.Thread(it.threadId, it.address) },
                            onCompose = { screen = Screen.New() },
                            bottomBar = navBar,
                            onDeleteThreads = { viewModel.deleteThreads(it) },
                            onDeleteThreadsToBin = { ids, onMoved -> viewModel.deleteThreads(ids, onMoved) },
                            onMarkRead = viewModel::markRead,
                            onMoveToCategory = viewModel::moveToCategory,
                            onUndoMove = viewModel::undoMove,
                            onMoveToSpam = { chats -> viewModel.reportSpam(chats.map { it.address }, chats.map { it.threadId }) },
                            onUndoSpam = viewModel::undoSpam,
                            notice = inboxNotice,
                            onNoticeShown = { inboxNotice = null },
                            onOpenSpam = { screen = Screen.Spam(back = Screen.Inbox) },
                            found = found,
                            starred = starred,
                            newSearch = prefs.isOn(Feature.STARS),
                            spamSeenAt = app.sandesh.data.SpamFilter.get(this@MainActivity).seenAt,
                            deleteToBin = toBin,
                            onUndoDelete = viewModel::undoDelete,
                            pinned = if (prefs.isOn(Feature.PINS)) pins.ids else null,
                            onTogglePin = pins::toggle,
                            place = if (prefs.isOn(Feature.KEEP_PLACE)) this@MainActivity.nav.inboxPlace else null,
                            longPressTip = prefs.isOn(Feature.TIPS) && !prefs.longPressTipSeen,
                            onDismissTip = prefs::markLongPressTipSeen,
                            markAllRead = prefs.isOn(Feature.TIPS),
                            tabStyle = if (prefs.isOn(Feature.FIXED_TABS)) app.sandesh.ui.TabStyle.FIXED else app.sandesh.ui.TabStyle.SCROLL,
                            draftOf = drafts::of,
                            onOpenMessage = { m ->
                                val chat = conversations.orEmpty().firstOrNull { it.threadId == m.threadId }
                                screen = Screen.Thread(m.threadId, chat?.address ?: m.address, focusKey = m.key)
                            },
                        )
                    }
                    is Screen.Spam -> {
                        val conversations by viewModel.conversations.collectAsState()
                        LaunchedEffect(Unit) { app.sandesh.data.SpamFilter.get(this@MainActivity).markSeen() }
                        SpamScreen(
                            chats = remember(conversations) { conversations.orEmpty().filter { it.isSpam } },
                            onBack = { screen = s.back },
                            onOpen = { screen = Screen.Thread(it.threadId, it.address, back = s) },
                            onNotSpam = { viewModel.markNotSpam(listOf(it.address)) },
                            onUndoNotSpam = viewModel::undoSpam,
                            onDeleteAll = { viewModel.deleteThreads(it) },
                            deleteToBin = toBin,
                        )
                    }
                    Screen.RecentlyDeleted -> {
                        LaunchedEffect(Unit) { viewModel.loadDeleted() }
                        val deleted by viewModel.deleted.collectAsState()
                        app.sandesh.ui.RecentlyDeletedScreen(
                            chats = deleted,
                            onBack = { screen = Screen.Settings },
                            onRestore = { viewModel.restoreDeleted(listOf(it.batch)) },
                            onDeleteForever = { viewModel.deleteForever(listOf(it.batch)) },
                            onEmpty = viewModel::emptyDeleted,
                        )
                    }
                    Screen.Licenses -> app.sandesh.ui.OpenSourceLicensesScreen(onBack = { screen = Screen.Settings })
                    Screen.Finance -> {
                        val indexRevision by viewModel.indexRevision.collectAsState()
                        FinanceScreen(
                            onOpenThread = { id, address -> screen = Screen.Thread(id, address, back = Screen.Finance) },
                            askBeforeShowing = prefs.balanceLock,
                            bottomBar = navBar,
                            indexRevision = indexRevision,
                            initialView = this@MainActivity.nav.financeView,
                            initialAccount = this@MainActivity.nav.openAccountKey,
                            onViewChange = { this@MainActivity.nav.financeView = it },
                            onAccountChange = { this@MainActivity.nav.openAccountKey = it },
                        )
                    }
                    Screen.Upcoming -> {
                        val upcoming by viewModel.upcoming.collectAsState()
                        LaunchedEffect(Unit) { viewModel.loadUpcoming() }
                        UpcomingScreen(
                            data = upcoming,
                            showAmounts = !prefs.balanceLock || BalanceLock.unlocked,
                            onOpenThread = { id -> openThread(id, null, "", back = Screen.Upcoming) },
                            // The statement SMS, in its bank chat, scrolled to and highlighted.
                            onOpenBill = { b -> if (b.threadId >= 0) openThread(b.threadId, null, "", back = Screen.Upcoming, focusKey = "s${b.messageId}") else screen = Screen.Finance },
                            bottomBar = navBar,
                        )
                    }
                    Screen.Settings -> SettingsScreen(
                        prefs = prefs,
                        isDefaultSmsApp = isDefault,
                        sims = remember { activeSims(this@MainActivity) },
                        versionName = BuildConfig.VERSION_NAME,
                        bottomBar = navBar,
                        onOpenSpam = { screen = Screen.Spam(back = Screen.Settings) },
                        onOpenRecentlyDeleted = { screen = Screen.RecentlyDeleted },
                        onOpenLicenses = { screen = Screen.Licenses },
                        blockedBusinesses = app.sandesh.data.SpamFilter.get(this@MainActivity).blockedBusinesses,
                        onUnblockBusiness = { viewModel.unblockBusiness(app.sandesh.data.SpamFilter.addressOf(it)) },
                    )
                    is Screen.Thread -> key(s.threadId, s.link) {
                        val loaded by viewModel.messages.collectAsState()
                        // Until this chat's messages arrive, the flow still holds the last chat's:
                        // showing them for a frame scrolled to their bottom and stranded this chat
                        // near its oldest message.
                        val messages = remember(loaded, s.threadId) { if (loaded.firstOrNull()?.threadId == s.threadId) loaded else emptyList() }
                        val conversations by viewModel.conversations.collectAsState()
                        val unsent by viewModel.unsent.collectAsState()
                        LaunchedEffect(s.threadId) { viewModel.open(s.threadId) }
                        TrackVisibleChat(s.threadId, isLeaving = { isLeaving(s.threadId) }) { viewModel.backInFront(s.threadId) }
                        ConversationScreen(
                            address = s.address,
                            messages = messages,
                            // Text from a link in another app is shown, but only replaces the kept draft once edited.
                            initialText = remember { s.draft.ifBlank { drafts.of(s.address).orEmpty() } },
                            onTextChange = { drafts.save(s.address, it) },
                            onBack = { viewModel.close(); screen = s.back },
                            // The draft goes first: a send that fails at once puts the words back as the draft.
                            onSend = { text, sub, image -> drafts.sent(s.address, text); viewModel.send(s.address, text, sub, image) },
                            unsent = unsent?.takeIf { it.address == s.address }?.text,
                            onUnsentShown = viewModel::unsentShown,
                            onResend = { m, sub -> viewModel.resend(s.address, m, sub) },
                            onDelete = { viewModel.delete(s.threadId); viewModel.close(); screen = s.back },
                            onDeleteMessages = viewModel::deleteMessages,
                            onBlock = { viewModel.block(s.address, s.threadId); viewModel.close(); screen = s.back },
                            isBlocked = app.sandesh.data.SpamFilter.get(this@MainActivity).isBlocked(s.address),
                            onUnblock = { viewModel.unblockBusiness(s.address) },
                            starred = if (prefs.isOn(Feature.STARS)) stars.keys else null,
                            onStar = viewModel::toggleStar,
                            focusKey = s.focusKey,
                            deleteToBin = toBin,
                            onReportSpam = {
                                viewModel.reportSpam(listOf(s.address), listOf(s.threadId)); viewModel.close(); screen = Screen.Inbox
                                inboxNotice = app.sandesh.ui.InboxNotice("Chat moved to Spam", viewModel::undoSpam)
                            },
                            isSpam = conversations?.let { list -> list.firstOrNull { it.threadId == s.threadId }?.isSpam == true },
                            // Same as Move to spam: back to the inbox, where the chat now is, with Undo.
                            onNotSpam = {
                                viewModel.markNotSpam(listOf(s.address)); viewModel.close(); screen = Screen.Inbox
                                inboxNotice = app.sandesh.ui.InboxNotice("Chat moved back to your inbox", viewModel::undoSpam)
                            },
                        )
                    }
                    is Screen.New -> NewMessageScreen(
                        initialText = s.draft,
                        initialImage = s.image,
                        onBack = { screen = Screen.Inbox },
                        onSend = { address, text, sub, image ->
                            scope.launch {
                                // Find the thread first: an address Android can't use keeps you on this screen.
                                val id = viewModel.threadIdFor(address)
                                if (id == null) {
                                    android.widget.Toast.makeText(this@MainActivity, "That number doesn't look right", android.widget.Toast.LENGTH_LONG).show()
                                } else {
                                    viewModel.send(address, text, sub, image)
                                    screen = Screen.Thread(id, address)
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isDefault) handleIntent(intent) else pendingIntent = intent
    }

    private var pendingIntent: Intent?
        get() = nav.pendingIntent
        set(value) { nav.pendingIntent = value }

    /** Opened from a notification, a "send SMS" link in another app, or a share. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val threadFromNotification = intent.getLongExtra(EXTRA_THREAD_ID, -1)
        when {
            threadFromNotification >= 0 -> openThread(threadFromNotification, null, "")
            intent.action == ACTION_OPEN_UPCOMING || intent.getStringExtra(EXTRA_OPEN) == OPEN_UPCOMING ->
                screen = if (Prefs.get(this).isOn(Feature.UPCOMING)) Screen.Upcoming else Screen.Finance
            intent.action == Intent.ACTION_SENDTO || intent.action == Intent.ACTION_VIEW -> {
                val link = app.sandesh.core.SmsLink.parse(intent.data?.encodedSchemeSpecificPart)
                val address = link.recipients.joinToString(", ")
                val draft = intent.getStringExtra("sms_body") ?: intent.getStringExtra(Intent.EXTRA_TEXT) ?: link.body.orEmpty()
                if (!address.isNullOrBlank()) openThread(null, address, draft) else screen = Screen.New(draft)
            }
            intent.action == Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                @Suppress("DEPRECATION")
                val stream = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                screen = Screen.New(draft = text, image = stream)
            }
        }
    }

    /** The open chat, while the chat that replaces it is still being looked up. */
    private var leavingThread: Long? = null

    /** Whether [threadId]'s chat is only still composed: the screen has changed, or is about to. */
    private fun isLeaving(threadId: Long) = leavingThread == threadId || (screen as? Screen.Thread)?.threadId != threadId

    private fun openThread(threadId: Long?, address: String?, draft: String, back: Screen = Screen.Inbox, focusKey: String? = null) {
        val store = MessageStore(this)
        // From a notification, Android resumes the activity before the lookup below is done. That
        // must not mark the chat that was open as read.
        leavingThread = (screen as? Screen.Thread)?.threadId?.takeIf { it != threadId }
        lifecycleScope.launch {
            val (id, addr) = withContext(Dispatchers.IO) {
                runCatching {
                    when {
                        // Everyone in the thread, so a group chat opens as the group, and a chat
                        // with only messages we sent still has someone to reply to.
                        threadId != null -> threadId to store.addressOf(threadId)
                        else -> store.threadIdFor(address!!) to address
                    }
                }.getOrNull() ?: (-1L to "")
            }
            if (addr.isNotBlank() && id >= 0) {
                val open = (screen as? Screen.Thread)?.takeIf { it.threadId == id }
                val link = if (draft.isNotBlank()) (open?.link ?: 0) + 1 else open?.link ?: 0
                screen = Screen.Thread(id, addr, draft, back = back, focusKey = focusKey, link = link)
            } else if (draft.isNotBlank()) {
                screen = Screen.New(draft = draft)
            }
            // Still the same chat after all: if the activity has resumed, it is being read now.
            val stayed = leavingThread?.takeIf { it == (screen as? Screen.Thread)?.threadId }
            leavingThread = null
            if (stayed != null && lifecycle.currentState == Lifecycle.State.RESUMED) {
                VisibleChat.shown(stayed)
                viewModel.backInFront(stayed)
            }
        }
    }

    companion object {
        const val EXTRA_THREAD_ID = "thread_id"
        const val EXTRA_OPEN = "open"
        const val OPEN_UPCOMING = "upcoming"
        const val ACTION_OPEN_UPCOMING = "app.sandesh.action.OPEN_UPCOMING"
        const val ACTION_OPEN_THREAD = "app.sandesh.action.OPEN_THREAD"
    }
}
