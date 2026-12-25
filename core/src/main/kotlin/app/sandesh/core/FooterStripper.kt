package app.sandesh.core

/**
 * Strips common Indian bank security & helpline boilerplate footers before rules inspect a message,
 * so a footer like "Never share your UPI PIN, CVV, or OTP" never poisons transaction parsing or
 * causes a real debit alert to be treated as an OTP or promotion.
 */
object FooterStripper {
    private val credential = """(?:(?:upi|atm|card|net\s*banking)\s+)?(?:otp|m?pin|cvv|password|passcode|card\s*(?:no\.?|number))"""
    private val sep = """(?:\s*,\s*(?:or|and)\b|\s*(?:[/,&]|\bor\b|\band\b))\s*"""

    private val shareWarning = Regex(
        """\b(?:never|do\s*not|don'?t|pls\s+do\s*not|please\s+do\s*not)\s+(?:share|disclose|tell|reveal)\s+(?:your\s+|the\s+|any\s+)?$credential(?:$sep(?:your\s+|any\s+)?$credential)*""",
        RegexOption.IGNORE_CASE,
    )

    // "HDFC Bank never asks for your OTP", "We will not call you for OTP or PIN".
    private val askWarning = Regex(
        """\b(?:never|do(?:es)?\s*not|don'?t|will\s+not|won'?t)\s+(?:ever\s+)?(?:ask|call|request)s?\s+(?:you\s+)?(?:for\s+|to\s+(?:share|disclose)\s+)(?:your\s+|the\s+|any\s+)?$credential(?:$sep(?:your\s+|any\s+)?$credential)*""",
        RegexOption.IGNORE_CASE,
    )

    /** Removes "Never/Do not share your OTP/PIN/CVV..." warnings while keeping surrounding text intact. */
    fun stripShareWarnings(body: String): String = askWarning.replace(shareWarning.replace(body, " "), " ")
}
