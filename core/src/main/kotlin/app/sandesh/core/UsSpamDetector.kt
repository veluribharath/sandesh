package app.sandesh.core

/**
 * Spots the common US text scams: fake unpaid tolls and DMV notices, undeliverable packages, bank
 * and account "security" alerts, tax refunds, prizes, day-rate job offers, loan and house-buying
 * pitches. Used by [SpamDetector] in the US edition.
 *
 * Each needs a scam story *and* a way to act on it (a link that isn't the real company's, a number
 * to call, "reply Y"). Flagged chats move to Spam silently, so a wrong guess can hide something that
 * matters. When a text could just as well be genuine it is left alone. That is why "Hi, are we still
 * on for golf?" and "Hi Mom, this is my new number" are not flagged, although scammers send both.
 */
internal object UsSpamDetector {
    private val opts = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private fun rx(s: String) = Regex(s, opts)

    private val phoneToCall = rx("""\b(?:call|contact|dial|text|phone|reach)\b.{0,60}(?<!\d)(?:\+?1[\s.-]?)?\(?[2-9]\d{2}\)?[\s.-]?\d{3}[\s.-]?\d{4}(?!\d)""")
    private val replyYesNo = rx("""\breply\b.{0,20}\b(?:yes|no|y|n|1|2)\b""")
    private val movesToChat = rx("""\b(?:whats\s?app|telegram|signal app)\b""")

    // iPhones switch off links from strangers, so scammers ask for a reply that turns them back on.
    private val activateLink = rx("""\breply\b.{0,15}\b(?:y|yes|1)\b.{0,80}\b(?:exit|close|re-?open|open|activate|copy)\b.{0,60}\b(?:link|safari|browser|message|text|sms|it) ?(?:again|\b)\b""")

    private val toll = rx("""\btolls?\b(?![\s-]?free)|\be-?z[\s-]?pass\b|\b(?:sunpass|fastrak|txtag|turnpike|peach pass)\b""")
    private val owed = rx("""\b(?:unpaid|outstanding|overdue|past[- ]due|balance|invoice|violation|owe|final (?:notice|reminder)|unresolved|settle)\b""")
    private val threat = rx("""\b(?:late fees?|penalt(?:y|ies)|suspen(?:d|ded|sion)|legal action|prosecut\w+|final (?:notice|reminder)|avoid|immediately|collections?|registration|credit score|within \d+ hours?|by (?:today|tomorrow))\b""")
    private val motor = rx("""\b(?:dmv|department of (?:motor )?vehicles?|vehicle registration|driver'?s? licen[sc]e|driving privileges|traffic (?:ticket|violation|citation|offen[sc]e)|parking (?:ticket|violation|citation|invoice))\b""")

    private val carrier = rx("""\b(?:usps|u\.s\. ?p\.s|us postal|u\.s\. post(?:al)?|postal service|post office|ups|fedex|dhl|customs)\b""")
    private val parcel = rx("""\b(?:package|parcel|shipment|delivery)\b""")
    private val parcelProblem = rx("""\b(?:held|on hold|pending|undeliverable|re-?deliver\w*|reschedule|returned|suspended|failed|unsuccessful|warehouse|incomplete|incorrect|invalid|missing|unpaid|unable to|could ?n[o']t be|cannot be|can'?t be)\b""")
    private val addressOrFee = rx("""\b(?:(?:incomplete|incorrect|invalid|missing|wrong|update|confirm|verify|unclear)\b.{0,30}\b(?:address|zip|house number|street)|address\b.{0,30}\b(?:incomplete|incorrect|invalid|missing|unclear)|(?:shipping|customs|delivery|redelivery|import|handling) (?:fee|charge|duty|duties))\b""")

    private val bank = rx("""\bchase\s*(?:bank|fraud|alert|card|account|online|security|verification|code|:)|\b(?:wells ?fargo|bank of america|bofa|capital one|citi ?bank|citi (?:alert|card|fraud)|u\.?s\.? bank|truist|pnc|td bank|navy federal|usaa|zelle (?:payment|transfer)|card services)\b""")
    private val service = rx("""\b(?:apple ?(?:id|pay|account)|i-?cloud|netflix|paypal|venmo|cash ?app|amazon|coinbase|facebook|instagram|microsoft|walmart|costco|your (?:bank|debit|credit|checking) ?(?:card|account))\b""")
    private val accountTrouble = rx("""\b(?:locked|suspen(?:d|ded|sion)|restrict(?:ed|ion)|limited|disabled|deactivated|on hold|unusual|suspicious|unauthori[sz]ed|fraud\w*|verify|declined|expired|attempt(?:ed)?|did you|authori[sz]e|flagged|pending|compromised|new (?:device|sign-?in|log-?in)|sign-?in from)\b""")
    private val fakeInvoice = rx("""\b(?:you sent|payment of|renew(?:al|ed|s)?|subscription|invoice|order|charged?|purchase|protection plan|geek squad|norton|mcafee|antivirus)\b.{0,120}\$\s?\d|\$\s?\d[\d,.]*.{0,80}\b(?:renew(?:al|ed)?|subscription|invoice|charged?|purchase|geek squad|norton|mcafee|antivirus)\b""")
    private val notYou = rx("""\b(?:not you|wasn'?t you|did(?: not|n'?t)(?: you)?|cancel|dispute|unauthori[sz]ed|refund|stop this)\b""")

