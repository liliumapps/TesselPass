package com.liliumapps.tesselpass.ui.screens.settings

/** UTM source on every outbound link to a Lilium property, so the studio can tell visits from Tessel Pass apart. */
internal const val UTM_SOURCE = "tesselpass_android"

/**
 * Returns [url] with `utm_source` and `utm_campaign` appended (after `&` if it already has a query, else `?`),
 * keeping any `#fragment` last. Only for the studio's own links; never for vault or scanned URLs.
 */
internal fun utmTagged(url: String, campaign: String, source: String = UTM_SOURCE): String {
    val hash = url.indexOf('#')
    val base = if (hash >= 0) url.substring(0, hash) else url
    val fragment = if (hash >= 0) url.substring(hash) else ""
    val separator = if ('?' in base) "&" else "?"
    return "$base${separator}utm_source=$source&utm_campaign=$campaign$fragment"
}
