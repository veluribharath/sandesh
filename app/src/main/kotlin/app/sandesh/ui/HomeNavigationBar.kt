package app.sandesh.ui

import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.sandesh.Edition
import app.sandesh.R
import app.sandesh.Screen

/** Messages, Upcoming, Finance (India only) and Settings: big, labelled buttons along the bottom. */
@Composable
fun HomeNavigationBar(current: Screen, showUpcoming: Boolean = false, onSelect: (Screen) -> Unit) {
    NavigationBar {
        listOfNotNull(
            Triple(Screen.Inbox, "Messages", R.drawable.sym_chat to R.drawable.sym_chat_fill),
            Triple(Screen.Finance, "Finance", R.drawable.sym_currency_rupee to R.drawable.sym_currency_rupee).takeIf { Edition.hasFinance },
            Triple(Screen.Settings, "Settings", R.drawable.sym_settings to R.drawable.sym_settings_fill),
        ).let { if (showUpcoming) it.take(1) + Triple(Screen.Upcoming, "Upcoming", R.drawable.sym_event_upcoming to R.drawable.sym_event_upcoming) + it.drop(1) else it }
            .forEach { (screen, label, icons) ->
            val selected = current == screen
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(screen) },
                icon = { Sym(if (selected) icons.second else icons.first, null) },
                label = { Text(label) },
            )
        }
    }
}
