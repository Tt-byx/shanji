package com.shanji.app

/** One instance per activity. Never restore an unlocked session from saved state. */
internal class AppLockSession(initiallyEnabled: Boolean) {
    enum class Action { ENABLE, DISABLE, UNLOCK }
    class Attempt internal constructor(val action: Action)

    var enabled = initiallyEnabled
        private set
    var locked = initiallyEnabled
        private set
    var current: Attempt? = null
        private set

    /** A credential screen can stop its caller, so it may return to a locked session. */
    fun background() {
        locked = enabled
    }

    fun begin(action: Action): Attempt? {
        if (current != null) return null
        val possible = when (action) {
            Action.UNLOCK -> locked
            Action.ENABLE -> !enabled
            Action.DISABLE -> enabled && !locked
        }
        if (!possible) return null
        return Attempt(action).also { current = it }
    }

    fun cancel() {
        current = null
    }

    /** Reject duplicate results and callbacks from a different window, request or rotation. */
    fun complete(ticket: Attempt, verified: Boolean, deviceSecure: Boolean): Boolean {
        if (current !== ticket) return false
        current = null
        if (!verified || !deviceSecure) return false
        enabled = ticket.action != Action.DISABLE
        locked = false
        return true
    }
}
