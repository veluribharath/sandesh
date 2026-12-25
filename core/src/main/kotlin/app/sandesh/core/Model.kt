package app.sandesh.core

/** One SMS as read from the phone's inbox. */
data class Sms(
    val id: Long,
    val address: String,
    val body: String,
    val timestampMillis: Long,
)

/** The four inbox tabs. */
enum class Category(private val indiaLabel: String, private val usLabel: String = indiaLabel) {
    PERSONAL("Personal"),
    TRANSACTIONS("Bank"),
    // "OTP" is everyday English in India; Americans say "code".
    OTP("OTPs", "Codes"),
    PROMOTIONS("Deals");

    val label: String get() = if (Region.isUs) usLabel else indiaLabel
}
