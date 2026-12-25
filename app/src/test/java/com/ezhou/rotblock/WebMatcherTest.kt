package com.ezhou.rotblock

import com.ezhou.rotblock.browser.BrowserRegistry
import com.ezhou.rotblock.browser.WebMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun matches(url: String, rule: String): Boolean {
    val parsed = WebMatcher.parse(url) ?: return false
    return WebMatcher.matches(parsed, rule)
}

class WebMatcherParseTest {

    @Test
    fun `strips scheme and www`() {
        val parsed = WebMatcher.parse("https://www.reddit.com/r/all")!!
        assertEquals("reddit.com", parsed.host)
        assertEquals("/r/all", parsed.path)
    }

    @Test
    fun `handles a bare host as Chrome displays it`() {
        val parsed = WebMatcher.parse("reddit.com")!!
        assertEquals("reddit.com", parsed.host)
        assertEquals("", parsed.path)
    }

    @Test
    fun `is case insensitive`() {
        assertEquals("reddit.com", WebMatcher.parse("HTTPS://Reddit.COM")!!.host)
    }

    @Test
    fun `drops the fragment`() {
        assertEquals("/watch", WebMatcher.parse("youtube.com/watch#t=30")!!.path)
    }

    @Test
    fun `a search query is not a URL`() {
        // The address bar shows search terms too. Guessing here would block unrelated pages.
        assertNull(WebMatcher.parse("how to stop scrolling"))
        assertNull(WebMatcher.parse("reddit"))
        assertNull(WebMatcher.parse(""))
        assertNull(WebMatcher.parse(null))
    }

    @Test
    fun `a page title with a dot but spaces is not a URL`() {
        assertNull(WebMatcher.parse("Node.js is great for servers"))
    }

    @Test
    fun `strips the bidi mark Samsung Internet puts before the host`() {
        // Found on device: Samsung Internet reports "\u200Eexample.com". The mark is invisible
        // and trim() does not remove it, so the host used to parse as "\u200Eexample.com" and
        // matched no rule at all -- website blocking silently did nothing in that browser.
        val parsed = WebMatcher.parse("\u200Eexample.com")!!
        assertEquals("example.com", parsed.host)
    }

    @Test
    fun `strips assorted zero-width and bidi wrappers`() {
        assertEquals("reddit.com", WebMatcher.parse("\u202Ahttps://\u200Bwww.reddit.com\u202C")!!.host)
        assertEquals("/r/all", WebMatcher.parse("reddit.com/r/all\uFEFF")!!.path)
    }

    @Test
    fun `an invisible mark does not stop a rule from matching`() {
        val parsed = WebMatcher.parse("\u200Eold.reddit.com/r/all")!!
        assertTrue(WebMatcher.matches(parsed, "reddit.com"))
    }
}

class WebMatcherCanonicalTest {

    @Test
    fun `collapses the spellings of the same site to one rule`() {
        // These must all become one stored policy, not several that each fire on the same page.
        val expected = "reddit.com"
        listOf(
            "reddit.com",
            "Reddit.com",
            "  REDDIT.com  ",
            "https://reddit.com",
            "http://www.reddit.com",
            "https://www.Reddit.com/",
        ).forEach { input ->
            assertEquals(input, expected, WebMatcher.canonicalRule(input))
        }
    }

    @Test
    fun `keeps a path but drops its trailing slash`() {
        assertEquals("youtube.com/shorts", WebMatcher.canonicalRule("https://www.YouTube.com/shorts/"))
    }

    @Test
    fun `normalises keyword rules without mangling the keyword`() {
        assertEquals("kw:brainrot", WebMatcher.canonicalRule("KW: Brainrot "))
    }

    @Test
    fun `a canonicalised rule still matches what the original did`() {
        val canonical = WebMatcher.canonicalRule("HTTPS://WWW.Reddit.com/")
        assertTrue(matches("old.reddit.com/r/all", canonical))
    }
}

class WebMatcherSpellingTest {

    @Test
    fun `every spelling a browser resolves to the same host matches its rule`() {
        listOf(
            "reddit.com./r/all",
            "reddit.com:8080/r/all",
            "reddit.com?x=1",
            "reddit.com#top",
            "https://user:pw@reddit.com/",
        ).forEach { assertTrue(it, matches(it, "reddit.com")) }
    }

    @Test
    fun `a host named only in the query is not where you are`() {
        assertFalse(matches("example.com?u=old.reddit.com", "reddit.com"))
        assertFalse(matches("https://reddit.com@example.com/", "reddit.com"))
    }

    @Test
    fun `an email address being searched for is not a visit to its domain`() {
        assertFalse(matches("someone@reddit.com", "reddit.com"))
    }

    @Test
    fun `a rule pasted with a port or fragment covers the plain page`() {
        assertTrue(matches("reddit.com/r/all", "reddit.com:443"))
        assertTrue(matches("youtube.com/shorts/abc", "youtube.com/shorts#x"))
    }

    @Test
    fun `an internationalised name is one site however it is spelled`() {
        assertTrue(matches("xn--mnchen-3ya.de/a", "m\u00FCnchen.de"))
        assertTrue(matches("m\u00FCnchen.de/a", "xn--mnchen-3ya.de"))
    }
}

