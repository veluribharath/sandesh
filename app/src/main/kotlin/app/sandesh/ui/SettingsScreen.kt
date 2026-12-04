package app.sandesh.ui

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    prefs: Prefs,
    isDefaultSmsApp: Boolean,
    sims: List<Sim>,
    versionName: String,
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
                    SwitchRow(
                        R.drawable.sym_content_copy, "Copy button for OTPs",
                        "Show the code and a Copy button in the notification",
                        prefs.otpCopyInNotification, prefs::updateOtpCopyInNotification,
                    )
                    listOf(
                        Category.PERSONAL to "Sound and pop-up",
                        Category.OTP to "Sound and pop-up",
                        Category.TRANSACTIONS to "Sound",
                        Category.PROMOTIONS to "Silent",
                    ).forEach { (c, default) ->
                        LinkRow(c.icon(), c.label, default) {
                            context.startSafely(channelSettings(context, c))
                        }
                    }
                }
            }
            item {
                Section("Messages") {
                    if (sims.size > 1) SimRow(sims, prefs)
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
                    SwitchRow(
                        R.drawable.sym_account_balance_wallet, "Show balances when Finance opens",
                        "Off keeps amounts hidden until you tap Show balances",
                        prefs.showBalances, prefs::updateShowBalances,
                    )
                }
            }
            item { PrivacyCard() }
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
