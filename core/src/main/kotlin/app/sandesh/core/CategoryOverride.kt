package app.sandesh.core

/**
 * The user's own choice of tab for one sender, which beats the rules.
 *
 * [keepOtps]: new messages that look like codes still go to OTPs, so moving a bank
 * from Deals to Updates doesn't stop its OTPs from showing with a Copy
 * button. It's false when the user moved the sender *out of* OTPs, because then the
 * rules were wrong about its codes.
 */
data class CategoryOverride(val category: Category, val keepOtps: Boolean = true) {
    /** How it's saved on the phone: `TRANSACTIONS` or `TRANSACTIONS;nootp`. */
    fun encode(): String = if (keepOtps) category.name else "${category.name};$NO_OTP"

    companion object {
        private const val NO_OTP = "nootp"

        /** The override for moving a chat that's in [from] to [to]. */
        fun moving(from: Category, to: Category) = CategoryOverride(to, keepOtps = from != Category.OTP)

        fun decode(s: String?): CategoryOverride? {
            if (s.isNullOrBlank()) return null
            val parts = s.split(';')
            val category = Category.entries.firstOrNull { it.name == parts[0] } ?: return null
            return CategoryOverride(category, keepOtps = NO_OTP !in parts.drop(1))
        }
    }
}

/**
 * One stable name per sender, so a choice made for one chat also covers that
 * sender's future messages.
 *
 *  - Business headers keep only the entity: `AX-HDFCBK-S` and `VM-HDFCBK-T` are the
 *    same bank, whatever operator or message-type it came through.
 *  - Phone numbers keep their last 10 digits, so `+91 98765 43210` and `9876543210` match.
 *  - Group chats are their members' keys, sorted.
 */
object SenderKey {
    fun of(address: String): String =
        address.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map(::one)
            .distinct()
            .sorted()
            .joinToString(",")

    private fun one(address: String): String = when (val s = SenderParser.parse(address)) {
        is Sender.Business -> "biz:${s.entity}"
        is Sender.Person -> "tel:${s.number.filter { it.isDigit() }.takeLast(10)}"
        is Sender.Agent -> "rbm:${s.id.substringBefore('@')}"
        is Sender.Unknown -> "raw:${s.raw.lowercase().filterNot { it.isWhitespace() || it == '-' }}"
    }
}

/**
 * Every sender the user has moved, keyed by [SenderKey]. Pure logic: the app keeps a
 * copy on the phone and saves each change this returns.
 */
class CategoryOverrides(initial: Map<String, CategoryOverride> = emptyMap()) {
    private val map = java.util.concurrent.ConcurrentHashMap(initial)

    val size get() = map.size

    fun forAddress(address: String): CategoryOverride? = map[SenderKey.of(address)]

    fun classify(address: String, body: String): Category =
        Classifier.classify(address, body, forAddress(address))

    /**
     * Moves each chat (address and the tab it's in now) to [to], or back to the
     * rules when [to] is null. Returns what each changed sender had before, for undo.
     */
    fun move(chats: Collection<Pair<String, Category>>, to: Category?): Map<String, CategoryOverride?> {
        val before = LinkedHashMap<String, CategoryOverride?>()
        chats.forEach { (address, from) ->
            val key = SenderKey.of(address)
            if (key.isEmpty() || key in before) return@forEach
            before[key] = map[key]
            if (to == null) map.remove(key) else map[key] = CategoryOverride.moving(from, to)
        }
        return before
    }

    /** Puts back what [move] returned. */
    fun restore(before: Map<String, CategoryOverride?>) {
        before.forEach { (key, old) -> if (old == null) map.remove(key) else map[key] = old }
    }

    operator fun get(key: String): CategoryOverride? = map[key]
}
