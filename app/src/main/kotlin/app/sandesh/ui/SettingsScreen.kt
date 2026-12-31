package app.sandesh.ui

import app.sandesh.security.rememberBalanceGate
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.sandesh.R
import app.sandesh.core.Category
import app.sandesh.data.Blocking
import app.sandesh.settings.Prefs
import app.sandesh.settings.TextSize
import app.sandesh.settings.ThemeMode
import app.sandesh.settings.NotifyMode
import app.sandesh.settings.OtpCleanup
import app.sandesh.settings.BillReminder
import app.sandesh.settings.Feature
import androidx.compose.material3.TextButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    prefs: Prefs,
    isDefaultSmsApp: Boolean,
    sims: List<Sim>,
    versionName: String,
    onOpenSpam: () -> Unit = {},
    onOpenRecentlyDeleted: () -> Unit = {},
    onOpenLicenses: () -> Unit = {},
    /** Sender names (HDFCBK) of the businesses the user blocked. */
    blockedBusinesses: List<String> = emptyList(),
    onUnblockBusiness: (String) -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { LargeTopAppBar(title = { Text("Settings") }, scrollBehavior = scroll) },
        bottomBar = bottomBar,
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Section("Appearance") {
                    Column(Modifier.padding(16.dp)) {
                        Label(R.drawable.sym_dark_mode, "Theme")
                        Spacer(Modifier.size(12.dp))
                        Segments(ThemeMode.entries, prefs.themeMode, { it.label }, prefs::updateThemeMode)
                    }
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                        Label(R.drawable.sym_format_size, "Text size")
                        Spacer(Modifier.size(12.dp))
                        Segments(TextSize.entries, prefs.textSize, { it.label }, prefs::updateTextSize)
                    }
                    if (Build.VERSION.SDK_INT >= 31) SwitchRow(
                        R.drawable.sym_palette, "Wallpaper colours",
                        "Match the colours of your phone's wallpaper",
                        prefs.dynamicColor, prefs::updateDynamicColor,
                    )
                }
            }
            item {
                Section("Notifications") {
                    Text(
                        "Choose how each kind of message tells you it has arrived. Advanced opens the phone's own settings for sound and vibration.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
                    )
                    Category.entries.forEach { c ->
                        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconBubble(c.icon())
                                Spacer(Modifier.width(16.dp))
                                Text(c.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                TextButton(onClick = { context.startSafely(channelSettings(context, c)) }) {
                                    Text("Advanced")
                                    Sym(R.drawable.sym_chevron_right, null, Modifier.size(18.dp))
                                }
                            }
                            Spacer(Modifier.size(8.dp))
                            Box(Modifier.padding(end = 8.dp)) {
                                Segments(NotifyMode.entries, prefs.notifyMode(c), { it.label }) { prefs.updateNotifyMode(c, it) }
                            }
                        }
                    }
                    Spacer(Modifier.size(8.dp))
                    SwitchRow(
                        R.drawable.sym_lock, "Hide text on lock screen",
                        "Show only \u201cNew message\u201d until the phone is unlocked",
                        prefs.hideOnLockScreen, prefs::updateHideOnLockScreen,
                    )
                    SwitchRow(
                        R.drawable.sym_content_copy, "Copy button for OTPs",
                        "Show the code and a Copy button in the notification",
                        prefs.otpCopyInNotification, prefs::updateOtpCopyInNotification,
                    )
                }
            }
            item {
                Section("Messages") {
                    if (sims.size > 1) SimRow(sims, prefs)
                    Column(Modifier.padding(16.dp)) {
                        Label(R.drawable.sym_password, "Delete old OTPs")
                        Text(
                            "Codes expire in minutes, so old OTP messages can go automatically.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 56.dp, top = 2.dp),
                        )
                        Spacer(Modifier.size(12.dp))
                        Segments(OtpCleanup.entries, prefs.otpCleanup, { it.label }, prefs::updateOtpCleanup)
                    }
                    if (prefs.isOn(Feature.SPAM)) {
                        SwitchRow(
                            R.drawable.sym_report, "Move likely scams to Spam",
                            "Fake KYC, electricity, prize and job texts from unknown numbers arrive silently in Spam. Nothing is deleted.",
                            prefs.hideSpam, prefs::updateHideSpam,
                        )
                    }
                    LinkRow(R.drawable.sym_report, "Spam", "See what was moved, or put it back", onOpenSpam)
                    if (prefs.isOn(Feature.RECENTLY_DELETED)) {
                        LinkRow(R.drawable.sym_restore_from_trash, "Recently deleted", "Put back chats deleted in the last 30 days", onOpenRecentlyDeleted)
                    }
                    if (blockedBusinesses.isNotEmpty()) BlockedBusinessesRow(blockedBusinesses, onUnblockBusiness)
                    LinkRow(R.drawable.sym_block, "Blocked numbers", "Review or unblock numbers") {
                        Blocking.manageIntent(context)?.let { context.startSafely(it) }
                    }
                    LinkRow(
                        R.drawable.sym_sms, "Default SMS app",
                        if (isDefaultSmsApp) "Sandesh is your default SMS app" else "Sandesh is not the default SMS app",
                    ) { context.startSafely(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
                }
            }
            item {
                Section("Finance") {
                    if (prefs.isOn(Feature.BILL_REMINDERS)) Column(Modifier.padding(16.dp)) {
                        Label(R.drawable.sym_notifications, "Card bill reminders")
                        Text(
                            "A reminder this many days before a credit card bill is due, and again on the day. Stops once a payment arrives.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 56.dp, top = 2.dp),
                        )
                        Spacer(Modifier.size(12.dp))
                        Segments(BillReminder.entries, prefs.billReminder, { it.label }) {
                            prefs.updateBillReminder(it)
                            app.sandesh.notify.BillReminders.refresh(context)
                        }
                    }
                    val gate = rememberBalanceGate()
                    SwitchRow(
                        R.drawable.sym_lock, "Ask before showing balances",
                        "Fingerprint, face or phone PIN. Balances hide again when you leave Sandesh or after 5 minutes.",
                        prefs.balanceLock,
                    ) { on -> if (on) prefs.updateBalanceLock(true) else gate { prefs.updateBalanceLock(false) } }
                }
            }
            item {
                Section("Try new features") {
                    Text(
                        "These are new and still being tried out. Turn one on to use it; turning it off hides it again and loses nothing.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
                    )
                    Feature.entries.forEach { f ->
                        val icon = when (f) {
                            Feature.BILL_REMINDERS -> R.drawable.sym_notifications
                            Feature.UPCOMING -> R.drawable.sym_event_upcoming
                            Feature.SPAM -> R.drawable.sym_report
                            Feature.STARS -> R.drawable.sym_star
                            Feature.RECENTLY_DELETED -> R.drawable.sym_restore_from_trash
                            Feature.PINS -> R.drawable.sym_push_pin
                            Feature.KEEP_PLACE -> R.drawable.sym_arrow_back
                            Feature.TIPS -> R.drawable.sym_lightbulb
                            Feature.HAPTICS -> R.drawable.sym_phone_android
                            Feature.FIXED_TABS -> R.drawable.sym_inbox
                        }
                        SwitchRow(icon, f.title, f.detail, prefs.isOn(f)) { on ->
                            prefs.setFeature(f, on)
                            if (f == Feature.BILL_REMINDERS) app.sandesh.notify.BillReminders.refresh(context)
                        }
                    }
                }
            }
            item { PrivacyCard() }
            item {
                Section("About") {
                    LinkRow(R.drawable.sym_info, "Open-source licenses", "Software that Sandesh is built with", onOpenLicenses)
                }
            }
            item {
                Text(
                    "Sandesh $versionName",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
        )
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column { content() }
        }
    }
}

