package app.sandesh.core

import java.time.LocalDate

enum class TripKind { TRAIN, FLIGHT, PARCEL }

enum class ParcelStatus(val label: String) {
    ORDERED("Ordered"), SHIPPED("On the way"), OUT_FOR_DELIVERY("Out for delivery"), DELIVERED("Delivered"), CANCELLED("Cancelled"),
}

/**
 * A train or flight booking, or a parcel, read from one SMS. Several SMS about the same booking
 * (same PNR, order or tracking number) are folded together with [merge].
 */
data class Trip(
    val kind: TripKind,
    val key: String,
    val date: LocalDate? = null,   // journey date, or expected delivery date
    val time: String? = null,      // departure time, "19:20"
    val from: String? = null,      // station or airport code
    val to: String? = null,
    val number: String? = null,    // train "12627", flight "6E 2134"
    val pnr: String? = null,
    val seats: String? = null,     // "S5 32, S5 33", "WL 12"
    val travelClass: String? = null,
    val status: String? = null,    // "Chart prepared", "Waitlist 12", "Cancelled"
    val carrier: String? = null,   // "IndiGo", "Amazon"
    val item: String? = null,      // what's in the parcel, when the SMS says
    val parcel: ParcelStatus? = null,
) {
    val cancelled: Boolean get() = status == "Cancelled" || parcel == ParcelStatus.CANCELLED

    /** [newer] wins where it says something; older details fill the gaps. */
    fun merge(newer: Trip): Trip = Trip(
        kind = kind, key = key,
        date = newer.date ?: date, time = newer.time ?: time, from = newer.from ?: from, to = newer.to ?: to,
        number = newer.number ?: number, pnr = newer.pnr ?: pnr, seats = newer.seats ?: seats,
        travelClass = newer.travelClass ?: travelClass, status = newer.status ?: status,
        carrier = newer.carrier ?: carrier, item = newer.item ?: item, parcel = newer.parcel ?: parcel,
    )
}

/** Reads IRCTC tickets, airline bookings and shop/courier delivery SMS. Unknown formats are skipped. */
object TripParser {
    private val opt = RegexOption.IGNORE_CASE

    // Trains (IRCTC): "PNR:4521367890,TRN:12627,DOJ:15-12-26,SL,SBC-NDLS,DP:19:20, AMIT+1,S5 32,S5 33"
    private val trainPnr = Regex("""\bPNR\s*(?:no\.?|number)?\s*[:\-]?\s*(\d{10})\b""", opt)
    private val trainNo = Regex("""\b(?:TRN|train|trn\.?\s*no)\s*(?:no\.?)?\s*[:\-]?\s*(\d{5})\b""", opt)
    private val doj = Regex("""\b(?:DOJ|Dt|date of journey|journey date|JD)\s*[:\-]?\s*([0-9A-Za-z][0-9A-Za-z \-/]{4,12}\d)""", opt)
    private val stationPair = Regex("""(?:,|\b(?i:frm|from)\s+)\s*([A-Z]{2,5})\s*(?:-|\bto\b)\s*([A-Z]{2,5})\b""")
    private val departure = Regex("""\b(?:DP|Dep(?:arture)?|departs?(?:\s+at)?|ETD)\s*[:\-]?\s*(\d{1,2}[:.]\d{2})""", opt)
    private val trainClass = Regex("""[,\s](1A|2A|3A|3E|SL|CC|EC|2S|FC)(?=[,\s])""")
    private val berth = Regex("""\b((?:[A-Z]{1,2}\d{1,2})\s*,?\s*\d{1,3}|(?:WL|RLWL|PQWL|GNWL|RAC|RQWL)\s*\d+)\b""")
    private val chart = Regex("""chart\s+prepared""", opt)
    private val multiSpace = Regex("""\s+""")
    private val wlPrefix = Regex("""^(WL|RLWL|PQWL|GNWL|RAC|RQWL)\s*""")
    private val cnfWord = Regex("""\bCNF\b""")
    private val willBeDelivered = Regex("""will be delivered""", opt)

