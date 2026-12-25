package com.ezhou.rotblock.browser

import java.net.IDN

/**
 * Matches what a browser's address bar is showing against a website rule.
 *
 * The text in an address bar is not a reliable URL: it may have no scheme, may be a search query,
 * may be the page title, and Chrome hides the scheme and `www.` entirely. So this parses
 * leniently and refuses to guess -- text that does not look like a URL matches nothing, because a
 * false positive here blocks an unrelated page and trains you to switch the whole thing off.
 *
 * Rule syntax:
 *   `reddit.com`              host and any subdomain, any path
 *   `youtube.com/shorts`      host plus a path prefix -- the case that makes Shorts blockable
 *                             without blocking YouTube
 *   `kw:gambling`             substring anywhere in the URL
 */
object WebMatcher {

    private const val KEYWORD_PREFIX = "kw:"

    /** Something, a dot, and at least two more characters. */
    private val LOOKS_LIKE_HOST = Regex("^\\S+\\.\\S{2,}$")
    private val PORT = Regex(":\\d*$")

    data class ParsedUrl(val host: String, val path: String) {
        val full: String get() = host + path

        /** A bare host: the site's front page, or a browser whose bar never shows a path. */
        val hidesPath: Boolean get() = path.substringBefore('?').trim('/').isEmpty()
    }

    /**
     * Bidi and zero-width formatting characters that browsers wrap URLs in.
     *
     * Samsung Internet reports its address bar as "\u200Eexample.com" -- a left-to-right mark
     * before the host, to stop a right-to-left domain from rearranging the display. It is
     * invisible, `trim()` does not touch it (it is a format character, not whitespace), and it
     * silently broke every website rule in that browser: the host parsed as "\u200Eexample.com",
     * which equals nothing and is a subdomain of nothing.
     */
    private val INVISIBLE = Regex("[\\u200B-\\u200F\\u061C\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]")

    /** Returns null when the text is not a URL -- a search term, a page title, or empty. */
    fun parse(raw: String?): ParsedUrl? {
        val text = raw?.replace(INVISIBLE, "")?.trim()?.lowercase() ?: return null
        if (text.isEmpty()) return null

        return split(text).takeIf { LOOKS_LIKE_HOST.matches(it.host) }
    }

    /**
     * One reading of host and path for pages and rules alike, so a spelling that names the same
     * site to a browser -- a port, a trailing dot, punycode -- cannot name a different one here.
     */
    private fun split(text: String): ParsedUrl {
        val withoutScheme = text.removePrefix("https://").removePrefix("http://")
        val hostEnd = withoutScheme.indexOfAny(charArrayOf('/', '?', '#'))
            .let { if (it < 0) withoutScheme.length else it }
        var authority = withoutScheme.substring(0, hostEnd)
        // Only after a scheme. Without one, an address bar holding `someone@example.com` is a
        // search for an email address and not a visit to example.com.
        if (withoutScheme != text) authority = authority.substringAfterLast('@')
        val host = authority.replace(PORT, "").trimEnd('.').removePrefix("www.")
        return ParsedUrl(
            host = IDN.toUnicode(host),
            path = withoutScheme.substring(hostEnd).substringBefore('#'),
        )
    }

    /**
     * The stored form of a rule: trimmed, lowercased, scheme and `www.` stripped, no trailing
     * slash.
     *
     * Rules are canonicalised on save so `Reddit.com`, `https://reddit.com/` and `reddit.com` are
     * one policy rather than three that all fire on the same page. [matches] canonicalises again
     * so a rule stored by an older build still behaves.
     */
    fun canonicalRule(raw: String): String {
        val rule = raw.replace(INVISIBLE, "").trim().lowercase()
        if (rule.startsWith(KEYWORD_PREFIX)) {
            return KEYWORD_PREFIX + rule.removePrefix(KEYWORD_PREFIX).trim()
        }
        return split(rule).full.trimEnd('/')
    }

    /**
     * The narrowest of [matchers] that applies to [url], or null if none does.
     *
     * A page gets one target, so `youtube.com` and `youtube.com/shorts` compete for a Short, and
     * the answer has to be the rule written about Shorts whatever order they are stored in. A path
     * is narrower than a keyword, a keyword than a host, and within each the longer one wins. This
     * only names the page: the wider rules [around] it hold there too.
     */
    fun mostSpecific(url: ParsedUrl, matchers: List<String>): String? =
        matchers.filter { matches(url, it) }.maxWithOrNull(BY_SPECIFICITY)

    /** The others of [matchers] that apply to every page [rule] does, narrowest first. */
    fun around(rule: String, matchers: List<String>): List<String> {
        val site = canonicalRule(rule)
        if (site.startsWith(KEYWORD_PREFIX)) return emptyList()
        val page = split(site)
        return matchers.filter { canonicalRule(it) != site && matches(page, it) }.sortedWith(BY_SPECIFICITY.reversed())
    }

    private val BY_SPECIFICITY = compareBy<String>(
        { canonicalRule(it).let { rule -> if (rule.startsWith(KEYWORD_PREFIX)) 1 else if ('/' in rule) 2 else 0 } },
        { canonicalRule(it).length },
    )

    /**
     * Why [raw] would never match a page, or null when it is a usable rule. A rule that cannot fire
     * sits in the list looking like protection.
     */
    fun ruleProblem(raw: String): String? {
        val rule = canonicalRule(raw)
        if (rule.startsWith(KEYWORD_PREFIX)) {
            return if (rule == KEYWORD_PREFIX) "Add a word after kw:" else null
        }
        val host = rule.substringBefore('/')
        val named = '.' in host && host.split('.').none { it.isEmpty() } && host.none { it.isWhitespace() }
        return if (named) null else "Use a full domain like reddit.com, or kw:reddit to match a word."
    }

    /** True if [matcher] applies to [url]. */
    fun matches(url: ParsedUrl, matcher: String): Boolean {
        val rule = canonicalRule(matcher)
        if (rule.isEmpty()) return false

        if (rule.startsWith(KEYWORD_PREFIX)) {
            val keyword = rule.removePrefix(KEYWORD_PREFIX)
            return keyword.isNotEmpty() && url.full.contains(keyword)
        }

        val slash = rule.indexOf('/')
        val ruleHost = if (slash < 0) rule else rule.substring(0, slash)
        val rulePath = if (slash < 0) "" else rule.substring(slash)

        val hostMatches = url.host == ruleHost || url.host.endsWith(".$ruleHost")
        if (!hostMatches) return false
        if (rulePath.isEmpty()) return true

        // A path rule matches the prefix, so `/shorts` catches `/shorts/abc123` but not
        // `/shortstories`.
        return url.path == rulePath ||
            url.path.startsWith("$rulePath/") ||
            url.path.startsWith("$rulePath?")
    }
}