class WebMatcherSpecificityTest {

    private fun winner(url: String, vararg rules: String): String? =
        WebMatcher.mostSpecific(WebMatcher.parse(url)!!, rules.toList())

    @Test
    fun `the narrowest rule wins whatever order they are stored in`() {
        assertEquals("youtube.com/shorts", winner("youtube.com/shorts/a", "youtube.com", "youtube.com/shorts"))
        assertEquals("youtube.com/shorts", winner("youtube.com/shorts/a", "youtube.com/shorts", "youtube.com"))
        assertEquals("old.reddit.com", winner("old.reddit.com/r/all", "reddit.com", "old.reddit.com"))
        assertEquals("kw:nsfw", winner("reddit.com/r/nsfw", "reddit.com", "kw:nsfw"))
        assertEquals("reddit.com/r/nsfw", winner("reddit.com/r/nsfw", "kw:nsfw", "reddit.com/r/nsfw"))
    }

    @Test
    fun `the rules around a site are the ones holding on all of it, narrowest first`() {
        val rules = listOf("reddit.com", "old.reddit.com", "old.reddit.com/r/all", "kw:reddit", "youtube.com", "kw:nsfw")
        assertEquals(
            listOf("kw:reddit", "old.reddit.com", "reddit.com"),
            WebMatcher.around("old.reddit.com/r/all", rules),
        )
        assertEquals(listOf("kw:reddit"), WebMatcher.around("reddit.com", rules))
        assertEquals(emptyList<String>(), WebMatcher.around("youtube.com", rules))
        assertEquals("a word says nothing about where", emptyList<String>(), WebMatcher.around("kw:reddit", rules))
    }

    @Test
    fun `a narrower rule that does not apply never displaces one that does`() {
        assertEquals("youtube.com", winner("youtube.com/watch?v=a", "youtube.com", "youtube.com/shorts"))
        assertNull(winner("wikipedia.org", "youtube.com", "kw:nsfw"))
    }
}

class WebMatcherRuleTest {

    @Test
    fun `host rule matches any path`() {
        assertTrue(matches("reddit.com", "reddit.com"))
        assertTrue(matches("https://reddit.com/r/all", "reddit.com"))
    }

    @Test
    fun `host rule matches subdomains`() {
        assertTrue(matches("old.reddit.com/r/all", "reddit.com"))
        assertTrue(matches("https://www.old.reddit.com/", "reddit.com"))
    }

    @Test
    fun `host rule does not match a lookalike domain`() {
        // notreddit.com must not be caught by a reddit.com rule.
        assertFalse(matches("notreddit.com", "reddit.com"))
        assertFalse(matches("reddit.com.evil.example", "reddit.com"))
    }

    @Test
    fun `path rule blocks shorts but leaves the rest of youtube alone`() {
        // The whole point of path rules: kill the feed, keep the site.
        assertTrue(matches("youtube.com/shorts/abc123", "youtube.com/shorts"))
        assertTrue(matches("https://www.youtube.com/shorts", "youtube.com/shorts"))
        assertFalse(matches("youtube.com/watch?v=abc", "youtube.com/shorts"))
        assertFalse(matches("youtube.com", "youtube.com/shorts"))
    }

    @Test
    fun `path rule does not match a longer path segment`() {
        assertFalse(matches("youtube.com/shortstories", "youtube.com/shorts"))
    }

    @Test
    fun `path rule matches when a query string follows`() {
        assertTrue(matches("youtube.com/shorts?x=1", "youtube.com/shorts"))
    }

    @Test
    fun `keyword rule matches anywhere in the url`() {
        assertTrue(matches("example.com/watch?v=brainrot", "kw:brainrot"))
        assertTrue(matches("brainrot.example.com", "kw:brainrot"))
        assertFalse(matches("example.com/fine", "kw:brainrot"))
    }

    @Test
    fun `rule with scheme and www still works`() {
        assertTrue(matches("reddit.com/r/all", "https://www.reddit.com"))
    }

    @Test
    fun `empty rule matches nothing`() {
        assertFalse(matches("reddit.com", ""))
        assertFalse(matches("reddit.com", "kw:"))
    }

    @Test
    fun `the escape destination is a url that no ordinary rule can match`() {
        // The way off a blocked site has to read back as a *page*, not as unreadable text: the
        // service holds the current target whenever it cannot parse the bar, so an escape landing
        // somewhere unparseable (`about:blank`) would re-block the page you just left and loop.
        val parsed = WebMatcher.parse(BrowserRegistry.ESCAPE_URL)
        assertNotNull(parsed)
        for (rule in listOf("reddit.com", "youtube.com/shorts", "kw:reddit", "instagram.com")) {
            assertFalse(rule, WebMatcher.matches(parsed!!, rule))
        }
    }

    @Test
    fun `a rule that could never match a page is named as one`() {
        for (usable in listOf("reddit.com", "https://www.Reddit.com/", "youtube.com/shorts", "kw:crypto", "a.b.co.uk")) {
            assertNull(usable, WebMatcher.ruleProblem(usable))
        }
        for (dead in listOf("reddit", "reddit .com", "/shorts", "reddit.", "kw:", "kw:  ")) {
            assertNotNull(dead, WebMatcher.ruleProblem(dead))
        }
    }
}