    // Flights: "IndiGo PNR: X7YB2K. 6E 2134 DEL-BOM, 18 Dec 2026, 06:15"
    private val airlines = mapOf(
        "6E" to "IndiGo", "AI" to "Air India", "IX" to "Air India Express", "SG" to "SpiceJet", "QP" to "Akasa Air",
        "UK" to "Vistara", "I5" to "AIX Connect", "G8" to "Go First", "9I" to "Alliance Air",
        "EK" to "Emirates", "QR" to "Qatar Airways", "EY" to "Etihad", "SQ" to "Singapore Airlines", "LH" to "Lufthansa", "BA" to "British Airways",
    )
    private val flightNo = Regex("""\b(${airlines.keys.joinToString("|")})[\s-]?(\d{2,4})\b""")
    private val flightPnr = Regex("""\b(?:PNR|booking (?:ref(?:erence)?|id)|confirmation(?: code)?)\s*(?:no\.?|is)?\s*[:\-]?\s*([A-Z0-9]{6})\b""", opt)
    private val airportPair = Regex("""\b([A-Z]{3})\s*(?:-|–|→|\bto\b)\s*([A-Z]{3})\b""")
    private val flightWords = Regex("""\b(flight|airlines?|boarding|web check-?in|indigo|air india|spicejet|akasa|vistara)\b""", opt)
    private val time = Regex("""\b(\d{1,2}[:.]\d{2})\s*(?:hrs|am|pm)?\b""", opt)

    // Parcels
    private val shops = mapOf(
        "AMAZON" to "Amazon", "AMZNIN" to "Amazon", "AMZSHP" to "Amazon", "FLPKRT" to "Flipkart", "FKRT" to "Flipkart", "FLIPKT" to "Flipkart",
        "MYNTRA" to "Myntra", "MEESHO" to "Meesho", "AJIO" to "AJIO", "NYKAA" to "Nykaa", "BIGBKT" to "BigBasket", "JIOMRT" to "JioMart",
        "DLHVRY" to "Delhivery", "DELHVY" to "Delhivery", "BLUDRT" to "Blue Dart", "BLDART" to "Blue Dart", "EKARTL" to "Ekart", "EKART" to "Ekart",
        "SHDWFX" to "Shadowfax", "DTDCIN" to "DTDC", "DTDC" to "DTDC", "XPBEES" to "XpressBees", "INDPST" to "India Post", "IPOST" to "India Post",
    )
    private val shopWords = Regex("""\b(amazon|flipkart|myntra|meesho|ajio|nykaa|delhivery|blue ?dart|ekart|shadowfax|dtdc|xpressbees|india post|speed post)\b""", opt)
    private val delivered = Regex("""\b(?:has been|was|is|got)\s+delivered\b|^delivered\b|\bdelivered:|\bsuccessfully delivered\b""", opt)
    private val outForDelivery = Regex("""\bout for delivery\b|\barriving today\b|\bwill be delivered today\b""", opt)
    private val shipped = Regex("""\b(shipped|dispatched|in transit|on the way|picked up|arriving|will be delivered|expected (?:delivery|by)|delivery by)\b""", opt)
    private val ordered = Regex("""\b(order (?:is )?(?:placed|confirmed)|thank(?:s| you) for (?:your )?order(?:ing)?|we have received your order)\b""", opt)
    private val cancelledWords = Regex("""\b(cancelled|canceled|cancellation)\b""", opt)
    private val orderId = Regex("""\b(?:order\s*(?:id|no\.?|number|#)?|ord(?:er)?\s*#)\s*[:#]?\s*([A-Z0-9][A-Z0-9-]{6,24})\b""", opt)
    private val awb = Regex("""\b(?:AWB|tracking\s*(?:id|no\.?|number)|shipment\s*(?:id|no\.?)?|consignment\s*(?:no\.?)?)\s*[:#]?\s*([A-Z0-9]{8,20})\b""", opt)
    private val itemEnd = """\s*([^.,:\n]{3,48}?)(?=\s+(?:has|have|is|are|was|were|will|with|from|worth)\b|\s+order id|[.,\n]|$)"""
    private val itemNamed = Regex("""(?:package (?:with|containing)|your (?:\w+ )?(?:order|package|item) (?:for|of))$itemEnd""", opt)
    private val itemLead = Regex("""^(?:shipped|delivered|out for delivery|arriving today|arriving \w+):$itemEnd""", opt)
    private val expected = Regex(
        """\b(?:arriving|arrives|expected (?:delivery )?(?:by|on)|delivery by|deliver(?:ed)? (?:by|on)|will be delivered (?:by|on)?)\s*:?\s*(today|tomorrow|(?:mon|tue|wed|thu|fri|sat|sun)[a-z]*,?(?:\s+[0-9A-Za-z, ]{3,16})?|\d{1,2}[^.\n]{0,14})""",
        opt,
    )