    private val benefits = rx("""\b(?:irs|tax refund|tax (?:credit|rebate|relief)|stimulus|relief (?:check|payment)|rebate check|doge (?:check|dividend)|unclaimed (?:money|funds|property)|social security|ssa|medicare|economic impact)\b""")
    private val claim = rx("""\b(?:claim|eligible|approved|pending|verify|confirm|unclaimed|suspended|process(?:ed|ing)?|submit|about to be|owed|on hold)\b""")
    private val court = rx("""\b(?:(?:bench|arrest|active|federal) warrant|missed jury duty|jury duty\b.{0,40}\bfail\w*|failure to appear|(?:will|to) arrest you|lawsuit (?:has been |was )?filed against you)\b""")

    private val won = rx("""\b(?:you(?:'ve|’ve| have)? (?:just )?won|(?:you(?:'ve|’ve| have)?|number (?:was|has)) (?:been )?(?:randomly )?(?:selected|chosen)|claim your (?:free |\$\S+ )?(?:prize|reward|gift|winnings|cash)|lucky winner|you are (?:a|the|our) winner)\b""")
    private val prize = rx("""\b(?:gift ?card|prize|reward|cash|iphone|ipad|sweepstakes|giveaway|winnings|free)\b|\$\s?\d""")

    private val job = rx("""\b(?:job|position|role|hiring|recruit\w*|vacanc(?:y|ies)|work(?:ing)? from home|part[- ]?time|resume|opportunity|human resources|hr (?:manager|from|department))\b""")
    private val dayRate = rx("""\$\s?\d[\d,]*(?:\s?(?:-|–|to)\s?\$?\d[\d,]*)?\s*(?:usd\s*)?(?:per|a|/|each|every)?\s*(?:day|daily)\b|\b(?:daily|per day)\b.{0,25}\$\s?\d""")
    private val tooEasy = rx("""\b(?:remote|online|from home|no experience|flexible|part[- ]?time|indeed|linkedin|ziprecruiter|your resume|\d+\s?(?:-|to)\s?\d+ (?:minutes|mins|hours) (?:a|per) day|paid training)\b""")
    private val taskJob = rx("""\b(?:rate|rating|review(?:ing)?|like|optimi[sz]e)\b.{0,25}\b(?:apps?|products?|hotels?|videos?|merchants?|restaurants?|listings?)\b""")
    private val earn = rx("""\b(?:earn|pay|paid|income|salary|commission)\b""")

    private val loan = rx("""\byou(?:'re|’re|r)?\b.{0,30}\b(?:pre-?approved|approved|pre-?qualif\w+|qualify|eligible)\b.{0,60}\b(?:loans?|funding|line of credit|cash advance|debt)\b|\b(?:loan|debt|student loan) (?:relief|forgiveness|consolidation)\b|\bloan\b.{0,40}\bno credit check\b""")
    private val houseBuyer = rx("""\bcash offer\b.{0,60}\b(?:house|home|property|land)\b|\b(?:house|home|property|land)\b.{0,60}\bcash offer\b|\b(?:buy(?:ing)?|purchas(?:e|ing)|sell(?:ing)?|offer (?:on|for))\b.{0,25}\b(?:house|home|property|land)\b.{0,15}\b(?:at|on) \d{1,6} \w+""")
    private val buyerPitch = rx("""\bcash offer (?:for|on) your\b|\b(?:consider|accept|want|interested in|get) (?:a|our|my) cash offer\b|\b(?:buy(?:ing)?|purchas(?:e|ing))\b.{0,15}\byour (?:house|home|property|land)\b""")
    private val warranty = rx("""\b(?:car|auto|vehicle|extended|home) warranty\b""")
    private val invest = rx("""\b(?:crypto\w*|bitcoin|btc|stocks?|trading|forex|invest\w*)\b.{0,100}\b(?:signals?|vip|group|guaranteed|returns?|profits?|mentor|analyst|insider)\b|\b(?:vip|group)\b.{0,60}\b(?:crypto\w*|bitcoin|stocks?|trading|forex|invest\w*)\b""")
    private val urgentOrExpiring = rx("""\b(?:expir\w+|final (?:notice|reminder)|last chance|coverage (?:ends|lapsed))\b""")
    private val urgent = rx("""\b(?:immediately|urgent(?:ly)?|tonight|within (?:12|24|48) ?(?:hrs?|hours?)|last (?:warning|chance|reminder)|final (?:notice|reminder|warning)|act now|right away)\b""")

