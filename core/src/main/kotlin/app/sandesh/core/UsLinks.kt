package app.sandesh.core

/** The web addresses in a text, and whether they are what they pretend to be. */
internal class UsLinks(body: String) {
    private val hosts: List<String> = (withScheme.findAll(body).map { it.groupValues[1] } + bare.findAll(body).filterNot { missingSpace(body, it) }.map { it.groupValues[1] })
        .map { it.lowercase().trimEnd('.') }.distinct().toList()

    val any: Boolean get() = hosts.isNotEmpty()

    /** A link that doesn't go to a known bank, carrier, shop or government site. */
    val unofficial: Boolean = hosts.any { !isOfficial(it) }

    /** Endings that scammers buy in bulk, or a bare IP address or app download. */
    val risky: Boolean = hosts.any { h -> h.substringAfterLast('.') in riskyEndings || ip.matches(h) } || apk.containsMatchIn(body)

    val shortened: Boolean = hosts.any { it in shorteners }

    val chat: Boolean = hosts.any { it in chatHosts }

    /** The brand a link imitates: "usps.com-track.top" and "chase-verify.net" are neither. */
    val imitates: String? = hosts.firstNotNullOfOrNull(::imitated)

    private companion object {
        val opt = RegexOption.IGNORE_CASE
        val withScheme = Regex("""https?://(?:[^\s/@]+@)?([a-z0-9.-]+)""", opt)
        // "nike.com/sale" or "irs-refund.top" with no https://. Known endings only, so "today.Reply" isn't a link.
        val bare = Regex(
            """(?<![@\w./-])((?:[a-z0-9-]+\.)+(?:com|net|org|gov|edu|us|co|io|me|ly|gl|gd|gy|to|cc|info|biz|app|link|live|online|site|store|shop|club|pro|win|top|xyz|xin|vip|icu|cfd|sbs|click|buzz|cyou|bond|lat|rest|quest|monster|work|loan|life|world|today|help|ru|cn|tk))(?![\w-]|\.[a-z])(/\w)?""", opt,
        )
        // Endings that are also everyday words, so "missed your call.Work ran late" looks like an address.
        val wordEndings = setOf(
            "me", "to", "us", "info", "app", "link", "live", "online", "site", "store", "shop", "club", "pro", "life", "world", "today", "help",
            "top", "win", "vip", "icu", "click", "buzz", "bond", "rest", "quest", "monster", "work", "loan",
        )
        val ip = Regex("""\d{1,3}(?:\.\d{1,3}){3}""")
        val apk = Regex("""\.apk\b""", opt)
        val riskyEndings = setOf("top", "xyz", "xin", "vip", "icu", "cfd", "sbs", "click", "buzz", "cyou", "bond", "lat", "rest", "quest", "monster", "work", "loan", "win", "ru", "cn", "tk")
        val shorteners = setOf("bit.ly", "tinyurl.com", "cutt.ly", "rb.gy", "t.ly", "is.gd", "shorturl.at", "tiny.cc", "ow.ly", "goo.gl", "rebrand.ly", "v.gd", "t.co")
        val chatHosts = setOf("wa.me", "chat.whatsapp.com", "t.me", "telegram.me")
        val official = setOf(
            "usps.com", "ups.com", "fedex.com", "dhl.com", "amazon.com", "amzn.to", "a.co", "amazon.jobs",
            "chase.com", "wellsfargo.com", "wellsfargoadvisors.com", "bankofamerica.com", "bofa.com", "capitalone.com", "citi.com", "citibankonline.com", "citicards.com",
            "usbank.com", "pnc.com", "truist.com", "td.com", "tdbank.com", "navyfederal.org", "usaa.com", "discover.com", "americanexpress.com", "aexp.com", "synchrony.com",
            "zellepay.com", "paypal.com", "paypal.me", "venmo.com", "cash.app", "coinbase.com", "apple.com", "icloud.com", "netflix.com", "microsoft.com", "google.com",
            "walmart.com", "costco.com", "target.com",
        )
        // Long enough to be unmistakable anywhere in the address...
        val brands = mapOf(
            "usps" to "USPS", "fedex" to "FedEx", "wellsfargo" to "Wells Fargo", "bankofamerica" to "Bank of America", "bofa" to "Bank of America",
            "capitalone" to "Capital One", "citibank" to "Citi", "navyfederal" to "Navy Federal", "paypal" to "PayPal", "venmo" to "Venmo", "netflix" to "Netflix",
            "coinbase" to "Coinbase", "icloud" to "Apple", "appleid" to "Apple", "ezpass" to "E-ZPass", "sunpass" to "SunPass", "fastrak" to "FasTrak",
        )
        // ...and short ones that need a second clue, since "chase-dental.com" is a dentist.
        val shortBrands = mapOf("ups" to "UPS", "dhl" to "DHL", "chase" to "Chase", "citi" to "Citi", "irs" to "the IRS", "dmv" to "the DMV", "zelle" to "Zelle", "amazon" to "Amazon", "apple" to "Apple")
        val bait = Regex("""secur|verif|alert|fraud|bank|login|signin|support|help|track|refund|pay|gov|deliver|parcel|package|account|service|claim|prize|winner|reward|unlock|bill|notice""")
        // Toll agencies have dozens of real sites, one per state, so a plain one isn't called fake.
        val tollBrands = setOf("ezpass", "sunpass", "fastrak")

        fun registrable(host: String) = host.split('.').takeLast(2).joinToString(".")

        /** Other countries' government sites: "www.gov.uk", "passportindia.gov.in", "ontario.gov.on.ca". */
        val foreignGov = Regex("""(?:^|\.)gov\.(?:uk|in|au|nz|sg|za|ie|il|br|ph|pk|bd|lk|my|hk|tr|eg|gh|ng|jm|bb|tt|[a-z]{2}\.ca)$""")

        fun isOfficial(host: String) =
            registrable(host) in official || host.substringAfterLast('.') in setOf("gov", "mil") || foreignGov.containsMatchIn(host)

        /**
         * A missing space after a full stop, not a link. An everyday-word ending counts as a link when
         * something follows it ("irs.top/pay"). Without that it must be typed like an address, not like
         * the start of a sentence, and one that would mean spam also needs a "-", a digit, a brand, or
         * a place where people put links: after a colon or at the very end.
         */
        fun missingSpace(body: String, match: MatchResult): Boolean {
            val host = match.groupValues[1]
            val ending = host.substringAfterLast('.')
            if (ending.lowercase() !in wordEndings || match.groupValues[2].isNotEmpty()) return false
            if (ending[0].isUpperCase() && ending.drop(1).any { it.isLowerCase() }) return true
            val placedLikeLink = body.substring(0, match.range.first).trimEnd().endsWith(':') || body.substring(match.range.last + 1).none { it.isLetterOrDigit() }
            return ending.lowercase() in riskyEndings && !placedLikeLink && host.none { it == '-' || it.isDigit() } && imitated(host.lowercase()) == null
        }

        /** "pay.sunpass.com" belongs to sunpass.com; "sunpass-pay.com" and "sunpass.billing.cc" don't. */
        fun plainlyNamed(host: String, brand: String) =
            registrable(host).let { brand in it && !bait.containsMatchIn(it.replace(brand, "")) }

        fun imitated(host: String): String? {
            if (isOfficial(host)) return null
            val words = host.split('.', '-')
            // A real ending tucked into the middle: "usps.com-track.top", "ny.gov-dmv.cc".
            val fakeEnding = host.split('.').dropLast(1).any { it.startsWith("com-") || it.startsWith("gov-") || it == "gov" || it.endsWith("-gov") }
            val name = brands.entries.firstOrNull { (b, _) ->
                words.any { it.startsWith(b) } && (b !in tollBrands || fakeEnding || !plainlyNamed(host, b))
            }?.value ?: shortBrands.entries.firstOrNull { (b, _) -> b in words && (fakeEnding || bait.containsMatchIn(host)) }?.value
            return name ?: if (fakeEnding) "an official site" else null
        }
    }
}
