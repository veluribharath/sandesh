package app.sandesh

import androidx.fragment.app.FragmentActivity
import app.sandesh.security.BalanceLock
import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import app.sandesh.data.Contacts
import app.sandesh.data.MessageStore
import app.sandesh.notify.Notifications
import app.sandesh.ui.ConversationListScreen
import app.sandesh.ui.ConversationScreen
import app.sandesh.ui.FinanceScreen
import app.sandesh.ui.InboxViewModel
import app.sandesh.ui.NewMessageScreen
import app.sandesh.ui.SandeshTheme
import app.sandesh.ui.SetupScreen
import app.sandesh.ui.SettingsScreen
import app.sandesh.ui.SpamScreen
import app.sandesh.ui.UpcomingScreen
import app.sandesh.ui.HomeNavigationBar
import app.sandesh.ui.activeSims
import app.sandesh.settings.Prefs
import app.sandesh.settings.Feature
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which screen is showing. Kept tiny on purpose: three screens don't need a navigation library. */
sealed interface Screen {
    data object Inbox : Screen
    data class Thread(val threadId: Long, val address: String, val draft: String = "", val focusKey: String? = null, val back: Screen = Inbox) : Screen
    data class New(val draft: String = "") : Screen
    data object Finance : Screen
    data object Upcoming : Screen
    data object Settings : Screen
    data object Spam : Screen
    data object RecentlyDeleted : Screen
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
}

// FragmentActivity (a ComponentActivity) so the fingerprint / PIN prompt can attach to it.
class MainActivity : FragmentActivity() {
    private val viewModel: InboxViewModel by viewModels()
    // Created during setup too, unlike InboxViewModel, which reads SMS as soon as it starts.
    private val nav: NavState by viewModels()
    // Lives in a view model, so it outlasts the activity being rebuilt (see NavState).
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
        // Until Sandesh is the default SMS app it can't read threads, so a link or
        // notification that arrives during setup waits until setup is done.
        // Only on a fresh start: when the activity is rebuilt (the phone turned, dark mode changed)
        // the intent it started with has been handled already, and must not reopen that chat.
        if (savedInstanceState == null) {
            if (isDefault) handleIntent(intent) else pendingIntent = intent
        }

