package com.ezhou.rotblock.workout

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Answers one question -- is there a live Strong workout, and when did it start -- and pushes the
 * answer into [WorkoutMode]. Nothing else. See the manifest entry for why this grant is scoped in
 * code rather than in the framework, and what it deliberately never reads.
 */
class WorkoutListener : NotificationListenerService() {

    override fun onListenerConnected() {
        WorkoutMode.setListenerConnected(true)
        WorkoutMode.onAppChanged = ::rescan
        // Re-derive from scratch rather than trusting whatever WorkoutMode already believes -- this
        // is what makes the state survive this listener's own process dying and reconnecting, the
        // same way PolicyEngine re-derives a schedule from the clock instead of a stored flag.
        rescan()
    }

    override fun onListenerDisconnected() {
        WorkoutMode.setListenerConnected(false)
        WorkoutMode.onAppChanged = null
        runCatching { WorkoutMode.onListenerDisconnected() }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != WorkoutMode.appPackage) return
        rescan()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != WorkoutMode.appPackage) return
        rescan()
    }

    /**
     * Always the whole list rather than the one notification a callback names: neither a non-ongoing
     * post nor a removal says by itself that the workout ended.
     */
    private fun rescan() {
        runCatching {
            val live = activeNotifications?.firstOrNull {
                isLiveWorkout(it.packageName, it.notification.flags, WorkoutMode.appPackage)
            }
            if (live != null) {
                WorkoutMode.onWorkoutSeen(live.notification.`when`)
            } else {
                WorkoutMode.onWorkoutGone()
            }
        }
    }
}

/**
 * The ongoing flag is structural -- part of the notification's own contract -- unlike anything in
 * its title, text or channel, which are the app's localized strings a redesign can change overnight
 * and which this deliberately never reads.
 */
internal fun isLiveWorkout(packageName: String, flags: Int, workoutApp: String): Boolean =
    packageName == workoutApp && flags and Notification.FLAG_ONGOING_EVENT != 0
