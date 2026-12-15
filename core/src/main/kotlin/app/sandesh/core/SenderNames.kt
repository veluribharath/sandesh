package app.sandesh.core

/**
 * Friendly names for common Indian SMS sender headers: "HDFCBK" reads as "HDFC Bank".
 * Unknown headers are shown as they are.
 */
object SenderNames {
    private val names = mapOf(
        "HDFCBK" to "HDFC Bank", "HDFCBN" to "HDFC Bank", "HDFCCC" to "HDFC Bank Card",
        "ICICIB" to "ICICI Bank", "ICICIT" to "ICICI Bank", "ICICIC" to "ICICI Bank Card",
        "SBIINB" to "SBI", "SBIUPI" to "SBI UPI", "SBIN" to "SBI", "SBMSMS" to "SBI", "CBSSBI" to "SBI",
        "SBIPSG" to "SBI", "ATMSBI" to "SBI ATM", "SBICRD" to "SBI Card", "SBIATM" to "SBI ATM",
        "AXISBK" to "Axis Bank", "AXISBN" to "Axis Bank", "KOTAKB" to "Kotak Bank", "KOTAKM" to "Kotak Bank",
        "PNBSMS" to "PNB", "BOIIND" to "Bank of India", "BOBTXN" to "Bank of Baroda", "BOBSMS" to "Bank of Baroda",
        "CANBNK" to "Canara Bank", "UNIONB" to "Union Bank", "IDFCFB" to "IDFC First Bank", "YESBNK" to "Yes Bank",
        "INDUSB" to "IndusInd Bank", "FEDBNK" to "Federal Bank", "AUBANK" to "AU Bank", "IOBCHN" to "Indian Overseas Bank",
        "CENTBK" to "Central Bank", "UCOBNK" to "UCO Bank", "SCBANK" to "Standard Chartered", "HSBCIN" to "HSBC",
        "AMEXIN" to "American Express", "PAYTMB" to "Paytm", "PHONPE" to "PhonePe", "GPAY" to "Google Pay",
        "AMAZON" to "Amazon", "AMAZNP" to "Amazon Pay", "FLPKRT" to "Flipkart", "MYNTRA" to "Myntra",
        "SWIGGY" to "Swiggy", "ZOMATO" to "Zomato", "JIOINF" to "Jio", "JIOPAY" to "Jio", "AIRTEL" to "Airtel",
        "VFVIND" to "Vi", "VICARE" to "Vi", "BSNLIN" to "BSNL", "IRCTCI" to "IRCTC", "UIDAI" to "Aadhaar (UIDAI)",
        "EPFOHO" to "EPFO", "LICIND" to "LIC", "APOLLO" to "Apollo", "OLACAB" to "Ola", "UBERIN" to "Uber",
    )

    // Made-up senders for screenshots, so store images show no real bank's or shop's name.
    private val screenshotNames = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** For screenshot tests only: friendly names for made-up sender headers. */
    fun registerForScreenshots(extra: Map<String, String>) {
        extra.forEach { (header, name) -> screenshotNames[header.uppercase()] = name }
    }

    fun friendly(entity: String): String = entity.uppercase().let { names[it] ?: screenshotNames[it] } ?: entity
}
