package app.sandesh.core

/** What money was spent on, guessed from the merchant or UPI id in a bank SMS. */
enum class SpendCategory(val label: String) {
    FOOD("Food"),
    SHOPPING("Shopping"),
    BILLS("Bills & recharge"),
    HEALTH("Health"),
    TRAVEL("Travel & fuel"),
    CASH("Cash"),
    PEOPLE("Sent to people"),
    OTHER("Other"),
}

object SpendCategorizer {
    private val rules = listOf(
        SpendCategory.FOOD to "swiggy|zomato|domino|pizza|mcdonald|kfc|burger|restaurant|cafe|hotel|bakery|sweets|eatfit|blinkit|zepto|instamart|bigbasket|dunzo|starbucks|haldiram",
        SpendCategory.SHOPPING to "amazon|flipkart|myntra|ajio|meesho|nykaa|dmart|reliance ?(retail|digital|trends|smart)|tata ?cliq|croma|lifestyle|pantaloon|decathlon|ikea|jiomart|snapdeal|lenskart|tanishq",
        SpendCategory.BILLS to "jio|airtel|vodafone|\\bvi\\b|bsnl|recharge|electricity|bescom|tneb|msedcl|tata ?power|adani|torrent|bses|water|gas|indane|bharat ?gas|hp ?gas|broadband|act ?fibernet|dth|tata ?play|dish ?tv|insurance|\\blic\\b|premium|bill ?desk|billpay|\\bemi\\b|loan",
        SpendCategory.HEALTH to "apollo|pharma|medical|medplus|chemist|hospital|clinic|diagnostic|\\blabs?\\b|1mg|netmeds|pharmeasy|practo|health|dental",
        SpendCategory.TRAVEL to "irctc|uber|\\bola\\b|rapido|redbus|makemytrip|goibibo|indigo|air ?india|vistara|akasa|metro|fastag|toll|petrol|fuel|hpcl|bpcl|iocl|indian ?oil|shell|parking|cleartrip|yatra",
    ).map { (c, p) -> c to Regex(p, RegexOption.IGNORE_CASE) }

    // A UPI id that looks like a person's: a phone number, or a name, at a bank handle.
    private val personVpa = Regex("""^([6-9]\d{9}|[a-z][a-z.]{2,})(\d*)@(ok\w+|ybl|ibl|axl|paytm|upi|apl|icici|sbi|hdfcbank|axisbank|kotak|yesbank|idfcbank|pnb|boi|barodampay)$""", RegexOption.IGNORE_CASE)

    fun categorize(tx: Transaction): SpendCategory {
        if (tx.mode == Mode.ATM) return SpendCategory.CASH
        val who = tx.counterparty.orEmpty()
        rules.firstOrNull { (_, r) -> r.containsMatchIn(who) }?.let { return it.first }
        if (tx.mode == Mode.UPI && personVpa.matches(who)) return SpendCategory.PEOPLE
        return SpendCategory.OTHER
    }

    /** "APOLLO PHARMACY" → "Apollo Pharmacy", "swiggy@icici" → "Swiggy"; other UPI ids stay as they are. */
    fun displayName(counterparty: String): String {
        val vpaName = counterparty.substringBefore('@', "")
        val base = if (vpaName.isNotEmpty() && rules.any { (_, r) -> r.containsMatchIn(vpaName) }) vpaName else counterparty
        if (base.contains('@')) return base
        return if (base == base.uppercase() && base.length > 4) {
            base.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        } else base.replaceFirstChar { it.uppercase() }
    }
}
