package com.ezhou.rotblock.workout

/**
 * Whether a live Strong workout should override every enabled rule -- derived, not persisted.
 *
 * There is deliberately no DataStore key or Room row here, for the same reason a [Schedule] is
 * never stored: the fact this is derived from -- Strong's own ongoing notification -- already
 * lives durably outside this process and survives a rotblock crash on its own. A process restart
 * re-derives liveness from [android.service.notification.NotificationListenerService.getActiveNotifications],
 * exactly the way a schedule re-derives "inside its hours" from the wall clock rather than from a
 * flag that would need restoring.
 *
 * No Android imports on purpose -- every android.* type (the listener, the notification, its
 * flags) stays in [WorkoutListener], so this object is a plain fold over timestamps a unit test
 * can drive on the JVM.
 */
object WorkoutMode {

    enum class Source { NONE, NOTIFICATION, MANUAL }

    // --- Config, pushed from settings by RotblockApp's collector. See its own comment for why
    // that is the one writer -- both services in this process can independently be the only one
    // alive, and two writers to the same field would be two places to keep in step. ---

    @Volatile var enabled: Boolean = false
    @Volatile var appPackage: String = "io.strongapp.strong"
        private set
    @Volatile var capMs: Long = 3 * 60 * 60 * 1000L
    @Volatile var reminderMs: Long = 60_000L

    /** Packages a workout does not override. See [overrideUntilMs]. */
    @Volatile var allowedPackages: Set<String> = emptySet()

    /** Diagnostics only -- nothing here feeds a decision except through [activeUntilMs]. */
    @Volatile var startedAtMs: Long = 0L
        private set

    @Volatile var source: Source = Source.NONE
        private set

    /**
     * Whether [WorkoutListener] is currently bound. Diagnostic only -- nothing in [activeUntilMs]
     * reads it, because a listener that is gone reports no workout anyway and the fold must stay a
     * fold. It exists so Setup can tell "you never granted notification access" from "you granted it
     * and One UI killed the listener", which are the same screen with completely different advice.
     */
    @Volatile var listenerConnected: Boolean = false
        private set

    /** Called by [WorkoutListener] only, on connect and disconnect. */
    internal fun setListenerConnected(value: Boolean) {
        listenerConnected = value
    }

    /** Whether the workout app's ongoing notification is up, whichever [source] is live. */
    private var notificationUp = false

    /**
     * Set when [endManually] is called with that notification still up, and held until it goes.
     *
     * It is re-posted on every logged set, and each one would otherwise undo the dismissal. Tied to
     * the notification rather than to its `when`, because an app that rebuilds its notification
     * stamps every re-post with a new one.
     */
    private var notificationDismissed = false

    /**
     * Fired whenever liveness or the start time actually changes -- never on a call that leaves
     * both the same, which is the common case while Strong keeps re-posting.
     *
     * On the main thread, but only because every caller happens to be there: a
     * NotificationListenerService dispatches its callbacks on the process main looper, and the
     * manual start/stop comes from the UI. The service's mutable state is main-thread-only, so if
     * a caller is ever added off it, that caller marshals -- this object cannot, having no Android
     * types to do it with.
     *
     * Note what does *not* fire this: [enabled] flipping. Config arrives on the settings flow, and
     * whatever reads that flow is already re-evaluating for its own reasons.
     */
    @Volatile var onChanged: (() -> Unit)? = null

    /**
     * The deadline a workout-mode block lifts at, or null when nothing is overriding. A pure fold
     * over the clock and the two fields above, exactly like [PolicyEngine.evaluate] itself -- so a
     * crash mid-workout re-derives the same answer once [WorkoutListener] reconnects, rather than
     * needing a flag that says "currently blocking" restored from somewhere.
     */
    fun activeUntilMs(nowMs: Long = System.currentTimeMillis()): Long? {
        if (!enabled || source == Source.NONE) return null
        val until = startedAtMs + capMs
        return if (nowMs < until) until else null
    }