@Composable
private fun Label(@DrawableRes icon: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBubble(icon)
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun IconBubble(@DrawableRes icon: Int) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).then(Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxSize()) {}
        Sym(icon, null, Modifier.size(22.dp), MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Segments(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, o ->
            SegmentedButton(
                selected = o == selected,
                onClick = { onSelect(o) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                modifier = Modifier.heightIn(min = 48.dp),
                icon = {},
                label = { Text(label(o), maxLines = 1) },
            )
        }
    }
}

@Composable
private fun SwitchRow(@DrawableRes icon: Int, title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBubble(icon)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun LinkRow(@DrawableRes icon: Int, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBubble(icon)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Sym(R.drawable.sym_chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The businesses the user blocked, with a way back for each. */
@Composable
private fun BlockedBusinessesRow(businesses: List<String>, onUnblock: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val names = businesses.map { app.sandesh.core.SenderNames.friendly(it) }.distinct()
    LinkRow(R.drawable.sym_block, "Blocked businesses", if (names.size <= 2) names.joinToString(", ") else "${names[0]}, ${names[1]} and ${names.size - 2} more") { open = true }
    if (open) androidx.compose.material3.AlertDialog(
        onDismissRequest = { open = false },
        icon = { Sym(R.drawable.sym_block, null) },
        title = { Text("Blocked businesses") },
        text = {
            LazyColumn {
                item {
                    Text("Their texts go to Spam without a sound. Only one-time codes and alerts about your account or money still reach you.")
                }
                items(businesses, key = { it }) { entity ->
                    val name = app.sandesh.core.SenderNames.friendly(entity)
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            if (name != entity) Text(entity, style = MaterialTheme.typography.bodyMedium)
                        }
                        TextButton(onClick = { if (businesses.size == 1) open = false; onUnblock(entity) }) { Text("Unblock") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } },
    )
}

@Composable
private fun SimRow(sims: List<Sim>, prefs: Prefs) {
    var open by remember { mutableStateOf(false) }
    val current = sims.firstOrNull { it.subId == prefs.defaultSim }
    Box {
        LinkRow(R.drawable.sym_sim_card, "Send messages from", current?.label ?: "Ask each time (first SIM)") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Ask each time (first SIM)") }, onClick = { prefs.updateDefaultSim(-1); open = false })
            sims.forEach { s ->
                DropdownMenuItem(text = { Text(s.label) }, onClick = { prefs.updateDefaultSim(s.subId); open = false })
            }
        }
    }
}

@Composable
private fun PrivacyCard() {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.Top) {
            Sym(R.drawable.sym_shield_lock, null, Modifier.size(32.dp), MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.width(16.dp))
            Column {
                Text("Private by design", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Spacer(Modifier.size(4.dp))
                Text(
                    "Sandesh has no internet access, so your messages can never leave this phone. " +
                        "Sorting, OTPs and Finance all work on the phone itself.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

private fun channelSettings(context: Context, c: Category): Intent =
    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, app.sandesh.notify.Notifications.channelId(c))

private fun Context.startSafely(intent: Intent) {
    runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
