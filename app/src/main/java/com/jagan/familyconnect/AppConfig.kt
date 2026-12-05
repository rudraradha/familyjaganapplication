package com.jagan.familyconnect

import android.net.Uri

/**
 * Central place to configure the app. To point the app at a different website,
 * change WEBSITE_URL only (then rebuild).
 */
object AppConfig {

    /** The website that is loaded when the app opens. Must be HTTPS. */
    const val WEBSITE_URL = "https://rudraradha.github.io/JaganFamilyconnect/"

    /**
     * Extra hosts that may be opened INSIDE the app (e.g. a login provider or payment page).
     * Subdomains are included automatically. Everything else opens in the phone's browser.
     * Example: listOf("accounts.google.com")
     */
    val EXTRA_ALLOWED_HOSTS: List<String> = emptyList()

    /** Allow third-party cookies (needed if your site signs in through a separate API/auth domain). */
    const val ACCEPT_THIRD_PARTY_COOKIES = true

    /** Ask "Exit app?" when Back is pressed with no previous page. */
    const val CONFIRM_BEFORE_EXIT = true

    /** Longest time (ms) the native splash screen stays visible. */
    const val SPLASH_MAX_MS = 2500L

    private val allowedHosts: List<String> by lazy {
        (listOf(Uri.parse(WEBSITE_URL).host) + EXTRA_ALLOWED_HOSTS)
            .filterNotNull()
            .map { it.lowercase() }
    }

    /** True if [host] is the configured website host, one of its subdomains, or an extra allowed host. */
    fun isAllowedHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return allowedHosts.any { h == it || h.endsWith(".$it") }
    }
}
