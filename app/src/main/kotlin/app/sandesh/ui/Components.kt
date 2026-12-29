package app.sandesh.ui

import app.sandesh.byRegion
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sandesh.R
import app.sandesh.core.Category
import app.sandesh.core.Sender
import app.sandesh.core.SenderParser
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** A Material Symbols icon from res/drawable. */
@Composable
fun Sym(@DrawableRes id: Int, contentDescription: String?, modifier: Modifier = Modifier, tint: Color = androidx.compose.material3.LocalContentColor.current) =
    Icon(painterResource(id), contentDescription, modifier, tint)

@DrawableRes
fun Category.icon(): Int = when (this) {
    Category.PERSONAL -> R.drawable.sym_person
    Category.TRANSACTIONS -> R.drawable.sym_account_balance
    Category.OTP -> R.drawable.sym_password
    Category.PROMOTIONS -> R.drawable.sym_sell
}

/**
 * A round picture for a conversation: the person's initials on a colour picked
 * from their number (so it never changes), or an icon for banks, OTPs and offers.
 */
@Composable
fun Avatar(address: String, name: String, category: Category, size: Dp = 48.dp, group: Boolean = false) {
    val extra = LocalSandeshColors.current
    val sender = SenderParser.parse(address)
    val isPerson = sender is Sender.Person && !group
    val initials = if (isPerson) initialsOf(name) else null
    val (bg, fg) = when {
        isPerson || group -> extra.avatars[Math.floorMod(address.hashCode(), extra.avatars.size)]
        category == Category.TRANSACTIONS -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        category == Category.OTP -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    }
    Box(
        Modifier.size(size).clip(CircleShape).background(bg).clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        when {
            group -> Sym(R.drawable.sym_group, null, Modifier.size(size * 0.5f), fg)
            initials != null -> Text(
                initials, color = fg, fontWeight = FontWeight.SemiBold,
                fontSize = (size.value * 0.38f).sp, maxLines = 1,
            )
            isPerson -> Sym(R.drawable.sym_person, null, Modifier.size(size * 0.5f), fg)
            else -> Sym(category.icon(), null, Modifier.size(size * 0.5f), fg)
        }
    }
}

/** "Ravi Kumar" → "RK"; a bare phone number has no initials. */
fun initialsOf(name: String): String? {
    if (name.none { it.isLetter() }) return null
    val words = name.split(' ', '.', '-').filter { w -> w.firstOrNull()?.isLetter() == true }
    return words.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { null }
}

private val shortDayFmt = DateTimeFormatter.ofPattern("EEE", Locale.getDefault())
private val shortDateFmt = DateTimeFormatter.ofPattern(byRegion("d MMM", "MMM d"), Locale.getDefault())
private val shortDateYearFmt = DateTimeFormatter.ofPattern(byRegion("d MMM yyyy", "MMM d, yyyy"), Locale.getDefault())
private val fullDayFmt = DateTimeFormatter.ofPattern("EEEE", Locale.getDefault())
private val fullDateFmt = DateTimeFormatter.ofPattern(byRegion("d MMMM", "MMMM d"), Locale.getDefault())
private val fullDateYearFmt = DateTimeFormatter.ofPattern(byRegion("d MMMM yyyy", "MMMM d, yyyy"), Locale.getDefault())

/** "4:32 pm" today, "Yesterday", "Mon" this week, "3 Dec" this year, else "3 Dec 2025" (month first in the US). */
@Composable
fun shortTime(millis: Long): String {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val now = LocalDate.now(zone)
    val then = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(then, now)
    return when {
        days == 0L -> DateFormat.getTimeFormat(context).format(Date(millis))
        days == 1L -> "Yesterday"
        days in 2L..6L -> then.format(shortDayFmt)
        then.year == now.year -> then.format(shortDateFmt)
        else -> then.format(shortDateYearFmt)
    }
}

/** "Today", "Yesterday", "Monday", "3 December" or "3 December 2025": for dividers in a chat. */
fun dayLabel(millis: Long): String {
    val zone = ZoneId.systemDefault()
    val now = LocalDate.now(zone)
    val then = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(then, now)
    return when {
        days == 0L -> "Today"
        days == 1L -> "Yesterday"
        days in 2L..6L -> then.format(fullDayFmt)
        then.year == now.year -> then.format(fullDateFmt)
        else -> then.format(fullDateYearFmt)
    }
}

/** Calendar days from [a] to [b], ignoring the time of day. */
fun daysBetween(a: Calendar, b: Calendar): Int {
    val zone = a.timeZone.toZoneId()
    val da = Instant.ofEpochMilli(a.timeInMillis).atZone(zone).toLocalDate()
    val db = Instant.ofEpochMilli(b.timeInMillis).atZone(zone).toLocalDate()
    return ChronoUnit.DAYS.between(da, db).toInt()
}

/** A friendly, centred message for a list with nothing in it. */
@Composable
fun EmptyState(@DrawableRes icon: Int, title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 40.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Sym(icon, null, Modifier.size(44.dp), MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            body, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(48.dp))
    }
}
