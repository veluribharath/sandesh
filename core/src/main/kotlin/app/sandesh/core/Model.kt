package app.sandesh.core

/** One SMS as read from the phone's inbox. */
data class Sms(
    val id: Long,
    val address: String,
    val body: String,
    val timestampMillis: Long,
)

/** The four inbox tabs. */
enum class Category(val label: String) {
    PERSONAL("Personal"),
    TRANSACTIONS("Transactions"),
    OTP("OTPs"),
    PROMOTIONS("Promotions"),
}
