package app.sandesh.ui

import java.text.NumberFormat
import java.util.Locale

// NumberFormat is not thread-safe (mutates internal buffers); ThreadLocal keeps Compose Main
// thread formatting and BillReminders background formatting isolated.
private val inr2 = ThreadLocal.withInitial {
    NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply { maximumFractionDigits = 2 }
}
private val inr0 = ThreadLocal.withInitial {
    NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply { maximumFractionDigits = 0 }
}

/** ₹1,02,450.20, in the Indian grouping. Whole amounts drop the ".00". */
fun Double.inr(): String = if (this % 1.0 == 0.0) inr0.get()!!.format(this) else inr2.get()!!.format(this)

/** ₹1,02,450, rounded: for totals and charts. */
fun Double.inrRounded(): String = inr0.get()!!.format(this)