    fun parse(address: String, body: String, receivedOn: LocalDate): Trip? {
        val sender = SenderParser.parse(address)
        if (sender is Sender.Business && sender.type == MessageType.PROMOTIONAL) return null
        if (OtpExtractor.looksLikeOtp(body) && !trainPnr.containsMatchIn(body)) return null
        return train(body, receivedOn) ?: flight(body, receivedOn) ?: parcel(sender, body, receivedOn)
    }

    private fun train(body: String, near: LocalDate): Trip? {
        val pnr = trainPnr.find(body)?.groupValues?.get(1) ?: return null
        val number = trainNo.find(body)?.groupValues?.get(1)
        val date = doj.find(body)?.groupValues?.get(1)?.let { SmsDates.parse(it, near) }
        if (number == null && date == null && !cancelledWords.containsMatchIn(body)) return null
        val stations = stationPair.find(body)
        val seats = berth.findAll(body).map { it.value.replace(multiSpace, " ").replace(wlPrefix, "$1 ") }
            .distinct().toList()
        val waitlisted = seats.firstOrNull { it.contains("WL") }
        val status = when {
            cancelledWords.containsMatchIn(body) -> "Cancelled"
            waitlisted != null -> "Waitlist ${waitlisted.filter(Char::isDigit)}"
            seats.any { it.startsWith("RAC") } -> "RAC"
            chart.containsMatchIn(body) -> "Chart prepared"
            seats.isNotEmpty() || cnfWord.containsMatchIn(body) -> "Confirmed"
            else -> null
        }
        return Trip(
            kind = TripKind.TRAIN, key = "pnr:$pnr", date = date,
            time = departure.find(body)?.groupValues?.get(1)?.replace('.', ':'),
            from = stations?.groupValues?.get(1), to = stations?.groupValues?.get(2),
            number = number, pnr = pnr,
            seats = seats.filterNot { it.contains("WL") || it.startsWith("RAC") }.takeIf { it.isNotEmpty() }?.joinToString(", "),
            travelClass = trainClass.find(body)?.groupValues?.get(1),
            status = status, carrier = "IRCTC",
        )
    }

    private fun flight(body: String, near: LocalDate): Trip? {
        val fno = flightNo.find(body)
        val pnr = flightPnr.findAll(body).map { it.groupValues[1] }.firstOrNull { p -> p.any(Char::isLetter) && p.any(Char::isDigit) || p.all(Char::isLetter) }
        if (fno == null && pnr == null) return null
        if (!flightWords.containsMatchIn(body) && (fno == null || pnr == null)) return null
        val route = airportPair.findAll(body).firstOrNull { m -> m.groupValues[1] != m.groupValues[2] && m.groupValues[1] != "PNR" }
        val carrier = fno?.groupValues?.get(1)?.let { airlines[it] }
            ?: airlines.values.firstOrNull { body.contains(it, ignoreCase = true) }
        val number = fno?.let { "${it.groupValues[1]} ${it.groupValues[2]}" }
        val timeText = departure.find(body)?.groupValues?.get(1) ?: time.find(body)?.groupValues?.get(1)
        return Trip(
            kind = TripKind.FLIGHT, key = "flight:" + (pnr ?: number!!),
            date = SmsDates.parse(body.replace(flightNo, " "), near),
            time = timeText?.replace('.', ':'),
            from = route?.groupValues?.get(1), to = route?.groupValues?.get(2),
            number = number, pnr = pnr, carrier = carrier,
            status = if (cancelledWords.containsMatchIn(body)) "Cancelled" else null,
        )
    }

