package app.sandesh.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sandesh.R
import app.sandesh.core.Bill
import app.sandesh.core.ParcelStatus
import app.sandesh.core.Trip
import app.sandesh.core.TripKind
import app.sandesh.core.UpcomingTrip
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What the Upcoming screen lists: card bills to pay, journeys and parcels, soonest first. */
data class UpcomingData(val bills: List<Bill>, val trips: List<UpcomingTrip>)

private sealed interface Entry {
    val date: LocalDate
    data class BillEntry(val bill: Bill) : Entry { override val date get() = bill.dueDate }
    data class TripEntry(val t: UpcomingTrip, override val date: LocalDate) : Entry
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpcomingScreen(
    data: UpcomingData?,
    showAmounts: Boolean,
    onOpenThread: (threadId: Long) -> Unit,
    onOpenBill: (Bill) -> Unit,
    bottomBar: @Composable () -> Unit = {},
    today: LocalDate = LocalDate.now(),
) {
    // A small pinned title, so the first card starts right at the top instead of under a tall header.
    Scaffold(
        topBar = { androidx.compose.material3.TopAppBar(title = { Text("Upcoming") }) },
        bottomBar = bottomBar,
    ) { padding ->
        val entries = data?.let { d ->
            (d.bills.filter { !it.paid && !it.dueDate.isBefore(today) && it.daysLeft(today) <= 31 }.map { Entry.BillEntry(it) } +
                d.trips.map { Entry.TripEntry(it, it.trip.date ?: today) }).sortedBy { it.date }
        }
        when {
            entries == null -> Box(Modifier.fillMaxSize().padding(padding)) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
            entries.isEmpty() -> EmptyState(
                R.drawable.sym_event_upcoming, "Nothing coming up",
                "Card bills, train and flight tickets, and parcels on their way show up here, read from your SMS on this phone.",
                Modifier.padding(padding),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val groups = entries.groupBy { group(it.date, today) }
                groups.forEach { (title, list) ->
                    item(key = "h$title") {
                        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 4.dp, top = 8.dp))
                    }
                    items(list, key = { e -> if (e is Entry.BillEntry) "b" + e.bill.accountKey else "t" + (e as Entry.TripEntry).t.trip.key }) { e ->
                        when (e) {
                            is Entry.BillEntry -> BillCard(e.bill, today, showAmounts) { onOpenBill(e.bill) }
                            is Entry.TripEntry -> TripCard(e.t.trip, today) { onOpenThread(e.t.threadId) }
                        }
                    }
                }
            }
        }
    }
}

private fun group(date: LocalDate, today: LocalDate): String {
    val days = ChronoUnit.DAYS.between(today, date)
    return when {
        days <= 0 -> "Today"
        days == 1L -> "Tomorrow"
        days < 7 -> "This week"
        else -> "Later"
    }
}

private val dayFmt = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)

private fun whenText(date: LocalDate, today: LocalDate): String = when (val d = ChronoUnit.DAYS.between(today, date)) {
    0L -> "Today"
    1L -> "Tomorrow"
    else -> if (d in 2..6) "In $d days · ${date.format(dayFmt)}" else date.format(dayFmt)
}

@Composable
private fun BillCard(bill: Bill, today: LocalDate, showAmount: Boolean, onClick: () -> Unit) {
    val left = bill.daysLeft(today)
    val urgent = left <= 1
    val colors = MaterialTheme.colorScheme
    UpcomingCard(
        date = bill.dueDate,
        icon = R.drawable.sym_credit_card,
        title = "${bill.name} card bill" + (bill.last4?.let { " ··$it" } ?: ""),
        lines = listOf(
            (if (showAmount) bill.amount.inr() else "₹ ••••") + " to pay",
            "Pay by " + bill.dueDate.format(dayFmt),
        ),
        status = when (left) { 0L -> "Due today"; 1L -> "Due tomorrow"; else -> "Due in $left days" },
        statusColor = if (urgent) colors.error else colors.tertiary,
        onClick = onClick,
    )
}

