package com.ezhou.rotblock

import com.ezhou.rotblock.browser.BrowserRegistry
import com.ezhou.rotblock.browser.WebMatcher
import com.ezhou.rotblock.service.ASSUMED_SHADE_PACKAGE
import com.ezhou.rotblock.service.Inspected
import com.ezhou.rotblock.service.canDumpWindow
import com.ezhou.rotblock.service.classifyInspection
import com.ezhou.rotblock.service.dumpStatus
import com.ezhou.rotblock.service.WindowStateRoute
import com.ezhou.rotblock.service.shouldAdoptActiveWindow
import com.ezhou.rotblock.service.shouldRearmFromEvent
import com.ezhou.rotblock.service.shouldRecheckForeground
import com.ezhou.rotblock.service.windowStateRoute
import com.ezhou.rotblock.service.windowStateVerdict
import com.ezhou.rotblock.service.worthIdentifyingPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the service concludes from a node-tree read.
 *
 * Every case here is really a question about which way it fails. The one that bit on device was
 * an unreadable address bar being treated as "no website on screen": it dropped the reddit target
 * mid-visit, which both looped the friction countdown and let a scrolled-into page back in
 * unblocked.
 */
class InspectionTest {

    private val sbrowser = "com.sec.android.app.sbrowser"
    private val matchers = listOf("reddit.com", "youtube.com/shorts")
    private val launcher = "com.sec.android.app.launcher"
    private val youtube = "com.google.android.youtube"
    private val messages = "com.samsung.android.messaging"

    @Test
    fun `a matching url resolves to the website target`() {
        assertEquals(
            Inspected.Target("web:reddit.com"),
            classifyInspection(sbrowser, feedKey = null, url = "https://reddit.com/r/all", websiteMatchers = matchers),
        )
    }

    @Test
    fun `a readable url that matches nothing falls back to the app`() {
        assertEquals(
            Inspected.AppOnly,
            classifyInspection(sbrowser, feedKey = null, url = "https://wikipedia.org", websiteMatchers = matchers),
        )
    }

    @Test
    fun `an unreadable address bar holds the current target rather than clearing it`() {
        // Samsung Internet hides the bar as soon as you scroll. Answering AppOnly here is what
        // unblocked reddit mid-visit.
        assertEquals(
            Inspected.Unreadable,
            classifyInspection(sbrowser, feedKey = null, url = null, websiteMatchers = matchers),
        )
    }

    @Test
    fun `a browser with no website rules at all still reads as unreadable when the bar is hidden`() {
        // No matchers means nothing would have matched anyway, but the honest answer is still "I
        // could not see", and AppOnly must not be inferred from a blind read.
        assertEquals(
            Inspected.Unreadable,
            classifyInspection(sbrowser, feedKey = null, url = null, websiteMatchers = emptyList()),
        )
    }

    @Test
    fun `bar text that is not a url holds the target rather than clearing it`() {
        // A half-typed search term is not evidence that you left the site -- the page underneath
        // is still reddit. Reading it as "not on that site" dropped the target, and once dropped a
        // scrolled page never gives it back, because every read after that is unreadable.
        for (text in listOf("how to stop scrolling", "reddit", "about:blank", "   ")) {
            assertEquals(
                text,
                Inspected.Unreadable,
                classifyInspection(sbrowser, feedKey = null, url = text, websiteMatchers = matchers),
            )
        }
    }

