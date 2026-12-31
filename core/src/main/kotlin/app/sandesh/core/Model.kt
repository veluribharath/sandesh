package app.sandesh.core

/** One SMS as read from the phone's inbox. */
data class Sms(
    val id: Long,
    val address: String,
    val body: String,
    val timestampMillis: Long,
)

/**
 * The four inbox tabs. [label] is the name shown everywhere in the app, so a tab is renamed here.
 * Users' moves are saved under the constant's own name (`TRANSACTIONS`), which must never change.
 */
enum class Category(val label: String) {
    PERSONAL("Personal"),
    TRANSACTIONS("Updates"),
    OTP("OTPs"),
    PROMOTIONS("Deals");

    companion object {
        /** "Personal, Updates, OTPs and Deals", for sentences that name every tab. */
        val allLabels: String get() = entries.dropLast(1).joinToString(", ") { it.label } + " and " + entries.last().label
    }
}