@Composable
private fun TripCard(t: Trip, today: LocalDate, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val from = t.from
    val to = t.to
    val route = if (from != null && to != null) "${Places.name(from)} → ${Places.name(to)}" else null
    when (t.kind) {
        TripKind.TRAIN -> UpcomingCard(
            date = t.date, icon = R.drawable.sym_train,
            title = listOfNotNull(t.number?.let { "Train $it" } ?: "Train", route).joinToString(" · "),
            lines = listOfNotNull(
                listOfNotNull(t.date?.let { whenText(it, today) }, t.time?.let { "Departs $it" }).joinToString(" · ").ifEmpty { null },
                listOfNotNull(t.travelClass, t.seats).joinToString(" · ").ifEmpty { null },
                t.pnr?.let { "PNR $it" },
            ),
            status = t.status,
            statusColor = when {
                t.cancelled || t.status?.startsWith("Waitlist") == true -> colors.error
                else -> LocalSandeshColors.current.moneyIn
            },
            onClick = onClick,
        )
        TripKind.FLIGHT -> UpcomingCard(
            date = t.date, icon = R.drawable.sym_flight,
            title = listOfNotNull(listOfNotNull(t.carrier, t.number).joinToString(" ").ifEmpty { "Flight" }, route).joinToString(" · "),
            lines = listOfNotNull(
                listOfNotNull(t.date?.let { whenText(it, today) }, t.time?.let { "Departs $it" }).joinToString(" · ").ifEmpty { null },
                t.pnr?.let { "PNR $it" },
            ),
            status = t.status,
            statusColor = colors.error,
            onClick = onClick,
        )
        TripKind.PARCEL -> UpcomingCard(
            date = t.date, icon = R.drawable.sym_local_shipping,
            title = t.item ?: t.carrier?.let { "Parcel from $it" } ?: "Parcel",
            lines = listOfNotNull(
                t.carrier?.takeIf { t.item != null },
                when (t.parcel) {
                    ParcelStatus.DELIVERED, ParcelStatus.CANCELLED -> null
                    ParcelStatus.OUT_FOR_DELIVERY -> "Arriving today"
                    else -> t.date?.let { "Expected " + whenText(it, today).replaceFirstChar(Char::lowercase) }
                },
            ),
            status = t.parcel?.label,
            statusColor = when (t.parcel) {
                ParcelStatus.DELIVERED -> LocalSandeshColors.current.moneyIn
                ParcelStatus.CANCELLED -> colors.error
                else -> colors.tertiary
            },
            onClick = onClick,
        )
    }
}

@Composable
private fun UpcomingCard(
    date: LocalDate?,
    @DrawableRes icon: Int,
    title: String,
    lines: List<String>,
    status: String?,
    statusColor: Color,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.Top) {
            DateBadge(date)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Sym(icon, null, Modifier.size(20.dp), colors.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                lines.forEach { line ->
                    Spacer(Modifier.height(2.dp))
                    Text(
                        line,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = if ("••••" in line) Modifier.semantics { contentDescription = "Amount hidden" } else Modifier,
                    )
                }
                if (status != null) {
                    Spacer(Modifier.height(8.dp))
                    Surface(color = statusColor.copy(alpha = 0.14f), shape = CircleShape) {
                        Text(status, style = MaterialTheme.typography.labelLarge, color = statusColor,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
            }
        }
    }
}

private val badgeDayFmt = DateTimeFormatter.ofPattern("EEE", Locale.getDefault())
private val badgeMonthFmt = DateTimeFormatter.ofPattern("MMM", Locale.getDefault())

/** A small calendar page: weekday, day and month, easy to take in at a glance. */
@Composable
private fun DateBadge(date: LocalDate?) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.widthIn(min = 52.dp).clip(MaterialTheme.shapes.medium).background(colors.primaryContainer).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (date == null) {
            Sym(R.drawable.sym_schedule, "Date not known", Modifier.padding(vertical = 10.dp), colors.onPrimaryContainer)
        } else {
            Text(date.format(badgeDayFmt).uppercase(), style = MaterialTheme.typography.labelSmall, color = colors.onPrimaryContainer)
            Text("${date.dayOfMonth}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = colors.onPrimaryContainer)
            Text(date.format(badgeMonthFmt).uppercase(), style = MaterialTheme.typography.labelSmall, color = colors.onPrimaryContainer)
        }
    }
}

/** Friendly names for the busiest station and airport codes; anything else shows as its code. */
object Places {
    private val names = mapOf(
        "NDLS" to "New Delhi", "NZM" to "H. Nizamuddin", "DLI" to "Old Delhi", "SBC" to "Bengaluru", "YPR" to "Yesvantpur", "SMVB" to "Bengaluru SMVT",
        "MAS" to "Chennai Central", "MS" to "Chennai Egmore", "MMCT" to "Mumbai Central", "CSMT" to "Mumbai CSMT", "LTT" to "Mumbai LTT", "BDTS" to "Bandra Terminus",
        "HWH" to "Howrah", "SDAH" to "Sealdah", "SC" to "Secunderabad", "HYB" to "Hyderabad", "KCG" to "Kacheguda", "PUNE" to "Pune", "ADI" to "Ahmedabad",
        "BZA" to "Vijayawada", "VSKP" to "Visakhapatnam", "TPTY" to "Tirupati", "MYS" to "Mysuru", "ERS" to "Ernakulam", "TVC" to "Thiruvananthapuram",
        "CBE" to "Coimbatore", "MDU" to "Madurai", "LKO" to "Lucknow", "CNB" to "Kanpur", "BSB" to "Varanasi", "PNBE" to "Patna", "JP" to "Jaipur", "BPL" to "Bhopal", "NGP" to "Nagpur",
        "DEL" to "Delhi", "BOM" to "Mumbai", "BLR" to "Bengaluru", "MAA" to "Chennai", "HYD" to "Hyderabad", "CCU" to "Kolkata", "PNQ" to "Pune", "AMD" to "Ahmedabad",
        "GOI" to "Goa", "GOX" to "Goa (Mopa)", "COK" to "Kochi", "TRV" to "Thiruvananthapuram", "VTZ" to "Visakhapatnam", "VGA" to "Vijayawada", "TIR" to "Tirupati",
        "JAI" to "Jaipur", "PAT" to "Patna", "IXC" to "Chandigarh", "SXR" to "Srinagar", "DXB" to "Dubai", "SIN" to "Singapore", "LHR" to "London",
    )
    fun name(code: String): String = names[code] ?: code
}
