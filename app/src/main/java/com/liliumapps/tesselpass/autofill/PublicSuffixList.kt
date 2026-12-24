package com.liliumapps.tesselpass.autofill

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.InputStream
import java.net.IDN

/**
 * The Public Suffix List (publicsuffix.org), bundled in `assets/public_suffix_list.dat` because
 * Tessel Pass has no network. It says which part of a host its owner controls: `example.co.uk` for
 * `login.example.co.uk`, but `alice.github.io` (not `github.io`) for `alice.github.io`, so a login
 * saved for one GitHub Pages site is never offered on another.
 *
 * Refresh the asset from https://publicsuffix.org/list/public_suffix_list.dat now and then.
 */
class PublicSuffixList private constructor(
    private val exact: Set<String>,
    private val wildcards: Set<String>,
    private val exceptions: Set<String>,
) {

    /**
     * The registrable domain of [host] (public suffix plus one label), or null when [host] is
     * itself a public suffix or isn't a valid host name. [host] must be lowercase ASCII.
     */
    fun registrableDomain(host: String): String? {
        val labels = host.trimEnd('.').split('.')
        if (labels.isEmpty() || labels.any { it.isEmpty() }) return null
        val suffixLabels = suffixLabelCount(labels)
        if (suffixLabels >= labels.size) return null
        return labels.takeLast(suffixLabels + 1).joinToString(".")
    }

    /** How many trailing labels of [labels] form the public suffix. */
    private fun suffixLabelCount(labels: List<String>): Int {
        // An exception rule (`!www.ck`) wins: its suffix is the rule minus its first label.
        for (i in labels.indices) {
            if (labels.subList(i, labels.size).joinToString(".") in exceptions) return labels.size - i - 1
        }
        // Otherwise the longest matching rule; `*.ck` matches any one label before `ck`.
        for (i in labels.indices) {
            val candidate = labels.subList(i, labels.size).joinToString(".")
            if (candidate in exact) return labels.size - i
            if (i + 1 < labels.size && labels.subList(i + 1, labels.size).joinToString(".") in wildcards) return labels.size - i
        }
        // The default rule `*`: the last label is the suffix.
        return 1
    }

    companion object {
        const val ASSET = "public_suffix_list.dat"

        /** Reads the list's text format: one rule per line, `//` comments, `*.` and `!` prefixes. */
        fun parse(input: InputStream): PublicSuffixList {
            val exact = HashSet<String>(16_384)
            val wildcards = HashSet<String>()
            val exceptions = HashSet<String>()
            input.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { raw ->
                    val rule = raw.trim().substringBefore(' ')
                    if (rule.isEmpty() || rule.startsWith("//")) return@forEach
                    when {
                        rule.startsWith("!") -> ascii(rule.substring(1))?.let(exceptions::add)
                        rule.startsWith("*.") -> ascii(rule.substring(2))?.let(wildcards::add)
                        else -> ascii(rule)?.let(exact::add)
                    }
                }
            }
            return PublicSuffixList(exact, wildcards, exceptions)
        }

        private fun ascii(rule: String): String? =
            runCatching { IDN.toASCII(rule, IDN.ALLOW_UNASSIGNED).lowercase() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}

/**
 * The bundled list, preloaded off the main thread on app start ([init]) and read synchronously
 * only as a fallback if needed before preloading completes. If unavailable, domain matching fails
 * closed (exact host matches only).
 */
object PublicSuffixes {
    @Volatile private var appContext: Context? = null
    @Volatile private var list: PublicSuffixList? = null
    private val preloadScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (list == null) {
            preloadScope.launch { current() }
        }
    }

    fun install(list: PublicSuffixList) {
        this.list = list
    }

    internal fun clearForTest() {
        appContext = null
        list = null
    }

    /** The list, or null if it isn't available (no context yet, or the asset can't be read). */
    fun current(): PublicSuffixList? {
        list?.let { return it }
        val context = appContext ?: return null
        return synchronized(this) {
            list ?: runCatching { context.assets.open(PublicSuffixList.ASSET).use(PublicSuffixList::parse) }
                .getOrNull()
                ?.also { list = it }
        }
    }
}