        setContent {
            SandeshTheme {
                val askPermissions = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { Contacts.clearCache(); if (isDefault) viewModel.reload() }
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
                // Re-check when coming back: the user may have switched SMS apps in Settings.
                // Balances hide again whenever Sandesh leaves the screen.
                LifecycleEventEffect(Lifecycle.Event.ON_STOP) { BalanceLock.lock() }
                // Amounts hide again once the unlock runs out, on whichever tab is open (Finance and
                // Upcoming both read BalanceLock), so the timer lives here rather than in one screen.
                LaunchedEffect(BalanceLock.unlocked) {
                    if (BalanceLock.unlocked) { kotlinx.coroutines.delay(BalanceLock.remaining()); BalanceLock.lock() }
                }
                // While balances are on screen, keep them out of the Recents preview and screenshots:
                // Android takes that preview before ON_STOP, so locking on stop alone is too late.
                // Only then: chats and the inbox can still be screenshotted while unlocked.
                val balancesOnScreen = BalanceLock.unlocked && isDefault &&
                    (screen == Screen.Finance || (screen == Screen.Upcoming && Prefs.get(this@MainActivity).balanceLock))
                LaunchedEffect(balancesOnScreen) {
                    if (balancesOnScreen) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    isDefault = DefaultSmsApp.isDefault(this@MainActivity)
                    // The role may have gone away and come back while we were paused, emptying
                    // the list while we had no access. (Contact name changes are watched by the view model.)
                    val contactsAccessChanged = Contacts.refreshIfPermissionChanged(this@MainActivity)
                    if (isDefault) {
                        if (contactsAccessChanged) viewModel.reload() else viewModel.refreshOnResume()
                        viewModel.cleanUpOldOtps(); viewModel.checkBills()
                    }
                }

                if (!isDefault) {
                    SetupScreen(onMakeDefault = { askDefault.launch(DefaultSmsApp.requestIntent(this)) })
                    return@SandeshTheme
                }

                val scope = rememberCoroutineScope()
                val conversations by viewModel.conversations.collectAsState()
                val messages by viewModel.messages.collectAsState()
                val searchHits by viewModel.searchHits.collectAsState()
                val found by viewModel.found.collectAsState()
                val starred by viewModel.starred.collectAsState()
                val upcoming by viewModel.upcoming.collectAsState()
                val stars = remember { app.sandesh.data.Starred.get(this@MainActivity) }
                val pins = remember { app.sandesh.data.Pinned.get(this@MainActivity) }
                // A deleted chat's thread id can be reused by a new chat; it shouldn't arrive pinned.
                LaunchedEffect(conversations) { conversations?.let { list -> pins.retain(list.map { it.threadId }.toSet()) } }

                BackHandler(enabled = screen != Screen.Inbox) {
                    // Same as the arrow at the top: stop following the chat we're leaving.
                    if (screen is Screen.Thread) viewModel.close()
                    screen = (screen as? Screen.Thread)?.back ?: Screen.Inbox
                }
                val prefs = Prefs.get(this@MainActivity)
                // Turning scam filtering on or off re-sorts the inbox right away.
                LaunchedEffect(prefs.hideSpam, prefs.isOn(Feature.SPAM)) { viewModel.spamSettingsChanged(prefs.hideSpam, prefs.isOn(Feature.SPAM)) }
                // A switched-off feature's screen can't stay open.
                LaunchedEffect(prefs.isOn(Feature.UPCOMING)) {
                    // The Spam folder stays: chats the user moved there are still in it.
                    if (screen == Screen.Upcoming && !prefs.isOn(Feature.UPCOMING)) screen = Screen.Inbox
                }
                val toBin = prefs.isOn(Feature.RECENTLY_DELETED)
                // Where the Spam folder's back arrow goes: the inbox, or Settings when opened from there.
                var spamBack by remember { mutableStateOf<Screen>(Screen.Inbox) }
                var inboxNotice by remember { mutableStateOf<app.sandesh.ui.InboxNotice?>(null) }
                val nav: @Composable () -> Unit = { HomeNavigationBar(screen, prefs.isOn(Feature.UPCOMING)) { screen = it } }

                when (val s = screen) {
                    Screen.Inbox -> ConversationListScreen(
                        conversations = conversations,
                        searchHits = searchHits,
                        onSearch = viewModel::search,
                        onOpen = { screen = Screen.Thread(it.threadId, it.address) },
                        onCompose = { screen = Screen.New() },
                        bottomBar = nav,
                        onDeleteThreads = viewModel::deleteThreads,
                        onMarkRead = viewModel::markRead,
                        onMoveToCategory = viewModel::moveToCategory,
                        onUndoMove = viewModel::undoMove,
                        onMoveToSpam = { chats -> viewModel.reportSpam(chats.map { it.address }, chats.map { it.threadId }) },
                        onUndoSpam = viewModel::undoSpam,
                        notice = inboxNotice,
                        onNoticeShown = { inboxNotice = null },
                        onOpenSpam = { spamBack = Screen.Inbox; screen = Screen.Spam },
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
                        onOpenMessage = { m ->
                            val chat = conversations.orEmpty().firstOrNull { it.threadId == m.threadId }
                            screen = Screen.Thread(m.threadId, chat?.address ?: m.address, focusKey = m.key)
                        },
                    )
                    Screen.Spam -> {
                        LaunchedEffect(Unit) { app.sandesh.data.SpamFilter.get(this@MainActivity).markSeen() }
                        SpamScreen(
                        chats = conversations.orEmpty().filter { it.isSpam },
                        onBack = { screen = spamBack },
                        onOpen = { screen = Screen.Thread(it.threadId, it.address, back = Screen.Spam) },
                        onNotSpam = { viewModel.markNotSpam(listOf(it.address)) },
                        onUndoNotSpam = viewModel::undoSpam,
                        onDeleteAll = viewModel::deleteThreads,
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
                    Screen.Finance -> FinanceScreen(
                        onOpenThread = { id, address -> screen = Screen.Thread(id, address, back = Screen.Finance) },
                        askBeforeShowing = prefs.balanceLock,
                        bottomBar = nav,
                    )
                    Screen.Upcoming -> {
                        LaunchedEffect(Unit) { viewModel.loadUpcoming() }
                        UpcomingScreen(
                            data = upcoming,
                            showAmounts = !prefs.balanceLock || app.sandesh.security.BalanceLock.unlocked,
                            onOpenThread = { id -> openThread(id, null, "", back = Screen.Upcoming) },
                            // The statement SMS, in its bank chat, scrolled to and highlighted.
                            onOpenBill = { b -> if (b.threadId >= 0) openThread(b.threadId, null, "", back = Screen.Upcoming, focusKey = "s${b.messageId}") else screen = Screen.Finance },
                            bottomBar = nav,
                        )
                    }
                    Screen.Settings -> SettingsScreen(
                        prefs = prefs,
                        isDefaultSmsApp = isDefault,
                        sims = remember { activeSims(this@MainActivity) },
                        versionName = BuildConfig.VERSION_NAME,
                        bottomBar = nav,
                        onOpenSpam = { spamBack = Screen.Settings; screen = Screen.Spam },
                        onOpenRecentlyDeleted = { screen = Screen.RecentlyDeleted },
                    )
                    is Screen.Thread -> {
                        LaunchedEffect(s.threadId) { viewModel.open(s.threadId) }
                        ConversationScreen(
                            address = s.address,
                            messages = messages,
                            initialText = s.draft,
                            onBack = { viewModel.close(); screen = s.back },
                            onSend = { text, sub, image -> viewModel.send(s.address, text, sub, image) },
                            onDelete = { viewModel.delete(s.threadId); viewModel.close(); screen = Screen.Inbox },
                            onDeleteMessages = viewModel::deleteMessages,
                            onBlock = { viewModel.block(s.address, s.threadId); viewModel.close(); screen = Screen.Inbox },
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
            intent.action == Intent.ACTION_SEND ->
                screen = Screen.New(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
        }
    }

    private fun openThread(threadId: Long?, address: String?, draft: String, back: Screen = Screen.Inbox, focusKey: String? = null) {
        val store = MessageStore(this)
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
            if (addr.isNotBlank()) screen = Screen.Thread(id, addr, draft, back = back, focusKey = focusKey)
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
