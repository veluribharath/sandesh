package app.sandesh.core

/**
 * Sorts a US text into the four tabs. Used by [Classifier] in the US edition.
 *
 *  1. One-time codes first, whoever sent them.
 *  2. An ordinary number is a person, unless the text carries a business's marks ("Reply STOP to
 *     opt out", "Msg & data rates may apply"). When unsure it stays in Personal, where it's seen.
 *  3. Businesses go by their words. Bank holds money only: bank, card and payment-app alerts and
 *     bills. Offers and campaign texts go to Deals. Everything else that is useful (deliveries,
 *     appointments, prescriptions) goes to Personal rather than under a label that doesn't fit.
 */
internal object UsClassifier {
    private val opt = RegexOption.IGNORE_CASE

    private val optOut = Regex(
        """\b(?:reply|text|txt|send)\s+(?:help (?:or|for help,?) )?["'“]?(?:stop\s*(?:to|2|4|for|=)|(?-i:STOP))\b|\bstop\s*(?:2|=|to)\s*(?:end|quit|stop|cancel|opt|unsub\w*)|\bopt[- ]?out\b|\bunsubscribe\b|\b(?:msg|message)s?\s*(?:&|and|&amp;)\s*data\s+rates\b""", opt,
    )
    private val senderLabel = Regex("""^\s*(?:free\s?msg\b|[^:\n]{0,40}\b(?:bank|credit union|alerts?)\b[^:\n]{0,15}:)""", opt)

    private const val AMOUNT = """\$\s?\d[\d,]*(?:\.\d{1,2})?"""
    private val amount = Regex(AMOUNT)
    private val moneyMoved = Regex(
        """\b(purchase|charged?|transaction|withdraw(?:al|n)|withdrew|deposit(?:ed)?|debit(?:ed)?|credited|transfer(?:red)?|payment|paid|sent you|you received|paycheck|declined|refund(?:ed)?|autopay|auto pay)\b""", opt,
    )
    // Money that has already moved, so "$310.00 at DISCOUNT TIRE" is an alert and not an advert...
    private val alert = Regex(
        """\b(?:you (?:made|paid|spent|sent|received|earned|used)|sent you|(?:was|were|been|is) (?:made|used|approved|posted|processed|received|sent|deposited)|charged|declined|debited|credited|withdrawn|withdrew|withdrawal of|deposit of|transaction (?:of|with|at)|payment of|(?<!with )(?<!with an? )(?<!with any )purchase of)\b""", opt,
    )
    // ...unless the text is also selling something.
    private val pitch = Regex(
        """\d\s?% ?off\b|\$\d+ ?off\b|\bsave (?:up to )?(?:\$|\d+%)|\b(?:when you|if you (?:spend|use|make)|shop now|order now|buy now|apply (?:now|today)|limited[- ]time|ends (?:tonight|today|soon|sunday|monday)|last chance|pre-?approved|pre-?qualified|bonus offer|free gift|free shipping|promo code|use code|next purchase)\b""", opt,
    )
    private val account = Regex(
        """\b(?:available|current|account|low|minimum) balance\b|\bbalance (?:is|was|of|below|fell|dropped)\b|\bstatement (?:is )?(?:ready|available|balance)\b|\b(?:payment|bill|autopay|minimum payment|amount) (?:is |was |of \S+ is |of \S+ was )?(?:due|past due|received|scheduled|posted|processed|overdue)\b|\bbill of \$|\bbill is ready\b|\bdirect deposit\b|\bzelle\b|\b(?:card|account|acct)\s+(?:ending|ends)\b|\bdid you (?:attempt|make|authorize|use)\b|\b(?:suspicious|unusual|fraud)\b.{0,30}\b(?:activity|transaction|charge|alert)\b|\bfraud alert\b|\boverdra(?:ft|wn)\b""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val offer = Regex(
        """\d\s?% ?(?:off|cash ?back)|\$\d+ ?off\b|\bsave (?:up to )?(?:\$|\d+%)|\b(?:sale|bogo|buy one|coupons?|promo(?:tion)?s?|promo code|free shipping|free gift|shop (?:now|the|our|online|today)|order now|buy now|limited[- ]time|ends (?:tonight|today|soon|sunday|monday)|last chance|clearance|at checkout|flash|doorbusters?|deals?|early access|new arrivals?|just dropped|exclusive offer|special offer|pre-?approved|pre-?qualified|apply now|bonus offer|intro apr|refinance|gift with purchase|rewards? members?|giveaway|sweepstakes|discount|half off|happy hour|specials?|today only|free \w+ with|(?:this )?(?:week|month|weekend) only)\b""", opt,
    )
    private val update = Regex(
        """\b(?:has |was |is |been |now |have )?(?:shipped|delivered|out for delivery|arriving (?:today|tomorrow|soon|by)|on (?:its|the) way|ready for (?:pick-?up|collection))\b|\b(?:appointment|appt|reservation|prescription|rx|refill|flight|boarding|gate change|your driver|your ride|your table|outage|power (?:has been )?restored|school (?:closed|closing|delay)|early dismissal|class(?:es)? (?:is|are) cancell?ed|evacuation|severe weather)\b""", opt,
    )
    private val campaign = Regex(
        """\b(?:donat(?:e|ion|ions|ing)|chip in|rush \$|pitch in|actblue|winred|democrats?|republicans?|gop|maga|congress(?:man|woman|ional)?|senat(?:e|or)|governor|candidate|endorse[ds]?|ballot|campaign|super pac|midterms?|polling place|early voting)\b""", opt,
    )

    fun classify(address: String, body: String): Category {
        val sender = UsSender.of(address)
        if (sender == UsSender.GROUP) return Category.PERSONAL
        if (looksLikeOtp(sender, body)) return Category.OTP
        if (!isBusiness(sender, body)) return Category.PERSONAL

        val isOffer = offer.containsMatchIn(body)
        val isUpdate = update.containsMatchIn(body)
        val isMoney = account.containsMatchIn(body) || (amount.containsMatchIn(body) && moneyMoved.containsMatchIn(body))
        val isAlert = isMoney && amount.containsMatchIn(body) && alert.containsMatchIn(body) && !pitch.containsMatchIn(body)
        return when {
            campaign.containsMatchIn(body) && !isUpdate && !(isAlert && !hasOptOut(body)) && !UsShortCodes.isBank(address) -> Category.PROMOTIONS
            isOffer && !isUpdate && !isAlert -> Category.PROMOTIONS
            isUpdate && !UsShortCodes.isBank(address) -> Category.PERSONAL
            isMoney || UsShortCodes.isBank(address) -> Category.TRANSACTIONS
            // "New Air Max colors are here. nike.com/xyz Reply STOP to opt out"
            optOut.containsMatchIn(body) && UsLinks(body).any -> Category.PROMOTIONS
            SenderParser.parse(address) is Sender.Agent -> Category.PROMOTIONS
            else -> Category.PERSONAL
        }
    }

    fun looksLikeOtp(sender: UsSender, body: String): Boolean = when (sender) {
        UsSender.GROUP -> false
        UsSender.TRUSTED -> UsOtp.extract(body) != null
        else -> UsOtp.looksLikeOtpFromNumber(body)
    }

    fun hasOptOut(body: String): Boolean = optOut.containsMatchIn(body)

    private fun isBusiness(sender: UsSender, body: String): Boolean = when (sender) {
        UsSender.TRUSTED, UsSender.NAME, UsSender.TOLL_FREE -> true
        else -> hasOptOut(body) || senderLabel.containsMatchIn(body)
    }
}
