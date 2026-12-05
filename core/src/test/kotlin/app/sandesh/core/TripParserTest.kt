package app.sandesh.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TripParserTest {
    private val dec4 = LocalDate.of(2026, 12, 4) // a Friday
    private fun parse(address: String, body: String) = TripParser.parse(address, body, dec4)

    @Test fun irctcTicket() {
        val t = parse("AD-IRCTCI-S", "PNR:4521367890,TRN:12627,DOJ:15-12-26,SL,SBC-NDLS,DP:19:20,\nAMIT KUMAR+1,S5 32,S5 33,\nFare:1245,C Fee:17.7+PG CHGS")!!
        assertEquals(TripKind.TRAIN, t.kind)
        assertEquals("4521367890", t.pnr)
        assertEquals("12627", t.number)
        assertEquals(LocalDate.of(2026, 12, 15), t.date)
        assertEquals("SBC", t.from); assertEquals("NDLS", t.to)
        assertEquals("19:20", t.time)
        assertEquals("SL", t.travelClass)
        assertEquals("S5 32, S5 33", t.seats)
        assertEquals("Confirmed", t.status)
    }

    @Test fun irctcWaitlistAndChart() {
        val wl = parse("AD-IRCTCI-S", "PNR:4521367890,TRN:12627,DOJ:15-12-26,3A,SBC-NDLS,DP:19:20,P1-WL 12")!!
        assertEquals("Waitlist 12", wl.status)
        val chart = parse("VM-IRCTCI", "PNR-2345678901 Trn:12951 Dt:20-12-2026 Frm MMCT to NDLS Cls:3A P1-B2,24 Chart Prepared")!!
        assertEquals("Chart prepared", chart.status)
        assertEquals("MMCT", chart.from); assertEquals("NDLS", chart.to)
        assertEquals("B2,24".replace(",", ","), chart.seats?.replace(" ", ""))
        assertEquals(LocalDate.of(2026, 12, 20), chart.date)
    }

    @Test fun flights() {
        val a = parse("JM-INDIGO-S", "Booking confirmed! IndiGo PNR: X7YB2K. 6E 2134 DEL-BOM, 18 Dec 2026, 06:15. Web check-in opens 48 hrs before departure.")!!
        assertEquals(TripKind.FLIGHT, a.kind)
        assertEquals("X7YB2K", a.pnr)
        assertEquals("6E 2134", a.number)
        assertEquals("IndiGo", a.carrier)
        assertEquals("DEL", a.from); assertEquals("BOM", a.to)
        assertEquals(LocalDate.of(2026, 12, 18), a.date)
        assertEquals("06:15", a.time)

        val b = parse("AX-AIRIND-S", "Air India: Your flight AI 101 from DEL to BOM on 22-Dec-26 departs at 14:30. PNR ABC123.")!!
        assertEquals("AI 101", b.number)
        assertEquals("ABC123", b.pnr)
        assertEquals(LocalDate.of(2026, 12, 22), b.date)
        assertEquals("14:30", b.time)
    }

    @Test fun parcels() {
        val shipped = parse("AX-AMAZON-S", "Shipped: Boat Airdopes 141 will be delivered by Sun, 6 Dec. Track: amzn.in/d/xyz")!!
        assertEquals(TripKind.PARCEL, shipped.kind)
        assertEquals(ParcelStatus.SHIPPED, shipped.parcel)
        assertEquals("Amazon", shipped.carrier)
        assertEquals("Boat Airdopes 141", shipped.item)
        assertEquals(LocalDate.of(2026, 12, 6), shipped.date)

        val out = parse("AX-AMAZON-S", "Out for delivery: Your package with Boat Airdopes 141 will be delivered today by 9 PM.")!!
        assertEquals(ParcelStatus.OUT_FOR_DELIVERY, out.parcel)
        assertEquals(dec4, out.date)
        assertEquals(shipped.key, out.key) // same parcel, no order id: matched by item

        val fk = parse("VM-FLPKRT-S", "Your Flipkart order for Philips Trimmer with Order ID OD123456789012345 has been shipped and will be delivered by Tue, Dec 08.")!!
        assertEquals("Flipkart", fk.carrier)
        assertEquals("Philips Trimmer", fk.item)
        assertEquals("parcel:OD123456789012345", fk.key)
        assertEquals(LocalDate.of(2026, 12, 8), fk.date)

        val done = parse("VM-FLPKRT-S", "Delivered: Your Flipkart order OD123456789012345 for Philips Trimmer was delivered. Rate your experience.")!!
        assertEquals(ParcelStatus.DELIVERED, done.parcel)
        assertEquals(fk.key, done.key)

        val courier = parse("VK-DLHVRY-S", "Your shipment AWB 1234567890123 from Meesho is out for delivery today.")!!
        assertEquals("Delhivery", courier.carrier)
        assertEquals("parcel:1234567890123", courier.key)
    }

    @Test fun notTrips() {
        assertNull(parse("JD-AMAZON-P", "Great Indian Festival! Order now and get it delivered by tomorrow. Shop now"))
        assertNull(parse("+919876543210", "Reached Hyderabad safely. Will call you in the evening."))
        assertNull(parse("+919876543210", "Appa your Amazon order has been shipped, it will be delivered by Sunday"))
        assertNull(parse("AX-HDFCBK-S", "Rs.2,450.00 debited from A/c XX1234 to VPA amazon@apl on 04-12-26."))
        assertNull(parse("AX-AMAZON-S", "123456 is your Amazon OTP. Do not share it with anyone."))
    }

    @Test fun upcomingFoldsAndFilters() {
        val day = 86_400_000L
        fun s(body: String, sender: String, at: Long, on: LocalDate = dec4) = Upcoming.Sighting(TripParser.parse(sender, body, on)!!, at, on, 1)
        val list = Upcoming.collect(
            listOf(
                s("PNR:4521367890,TRN:12627,DOJ:15-12-26,3A,SBC-NDLS,DP:19:20,P1-WL 12", "AD-IRCTCI-S", 1),
                s("PNR:4521367890,TRN:12627,DOJ:15-12-26,3A,SBC-NDLS,DP:19:20,P1-B2,24", "AD-IRCTCI-S", 2), // confirmed later
                s("PNR:1111111111,TRN:12951,DOJ:01-12-26,SL,MMCT-NDLS", "AD-IRCTCI-S", 0, LocalDate.of(2026, 11, 25)), // already travelled
                s("Shipped: Boat Airdopes 141 will be delivered by Sun, 6 Dec.", "AX-AMAZON-S", 3),
                s("Delivered: Your package with Kettle was delivered.", "AX-AMAZON-S", -2 * day, dec4.minusDays(2)), // old
            ),
            dec4,
        )
        assertEquals(listOf(TripKind.PARCEL, TripKind.TRAIN), list.map { it.trip.kind })
        val train = list.last().trip
        assertEquals("Confirmed", train.status)
        assertEquals("B2,24", train.seats?.replace(" ", ""))
        assertEquals("19:20", train.time)
    }
}
