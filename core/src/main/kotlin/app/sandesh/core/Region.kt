package app.sandesh.core

/**
 * The country whose SMS habits the rules follow. India has registered headers (`AX-HDFCBK-S`),
 * UPI alerts and KYC scams; the US has short codes (`24273`), "Reply STOP" and fake toll notices.
 *
 * One build of the app serves one region: it sets [current] once, before any message is read
 * (see SandeshApp). Everything else asks [Classifier], [OtpExtractor] and [SpamDetector] as usual.
 */
enum class Region {
    INDIA, US;

    companion object {
        @Volatile var current: Region = INDIA

        val isUs: Boolean get() = current == US
    }
}