    fun check(address: String, body: String): SpamVerdict? {
        val sender = UsSender.of(address)
        if (sender == UsSender.GROUP) return null
        val links = UsLinks(body)

        // Carriers vet short codes, and real banks say "your card is locked" from theirs. Only a link
        // that pretends to be someone else, or a scam story behind a throwaway address, counts there.
        if (sender == UsSender.TRUSTED) {
            links.imitates?.takeIf { links.risky }?.let { return SpamVerdict("Link pretends to be $it") }
            return if (links.risky && !UsClassifier.hasOptOut(body)) story(sender, body, links)?.let { SpamVerdict("$it, with a suspicious link") } else null
        }

        val isCode = UsClassifier.looksLikeOtp(sender, body)
        // Scammers send a made-up code with "Not you? Call us". A real one may give a help line too, so
        // from a toll-free number it must also name a big bank or service, which text from short codes.
        val callIfNotYou = phoneToCall.containsMatchIn(body) && notYou.containsMatchIn(body)
        if (isCode && callIfNotYou && (sender != UsSender.TOLL_FREE || bank.containsMatchIn(body) || service.containsMatchIn(body))) return SpamVerdict("Fake security code that asks you to call")
        // A real code must never go missing.
        if (isCode && !links.risky && links.imitates == null) return null

        if (activateLink.containsMatchIn(body)) return SpamVerdict("Asks you to reply so its link works")
        story(sender, body, links)?.let { return SpamVerdict(it) }
        links.imitates?.let { return SpamVerdict("Link pretends to be $it") }
        if (links.risky) return SpamVerdict("Has a suspicious link")
        if (links.shortened && urgent.containsMatchIn(body) && !UsClassifier.hasOptOut(body)) return SpamVerdict("Urgent message with a hidden link")
        return null
    }

    private fun story(sender: UsSender, body: String, links: UsLinks): String? {
        infix fun Regex.on(s: String) = containsMatchIn(s)
        val badLink = links.unofficial
        // Real companies' toll-free lines do say "call us", so a number to call only counts from others.
        val call = sender != UsSender.TOLL_FREE && phoneToCall on body
        val answer = replyYesNo on body
        val chat = links.chat || movesToChat on body
        val anyHook = badLink || call || answer || chat
        // A shop that signs its texts "Reply STOP" gets the benefit of the doubt on prizes.
        val signed = UsClassifier.hasOptOut(body)

        return when {
            toll on body && owed on body && threat on body && (badLink || call || answer) -> "Fake unpaid toll notice"
            motor on body && threat on motor.replace(body, " ") && (badLink || (owed on body && call)) -> "Fake DMV or traffic fine"
            badLink && ((carrier on body && parcelProblem on body && (parcel on body || addressOrFee on body)) || (parcel on body && addressOrFee on body)) ->
                "Fake package delivery problem"
            // The big banks always text from short codes, never from an ordinary number.
            bank on body && accountTrouble on body && (badLink || call || (answer && sender != UsSender.TOLL_FREE)) -> "Pretends to be your bank"
            service on body && accountTrouble on body && (badLink || call) -> "Fake account security alert"
            fakeInvoice on body && notYou on body && phoneToCall on body && !signed -> "Fake charge that asks you to call"
            court on body && (badLink || call) -> "Fake court or arrest notice"
            benefits on body && claim on body && badLink -> "Fake refund or government payment"
            won on body && prize on body && badLink && (!signed || links.risky || links.shortened) -> "Says you won a prize or reward"
            anyHook && ((job on body && dayRate on body && tooEasy on body) || (taskJob on body && earn on body && (dayRate on body || chat))) ->
                "Offers easy money for online work"
            invest on body && chat -> "Pushes an investment group"
            loan on body && anyHook -> "Pushes a loan or debt offer"
            houseBuyer on body && sender != UsSender.TOLL_FREE && (signed || answer || buyerPitch on body) -> "Unwanted offer to buy your home"
            warranty on body && urgentOrExpiring on body && (call || badLink) -> "Fake warranty notice"
            else -> null
        }
    }
}
