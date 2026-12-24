---
paths:
  - "**/com/ezhou/rotblock/policy/**"
  - "**/com/ezhou/rotblock/quota/**"
  - "**/com/ezhou/rotblock/block/FrictionGate*"
  - "**/com/ezhou/rotblock/ui/BlocksScreen*"
---

## Groups, and why they cost the ledger nothing

A per-target rule can answer "how long on this site" and cannot answer "how long scrolling". Three
sites at two minutes an hour each is six minutes an hour, and every one of those rules is satisfied
the whole time. `TargetKind.GROUP` is the answer: one allowance shared across several targets.

**A group is a `Policy` with `members`, not a second kind of entity, and that falls out of the
ledger already being keyed by target.** Time is recorded against the page in front whoever is asking
about it, so a group's quota is the union of its members' sessions — `Policy.chargedTargets` is the
whole of it, and nothing about accrual, flushing or retention changed. The corollary is the feature:
a target can be in several groups *and* have a rule of its own, and every one of them is charged for
the same minute.

**Nothing on screen is ever a group.** The target is still an app, a website or a feed;
`coverageByTarget` indexes a group under each of its members, so a group's own id is a value in
that map and never a key. Two things key off the target rather than "the policy that blocked you",
because those differ:

- The block screen's escape. `escapeLabelFor` takes the kind of the thing *on screen*; taking it
  from the blocking rule would offer "close this app" over a browser sitting on a page it cannot
  leave, which is exactly the dead end that function exists to refuse.
- `FrictionGate`. Keyed on the rule, several policies covering one page would each owe you a
  countdown, and `onDeclined` hands its key back to be compared against `currentTargetId` — which
  only a target id can ever match. The wait is the target's own rule's when it has one, otherwise the
  longest any live group asks — and it is *named* after the rule that asked.

Every component of a `Policy` combines across the covering policies by one of three strategies, named
in `PolicyEngine.MergeStrategy`, and `evaluateAll` is split so each lives in one place:

- **`SHARED_STRICTEST` — the budget** (`foldBudget`): block, countdown, ticker. Strictest-wins across
  every covering policy, because a shared cap a per-target rule could undercut would not be a cap — so
  an app in a group is blocked as soon as *either* its own quota or the group's is spent. Among
  several blocks the screen names the one that holds you **longest** (a null lift time outranks every
  dated one, since null means "nothing but a pause or an edit lifts this"); the countdown shows the
  least time left; the ticker arms for the **soonest** deadline any of them named, or a rule never
  comes back on.
- **`OWN_WINS` — behaviour** (`foldBehaviour`, via `ownElseGroups`): the friction wait and greyscale.
  When a target has a live individual rule these are that rule's alone — a group can neither add a
  wait nor drain the colour on a member that has its own rule, so a no-wait app inside a group that
  demands a wait keeps its no wait. With no live own rule they fall back to the live groups: greyscale
  unions, the wait is the longest asked.
- **`COUNT_ALL` — accrual**: a minute is charged to every covering policy at once. Not folded in the
  engine; it falls out of the ledger being keyed by target plus `Policy.chargedTargets` / `chargeable`.

A new component of a `Policy` must be placed in one of the three — there is no default. That is the
whole of the "app rule for behaviour, every rule for the budget" split.

### The app around a page or a feed

A site is shown inside a browser and a feed inside its app, and `PolicyEngine.evaluateScreen` judges
the two apart and takes the strictest, so a rule on a site can add to the browser's and never lift it.
`containerOf` names the app; its own rule and every group on it count.

- **Each side keeps its own pool.** A pool outranks the rules on its own target and nothing on the
  other, so free time on a site does not open a blocked browser. One flat list of rules would let it.
  A group holding both the site and the browser is judged on both sides for the same reason.
- **The wait and the colour stay own-wins.** The app around the target is one more fallback beside
  the target's groups.
- **A pause reaches inward only.** Pausing the site opens it whatever holds the browser, because a
  pause that opened nothing would still be spent. Pausing the browser leaves the site's rules standing.
- **The block screen answers for `ScreenVerdict.subjectId`**, the side that holds you. When it is the
  browser, the way out is closing it and the pause on offer is the browser's: leaving the site would
  land on the same block.
- **A minute on the page is a minute in the app.** `usage_sessions.containerId` names the app, and
  `sessionsFor` and `forTargetSince` answer for it with the pages inside included. It is null while
  that app is paused, and on rows from before the column existed, so neither is charged to it.
- **A feed no rule covers is enforced as the app around it** (`enforceableTarget`): a feed is
  recognised with or without a rule, and the app's rule must not lapse while it is open.

**Dropping a member is a weakening and waits**, for the same reason removing a rule does. A group
whose members merely *moved* is therefore a weakening too, which is the fail-closed reading a
schedule that moved already gets. `PendingChange` carries `members` for that reason: without it a
queued edit would land its quota an hour late and silently put the dropped member back.

**A group renamed keeps its id.** The slug is derived from the name once, at creation, so the audit
log reads `group:brainrot` — but every block already recorded points at that id, so editing only
ever changes the label.

### A rule may only be charged for its own hours

A target is charged whenever **any** policy covering it is live, so a rule sitting outside its own
hours can find usage in the ledger that it must not count. Counting it takes quota away for time the
rule never governed, over-charging is the one direction accounting may not fail in, and nothing on
screen shows it happening.

So `Schedule.activeIntervalsWithin` clips a policy's view of the sessions to the hours it was live
for, and `PolicyEngine.chargeable` is the single call every adder-up goes through — the engine, the
quota bar on the Blocks screen, and the per-rule effect line — so the bar cannot say something the
block screen disagrees with. An always-on schedule answers the whole range without touching a
calendar, so a rule or a group without hours pays nothing for it.
