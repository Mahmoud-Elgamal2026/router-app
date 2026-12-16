package com.elgamal.wifimanager.router

/**
 * Sends one router write from inside the router's own page (a hidden page in the app), the way the router's own
 * Apply button does: same session, same headers and the page's own request code. Used when the router refuses
 * the app's direct request. Set by the app at start; null in tests.
 */
object WebPoster {
    /** (router address, view page, data page, form) -> "HTTP code|reply", or null when the page couldn't run it. */
    @Volatile var impl: (suspend (String, String, String, Map<String, String>) -> String?)? = null
}