    /**
     * The same deadline, asked about the app actually on screen: null when a workout is live but
     * does not reach into [pkg].
     *
     * Everything a workout does -- blocking every rule, draining the colour, nudging you back --
     * is one question answered per package, so it is one function rather than the copy of
     * `activeUntilMs() != null && currentPackage != appPackage` that greyscale and the reminder
     * each used to carry. The workout app was already exempt for the obvious reason; a music or
     * podcast app is exempt for the same one, and adding it to that list is all the whitelist is.
     *
     * Being exempt subtracts the *override* and nothing else -- the caller goes on to evaluate the
     * package's own rules with no workout in the fold, so a rule on Spotify still blocks Spotify.
     * The whitelist can therefore never leave the phone weaker than it would be with workout mode
     * switched off entirely, which is the only direction a relaxation of a strengthening may go.
     *
     * A null [pkg] is never exempt. Not knowing what is in front is exactly when a workout should
     * still be overriding, and this app resolves what it does not know toward more blocking.
     */
    fun overrideUntilMs(pkg: String?, nowMs: Long = System.currentTimeMillis()): Long? =
        if (pkg != null && (pkg == appPackage || pkg in allowedPackages)) null else activeUntilMs(nowMs)

    /**
     * Which timestamp the cap is measured from.
     *
     * Strong sets `Notification.when` to the real workout start, which is *heuristic*: it lets the
     * cap run from when the workout actually began rather than from whenever this process happened
     * to notice, but nothing enforces that Strong keeps doing so. A future version that stops
     * setting it, or a bad clock, must degrade to measuring from first sighting rather than
     * producing a cap in the past or absurdly far in the future -- so anything that is not a sane
     * past timestamp (strictly positive, and not more than a minute of clock slack ahead of
     * [seenAtMs]) falls back to [seenAtMs].
     */
    fun workoutStartFrom(notificationWhenMs: Long, seenAtMs: Long): Long =
        if (notificationWhenMs > 0 && notificationWhenMs <= seenAtMs + 60_000L) {
            notificationWhenMs
        } else {
            seenAtMs
        }

    /** Called by [WorkoutListener] only, on every sighting of the ongoing notification. */
    fun onWorkoutSeen(notificationWhenMs: Long, nowMs: Long = System.currentTimeMillis()) {
        notificationUp = true
        // Whichever source is already live stays live and keeps its start. A re-post must not move
        // it: the cap is measured from there, and would never be reached.
        if (source != Source.NONE || notificationDismissed) return
        source = Source.NOTIFICATION
        startedAtMs = workoutStartFrom(notificationWhenMs, nowMs)
        onChanged?.invoke()
    }

    /** Called by [WorkoutListener] when Strong's ongoing notification is gone. */
    fun onWorkoutGone() {
        notificationDismissed = false
        clearNotificationSource()
    }

    /**
     * Called by [WorkoutListener] on disconnect, and at its teardown. Clears NOTIFICATION only, and
     * keeps a dismissal: the notification may well still be up when the listener comes back.
     */
    fun onListenerDisconnected() = clearNotificationSource()

    /** Switches which app is watched, dropping whatever the previous one's notification said. */
    fun watchApp(pkg: String) {
        if (pkg == appPackage) return
        appPackage = pkg
        onWorkoutGone()
        onAppChanged?.invoke()
    }

    /** Set by [WorkoutListener] while connected, so a newly chosen app's live workout is found. */
    @Volatile var onAppChanged: (() -> Unit)? = null

    private fun clearNotificationSource() {
        notificationUp = false
        if (source != Source.NOTIFICATION) return
        source = Source.NONE
        startedAtMs = 0L
        onChanged?.invoke()
    }

    /** Manual start/stop, for when notification access was never granted. */
    fun startManually(nowMs: Long = System.currentTimeMillis()) {
        val changed = source != Source.MANUAL || startedAtMs != nowMs
        source = Source.MANUAL
        startedAtMs = nowMs
        notificationDismissed = false
        if (changed) onChanged?.invoke()
    }

    /**
     * Ends whichever source is live -- this is how "end workout mode" works from the UI and from
     * an emergency skip, even while Strong's own notification is still up and would otherwise keep
     * the mode alive forever.
     */
    fun endManually() {
        if (source == Source.NONE) return
        notificationDismissed = notificationUp
        source = Source.NONE
        startedAtMs = 0L
        onChanged?.invoke()
    }
}
