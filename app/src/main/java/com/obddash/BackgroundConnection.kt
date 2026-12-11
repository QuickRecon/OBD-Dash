package com.obddash

/** Automatic connects require projection in battery-saving mode. An explicit
 * phone session can also run for as long as its activity is visible. */
internal data class BackgroundConnection(
    val restricted: Boolean = true,
    val projected: Boolean = false,
    val phoneVisible: Boolean = false,
    val manual: Boolean = false,
) {
    val automaticAllowed get() = !restricted || projected
    val sessionAllowed get() = automaticAllowed || (manual && phoneVisible)
}