    private fun parcel(sender: Sender, body: String, near: LocalDate): Trip? {
        // A friend saying "it's shipped from Amazon" is a chat, not a parcel update.
        if (sender is Sender.Person) return null
        val shop = (sender as? Sender.Business)?.entity?.let { e -> shops.entries.firstOrNull { e.startsWith(it.key) || e == it.key }?.value }
            // An RCS chat is the shop itself: "AJIO Luxe" is AJIO.
            ?: (sender as? Sender.Agent)?.name?.let { n -> shops.values.firstOrNull { n.startsWith(it, ignoreCase = true) } }
            ?: shopWords.find(body)?.value?.let { w ->
                val compact = w.lowercase().replace(" ", "")
                when (compact) {
                    "bluedart" -> "Blue Dart"
                    "speedpost" -> "India Post"
                    else -> shops.values.firstOrNull { it.equals(w, ignoreCase = true) } ?: w.replaceFirstChar(Char::uppercase)
                }
            }
            ?: return null
        val status = when {
            cancelledWords.containsMatchIn(body) -> ParcelStatus.CANCELLED
            delivered.containsMatchIn(body) && !willBeDelivered.containsMatchIn(body) -> ParcelStatus.DELIVERED
            outForDelivery.containsMatchIn(body) -> ParcelStatus.OUT_FOR_DELIVERY
            shipped.containsMatchIn(body) -> ParcelStatus.SHIPPED
            ordered.containsMatchIn(body) -> ParcelStatus.ORDERED
            else -> return null
        }
        val id = awb.find(body)?.groupValues?.get(1) ?: orderId.find(body)?.groupValues?.get(1)?.takeIf { it.any(Char::isDigit) }
        val what = (itemNamed.find(body) ?: itemLead.find(body))?.groupValues?.get(1)?.trim()?.takeIf { w -> w.any(Char::isLetter) && !w.startsWith("your", ignoreCase = true) }
        val date = when (status) {
            ParcelStatus.OUT_FOR_DELIVERY, ParcelStatus.DELIVERED -> near
            else -> expected.find(body)?.groupValues?.get(1)?.let { w ->
                SmsDates.parse(w, near) ?: SmsDates.relative(w.trim().substringBefore(',').substringBefore(' '), near)
            }
        }
        val key = "parcel:" + (id ?: "$shop:${what?.lowercase() ?: near}")
        return Trip(kind = TripKind.PARCEL, key = key, date = date, carrier = shop, item = what, parcel = status, number = id)
    }
}

/** One booking or parcel as the Upcoming list shows it: all its SMS folded together. */
data class UpcomingTrip(val trip: Trip, val lastUpdate: Long, val threadId: Long)

object Upcoming {
    data class Sighting(val trip: Trip, val receivedAt: Long, val receivedOn: LocalDate, val threadId: Long)

    /**
     * Trips still ahead of [today] (or undated ones from the last few days) and parcels not yet
     * delivered, soonest first. Delivered or cancelled parcels stay for the day; stale ones go.
     */
    fun collect(sightings: List<Sighting>, today: LocalDate): List<UpcomingTrip> =
        sightings.sortedBy { it.receivedAt }.groupBy { it.trip.key }.mapNotNull { (_, list) ->
            val trip = list.drop(1).fold(list.first().trip) { acc, s -> acc.merge(s.trip) }
            val last = list.last()
            val keep = when (trip.kind) {
                TripKind.TRAIN, TripKind.FLIGHT -> trip.date?.let { !it.isBefore(today) } ?: !last.receivedOn.isBefore(today.minusDays(3))
                TripKind.PARCEL -> when (trip.parcel) {
                    ParcelStatus.DELIVERED, ParcelStatus.CANCELLED -> !last.receivedOn.isBefore(today)
                    else -> !last.receivedOn.isBefore(today.minusDays(14))
                }
            }
            if (keep) UpcomingTrip(trip, last.receivedAt, last.threadId) else null
        }.sortedWith(compareBy<UpcomingTrip> { it.trip.date ?: today }.thenBy { it.lastUpdate })
}
