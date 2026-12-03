package dev.sonolink.core.api

import dev.sonolink.core.util.Address

/**
 * Outcome of a reliable send.
 *
 * @property delivered recipients that acknowledged the whole message.
 * @property failed recipients that did not, after every round.
 */
public data class DeliveryReport(val delivered: Set<Address>, val failed: Set<Address>) {
    /** True when no recipient failed (also true for a send without recipients). */
    public val success: Boolean get() = failed.isEmpty()
}