    @Test
    fun `the escape destination reads as somewhere else, so leaving a site sticks`() {
        // The other half of the same rule: "Leave this site" has to land somewhere that parses, or
        // holding the target on unreadable text would re-block the page it just left, and tapping
        // the escape again would do the same thing forever.
        assertEquals(
            Inspected.AppOnly,
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = BrowserRegistry.ESCAPE_URL,
                websiteMatchers = matchers,
            ),
        )
    }

    @Test
    fun `a feed beats a website match on the same screen`() {
        assertEquals(
            Inspected.Target("feed:youtube_shorts"),
            classifyInspection(
                "com.google.android.youtube",
                feedKey = "youtube_shorts",
                url = "https://reddit.com",
                websiteMatchers = matchers,
            ),
        )
    }

    @Test
    fun `a non-browser with no feed on screen is just the app`() {
        assertEquals(
            Inspected.AppOnly,
            classifyInspection("com.instagram.android", feedKey = null, url = null, websiteMatchers = matchers),
        )
    }

    private fun hostOnly(host: String) = WebMatcher.ParsedUrl(host = host, path = "")

    @Test
    fun `an already-corroborated link host acquires a target the missing bar could not`() {
        // The eleven-hour failure on device: arrive on a scrolled page, so the bar is not in the
        // tree at all, so there is no target to hold and holding enforces nothing. The links are
        // the only thing left that knows where you are. classifyInspection takes the verdict
        // already computed and corroborated by the caller -- see LinkConsensusTest and
        // LinkCorroborationTest for how that verdict itself is reached.
        assertEquals(
            Inspected.Target("web:reddit.com"),
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = null,
                websiteMatchers = matchers,
                linkHost = hostOnly("reddit.com"),
            ),
        )
    }

    @Test
    fun `a link host with no rule still holds rather than clears`() {
        // The asymmetry that keeps this safe. Link evidence is an inference, so it is allowed to
        // say "you are on reddit" and never "you left it" -- only the address bar may do that.
        // Answering AppOnly here would hand a weaker signal the power that unblocked reddit
        // mid-visit in the first place.
        assertEquals(
            Inspected.Unreadable,
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = null,
                websiteMatchers = matchers,
                linkHost = hostOnly("wikipedia.org"),
            ),
        )
    }

    @Test
    fun `a readable bar always wins over the links`() {
        // The bar is a fact and the links are an inference, so a corroborated reddit host must not
        // override a bar that plainly says wikipedia. In practice the harvest does not even run
        // when the bar is readable; this pins the precedence anyway.
        assertEquals(
            Inspected.AppOnly,
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = "https://wikipedia.org",
                websiteMatchers = matchers,
                linkHost = hostOnly("reddit.com"),
            ),
        )
    }

    @Test
    fun `a path rule does not match through the link fallback`() {
        // Deliberate: link consensus reports a host and no path, so a Shorts rule degrades to
        // "not blocked" rather than blocking all of youtube.com.
        assertEquals(
            Inspected.Unreadable,
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = null,
                websiteMatchers = listOf("youtube.com/shorts"),
                linkHost = hostOnly("youtube.com"),
            ),
        )
    }

    @Test
    fun `a host rule still matches a subdomain the links agree on`() {
        assertEquals(
            Inspected.Target("web:reddit.com"),
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = null,
                websiteMatchers = matchers,
                linkHost = hostOnly("old.reddit.com"),
            ),
        )
    }

    @Test
    fun `no corroborated link host behaves exactly as before`() {
        // The fallback is skipped whenever a target is already held, or whenever no consensus has
        // yet been corroborated by a second, agreeing scan -- this is the common path.
        assertEquals(
            Inspected.Unreadable,
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = null,
                websiteMatchers = matchers,
                linkHost = null,
            ),
        )
    }

    // capture-20260818-093854, the real Shorts player: the surface neither the bar nor the link
    // vote can see on Samsung Internet at all. "Previous video" is deliberately absent -- the real
    // player does not have it, and requiring it is what made this signature fire on watch pages
    // instead. See PageSignatureTest for the watch page these are contrasted against.
    private val shortsDescriptions = listOf("Next video", "Back", "Search YouTube")
    private val shortsTitle = "Example Short Title - YouTube"
    private val shortsLinks = listOf(
        "https://m.youtube.com/@examplecreator/shorts",
        "https://m.youtube.com/watch?v=AAAAAAAAAAA",
        "https://m.youtube.com/source/BBBBBBBBBBB/shorts?bp=8gVDCjYSJwoLQkJCQkJCQkJCQkI",
    )

    @Test
    fun `bar absent, shorts signals, matching rule acquires the shorts target`() {
        assertEquals(
            Inspected.Target("web:youtube.com/shorts"),
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = null,
                websiteMatchers = matchers,
                descriptions = shortsDescriptions,
                title = shortsTitle,
                linkUrls = shortsLinks,
            ),
        )
    }

    @Test
    fun `a host-only bar is refined into the path rule by the signature`() {
        // The actual bug: Samsung Internet's bar reports m.youtube.com with no path at all, so the
        // bar alone can never match youtube.com-slash-shorts. The signature is allowed to refine a
        // bar it agrees with on host.
        assertEquals(
            Inspected.Target("web:youtube.com/shorts"),
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = "m.youtube.com",
                websiteMatchers = matchers,
                descriptions = shortsDescriptions,
                title = shortsTitle,
                linkUrls = shortsLinks,
            ),
        )
    }

    @Test
    fun `a host-only bar with no scan behind it holds the target rather than clearing it`() {
        // The flap, straight off a device capture: reads land about once a second and the walk a
        // signature needs runs once every three, so two reads in three arrive with no signature
        // evidence at all. Answering AppOnly on those said "you left youtube.com/shorts" -- on the
        // strength of a bar that cannot see a path -- and the block went on and off every three
        // seconds. A read that did not look may not say you left.
        assertEquals(
            Inspected.Unreadable,
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = "m.youtube.com",
                websiteMatchers = matchers,
                signatureScanned = false,
            ),
        )
    }

    @Test
    fun `a host-only bar whose scan found no signature does clear the target`() {
        // The other half, and the reason the two cases must be told apart: tapping out of a Short
        // onto an ordinary watch page is a real read of a real page, and it is what lifts the
        // block. Same bar, same absence of a signature -- the difference is only that this read
        // looked.
        assertEquals(
            Inspected.AppOnly,
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = "m.youtube.com",
                websiteMatchers = matchers,
                signatureScanned = true,
            ),
        )
    }

    @Test
    fun `an unscanned bar on a host no signature could refine still clears the target`() {
        // The hold above is scoped to hosts a registered signature could sharpen. Everywhere else
        // the bar is the whole answer and a missing scan changes nothing, or an unreadable verdict
        // would spread to every page in the browser.
        assertEquals(
            Inspected.AppOnly,
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = "wikipedia.org",
                websiteMatchers = matchers,
                signatureScanned = false,
            ),
        )
    }

    @Test
    fun `a bar on an unrelated host is not overridden by the signature`() {
        // The signature must never contradict a bar it disagrees with on host -- an embedded
        // Shorts-shaped player on some other site must not borrow youtube.com's identity. With a
        // reddit rule present too, the bar's own match wins and nothing here claims Shorts.
        assertEquals(
            Inspected.Target("web:reddit.com"),
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = "reddit.com",
                websiteMatchers = matchers,
                descriptions = shortsDescriptions,
                title = shortsTitle,
                linkUrls = shortsLinks,
            ),
        )
    }

    @Test
    fun `bar absent, shorts signals, no matching rule stays unreadable`() {
        // Structurally identified, but nothing covers it -- this must never invent a target, the
        // same rule as every other signal in this file.
        assertEquals(
            Inspected.Unreadable,
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = null,
                websiteMatchers = listOf("reddit.com"),
                descriptions = shortsDescriptions,
                title = shortsTitle,
                linkUrls = shortsLinks,
            ),
        )
    }

    @Test
    fun `a host-only bar with only an unrelated rule falls back to app only`() {
        assertEquals(
            Inspected.AppOnly,
            classifyInspection(
                sbrowser,
                feedKey = null,
                url = "m.youtube.com",
                websiteMatchers = listOf("reddit.com"),
                descriptions = shortsDescriptions,
                title = shortsTitle,
                linkUrls = shortsLinks,
            ),
        )
    }

    private val wholeSiteToo = listOf("youtube.com", "youtube.com/shorts")

    private fun inspectYoutube(url: String?, onShort: Boolean, scanned: Boolean = true, held: String? = null) =
        classifyInspection(
            sbrowser,
            feedKey = null,
            url = url,
            websiteMatchers = wholeSiteToo,
            descriptions = if (onShort) shortsDescriptions else emptyList(),
            title = if (onShort) shortsTitle else null,
            linkUrls = if (onShort) shortsLinks else emptyList(),
            signatureScanned = scanned,
            heldTargetId = held,
        )

    @Test
    fun `a rule on the whole site does not hide a narrower rule on part of it`() {
        val shorts = Inspected.Target("web:youtube.com/shorts")
        assertEquals(shorts, inspectYoutube("youtube.com/shorts/abc", onShort = false))
        assertEquals(shorts, inspectYoutube("m.youtube.com", onShort = true))
        assertEquals(shorts, inspectYoutube(null, onShort = true))
        assertEquals(Inspected.Target("web:youtube.com"), inspectYoutube("m.youtube.com", onShort = false))
    }

    @Test
    fun `a host-only bar holds the narrower target between scans, and only that one`() {
        assertEquals(
            Inspected.Unreadable,
            inspectYoutube("m.youtube.com", onShort = false, scanned = false, held = "web:youtube.com/shorts"),
        )
        listOf(null, "web:youtube.com", "web:reddit.com").forEach { held ->
            assertEquals(
                Inspected.Target("web:youtube.com"),
                inspectYoutube("m.youtube.com", onShort = false, scanned = false, held = held),
            )
        }
    }

    @Test
    fun `a bar that shows a path is not second-guessed by the signature`() {
        assertEquals(
            Inspected.Target("web:youtube.com"),
            inspectYoutube("youtube.com/watch?v=a", onShort = true),
        )
    }

    @Test
    fun `a page is worth identifying until the narrowest rule it could match is held`() {
        assertTrue(worthIdentifyingPage(null, wholeSiteToo))
        assertTrue(worthIdentifyingPage("app:$sbrowser", wholeSiteToo))
        assertTrue(worthIdentifyingPage("web:youtube.com", wholeSiteToo))
        assertFalse(worthIdentifyingPage("web:youtube.com/shorts", wholeSiteToo))
        assertFalse(worthIdentifyingPage("web:youtube.com", listOf("youtube.com")))
        assertFalse(worthIdentifyingPage("web:reddit.com", matchers))
    }

    @Test
    fun `a feed still beats a shorts signature on the same screen`() {
        assertEquals(
            Inspected.Target("feed:youtube_shorts"),
            classifyInspection(
                "com.google.android.youtube",
                feedKey = "youtube_shorts",
                url = null,
                websiteMatchers = matchers,
                descriptions = shortsDescriptions,
                title = shortsTitle,
                linkUrls = shortsLinks,
            ),
        )
    }

    private val us = "com.ezhou.rotblock"

    @Test
    fun `our own window is never dumpable`() {
        assertFalse(canDumpWindow(us, us))
    }

    @Test
    fun `the shade is never dumpable`() {
        assertFalse(canDumpWindow(ASSUMED_SHADE_PACKAGE, us))
    }

    @Test
    fun `no root at all is never dumpable`() {
        assertFalse(canDumpWindow(null, us))
    }

    @Test
    fun `any window that is not ours or the shade is dumpable`() {
        // canDumpWindow does not even take the service's foreground package -- agreeing with it is
        // recorded (see dumpStatus below), never required. A capture taken while the service has
        // lost track of, or is mid-transition away from, what it thought was in front is exactly
        // the failure worth capturing; refusing here is what made the tool blindest where it is
        // needed most.
        assertTrue(canDumpWindow(sbrowser, us))
    }

    @Test
    fun `an agreeing window produces a status with no disagreement note`() {
        assertEquals("ok", dumpStatus("ok", expectedPackage = sbrowser, rootPackage = sbrowser))
    }

    @Test
    fun `a disagreeing window names both packages in the status`() {
        assertEquals(
            "ok (service expected com.instagram.android, window was $sbrowser)",
            dumpStatus("ok", expectedPackage = "com.instagram.android", rootPackage = sbrowser),
        )
    }

    @Test
    fun `no foreground package known still notes that, as before`() {
        assertEquals(
            "ok (service had no foreground package)",
            dumpStatus("ok", expectedPackage = null, rootPackage = sbrowser),
        )
    }

    // shouldRecheckForeground: whether a content-change event disagreeing with currentPackage is
    // worth verifying against rootInActiveWindow. The currentPackage == null case is deliberately
    // out of scope -- that is handled by adopting the event package outright, with nothing to lose.

    @Test
    fun `a null currentPackage never asks for a recheck, that case adopts directly instead`() {
        assertFalse(
            shouldRecheckForeground(
                eventPackage = sbrowser,
                currentPackage = null,
                relevant = true,
                nowMs = 10_000L,
                lastRecheckAtMs = 0L,
                minIntervalMs = 2_000L,
            ),
        )
    }

    @Test
    fun `an event package matching currentPackage has nothing to verify`() {
        assertFalse(
            shouldRecheckForeground(
                eventPackage = sbrowser,
                currentPackage = sbrowser,
                relevant = true,
                nowMs = 10_000L,
                lastRecheckAtMs = 0L,
                minIntervalMs = 2_000L,
            ),
        )
    }

    @Test
    fun `an irrelevant package never triggers a recheck, however stale currentPackage is`() {
        assertFalse(
            shouldRecheckForeground(
                eventPackage = "com.some.toast",
                currentPackage = sbrowser,
                relevant = false,
                nowMs = 10_000L,
                lastRecheckAtMs = 0L,
                minIntervalMs = 2_000L,
            ),
        )
    }

    @Test
    fun `a relevant package disagreeing outside the throttle asks for a recheck`() {
        assertTrue(
            shouldRecheckForeground(
                eventPackage = sbrowser,
                currentPackage = "com.android.launcher",
                relevant = true,
                nowMs = 10_000L,
                lastRecheckAtMs = 0L,
                minIntervalMs = 2_000L,
            ),
        )
    }

    @Test
    fun `the same disagreement inside the throttle window is refused`() {
        assertFalse(
            shouldRecheckForeground(
                eventPackage = sbrowser,
                currentPackage = "com.android.launcher",
                relevant = true,
                nowMs = 10_000L,
                lastRecheckAtMs = 8_500L,
                minIntervalMs = 2_000L,
            ),
        )
    }

    @Test
    fun `exactly minIntervalMs elapsed clears the throttle`() {
        assertTrue(
            shouldRecheckForeground(
                eventPackage = sbrowser,
                currentPackage = "com.android.launcher",
                relevant = true,
                nowMs = 10_000L,
                lastRecheckAtMs = 8_000L,
                minIntervalMs = 2_000L,
            ),
        )
    }

    // shouldAdoptActiveWindow: an unlock, or a switch whose event was coalesced away, has no event
    // behind it, and for an app that emits no content changes there is no other route back at all.

    @Test
    fun `unlocking onto a different app corrects the foreground`() {
        assertTrue(
            shouldAdoptActiveWindow(
                readPackage = "com.game",
                believedAtRequest = launcher,
                believedNow = launcher,
            )
        )
    }

    @Test
    fun `unlocking back onto the same app is not a correction`() {
        assertFalse(
            shouldAdoptActiveWindow(
                readPackage = "com.game",
                believedAtRequest = "com.game",
                believedNow = "com.game",
            )
        )
    }

    @Test
    fun `nothing readable concludes nothing, it does not mean the app went away`() {
        assertFalse(
            shouldAdoptActiveWindow(
                readPackage = null,
                believedAtRequest = "com.game",
                believedNow = "com.game",
            )
        )
    }

    @Test
    fun `an event that landed while the read was in flight wins over the read`() {
        assertFalse(
            shouldAdoptActiveWindow(
                readPackage = "com.game",
                believedAtRequest = launcher,
                believedNow = sbrowser,
            )
        )
    }

    @Test
    fun `the direction that over-charges is corrected too, not only the one that fails open`() {
        // Locked inside a quota'd app, unlocked onto the launcher: believing the app is still in
        // front keeps charging its quota from a screen it is not on.
        assertTrue(
            shouldAdoptActiveWindow(
                readPackage = launcher,
                believedAtRequest = "com.game",
                believedNow = "com.game",
            )
        )
    }

    @Test
    fun `a foreground established from nothing while the read was in flight is not overwritten`() {
        assertFalse(
            shouldAdoptActiveWindow(
                readPackage = launcher,
                believedAtRequest = null,
                believedNow = "com.game",
            )
        )
    }

    // windowStateRoute: a non-activity window-state change is not an app switch. Measured on
    // device, YouTube's FrameLayout re-claimed the launcher ~1.4s after a swipe home, and a
    // Messages FrameLayout on the way out was ignored so YouTube kept charging until the settle.

    @Test
    fun `an activity class is adopted immediately`() {
        // Relevant current would send a non-activity to verify. An activity is the switch itself.
        assertEquals(
            WindowStateRoute.ADOPT,
            windowStateRoute(isActivity = true, eventRelevant = false, currentRelevant = true),
        )
    }

    @Test
    fun `a non-activity event from a relevant package is verified`() {
        assertEquals(
            WindowStateRoute.VERIFY,
            windowStateRoute(isActivity = false, eventRelevant = true, currentRelevant = false),
        )
    }

    @Test
    fun `a non-activity event is verified when the package in front is relevant`() {
        // Messages has no policy. The YouTube rule still in front is why the event is worth a read.
        assertEquals(
            WindowStateRoute.VERIFY,
            windowStateRoute(isActivity = false, eventRelevant = false, currentRelevant = true),
        )
    }

    @Test
    fun `a non-activity event is ignored when neither package is relevant`() {
        assertEquals(
            WindowStateRoute.IGNORE,
            windowStateRoute(isActivity = false, eventRelevant = false, currentRelevant = false),
        )
    }

    @Test
    fun `a phantom event is dropped when the active window is still the current package`() {
        assertNull(
            windowStateVerdict(
                eventPackage = youtube,
                eventRelevant = true,
                readPackage = launcher,
                believedAtRequest = launcher,
                believedNow = launcher,
            ),
        )
    }

    @Test
    fun `a read that names the event package adopts it`() {
        assertEquals(
            youtube,
            windowStateVerdict(
                eventPackage = youtube,
                eventRelevant = true,
                readPackage = youtube,
                believedAtRequest = launcher,
                believedNow = launcher,
            ),
        )
    }

    @Test
    fun `an unreadable window adopts a relevant event`() {
        assertEquals(
            youtube,
            windowStateVerdict(
                eventPackage = youtube,
                eventRelevant = true,
                readPackage = null,
                believedAtRequest = launcher,
                believedNow = launcher,
            ),
        )
    }

    @Test
    fun `an ignored package is unreadable, so a relevant event is what gets adopted`() {
        assertEquals(
            youtube,
            windowStateVerdict(
                eventPackage = youtube,
                eventRelevant = true,
                readPackage = ASSUMED_SHADE_PACKAGE,
                believedAtRequest = launcher,
                believedNow = launcher,
                ignoredPackages = setOf(ASSUMED_SHADE_PACKAGE),
            ),
        )
    }

    @Test
    fun `an unreadable window drops an irrelevant event`() {
        assertNull(
            windowStateVerdict(
                eventPackage = messages,
                eventRelevant = false,
                readPackage = null,
                believedAtRequest = youtube,
                believedNow = youtube,
            ),
        )
    }

    @Test
    fun `a foreground that moved while the read was in flight wins`() {
        assertNull(
            windowStateVerdict(
                eventPackage = youtube,
                eventRelevant = true,
                readPackage = youtube,
                believedAtRequest = launcher,
                believedNow = messages,
            ),
        )
    }

    @Test
    fun `leaving a blocked app adopts the package the active window names`() {
        assertEquals(
            messages,
            windowStateVerdict(
                eventPackage = messages,
                eventRelevant = false,
                readPackage = messages,
                believedAtRequest = youtube,
                believedNow = youtube,
            ),
        )
    }

    @Test
    fun `the active window is adopted when it is neither the event nor the current package`() {
        assertEquals(
            messages,
            windowStateVerdict(
                eventPackage = youtube,
                eventRelevant = true,
                readPackage = messages,
                believedAtRequest = launcher,
                believedNow = launcher,
            ),
        )
    }


    // shouldRearmFromEvent: the ticker is the only thing that re-evaluates a plain app target, and
    // screen-off stops it. Measured on device: 23 minutes of a blocked game enforcing nothing,
    // service alive, events arriving, every one of them discarded.

    private fun rearm(
        hasTarget: Boolean = true,
        tickerArmed: Boolean = false,
        screenOn: Boolean = true,
        nowMs: Long = 100_000L,
        lastRearmAtMs: Long = 0L,
    ) = shouldRearmFromEvent(
        hasTarget = hasTarget,
        tickerArmed = tickerArmed,
        screenOn = screenOn,
        nowMs = nowMs,
        lastRearmAtMs = lastRearmAtMs,
        minIntervalMs = 5_000L,
    )

    @Test
    fun `a held target with a stopped ticker is rescued`() {
        assertTrue(rearm())
    }

    @Test
    fun `an armed ticker means the deadline path is working, so this never runs`() {
        assertFalse(rearm(tickerArmed = true))
    }

    @Test
    fun `nothing held is a different question and this does not answer it`() {
        assertFalse(rearm(hasTarget = false))
    }

    @Test
    fun `a dark screen charges nothing, however many events arrive`() {
        assertFalse(rearm(screenOn = false))
    }

    @Test
    fun `throttled, because content changes arrive continuously while an app renders`() {
        assertFalse(rearm(nowMs = 4_000L, lastRearmAtMs = 0L))
        assertTrue(rearm(nowMs = 5_000L, lastRearmAtMs = 0L))
    }

}
