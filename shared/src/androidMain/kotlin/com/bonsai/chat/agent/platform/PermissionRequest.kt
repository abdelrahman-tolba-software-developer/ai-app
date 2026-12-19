package com.bonsai.chat.agent.platform

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The one suspending bridge between a tool that needs a runtime permission and
 * the Activity that owns the system dialog.
 *
 * The contract is the honest one: [request] returns the user's actual answer, so
 * the same turn can carry on once it arrives. It used to fire the launcher and
 * answer `false` for the turn, which made every first use of the calendar or
 * contacts read as a denial the user had not given. Because the answer is awaited
 * rather than assumed, a tool that reaches this seam declares
 * `consentWaitMs` — the turn has to stay alive long enough for a person to read a
 * system dialog.
 *
 * Only one dialog is ever on screen: the mutex is held for the whole wait, so a
 * second request queues behind the first. Once the user answers, the permission is
 * held and the queued request short-circuits at the caller's
 * `isPermissionGranted` check instead of showing a second dialog.
 *
 * Every access is main-thread confined — [request] moves to `Dispatchers.Main`,
 * and [complete] and [clear] are called from the Activity's own callbacks — so the
 * mutable [requester] and [pending] fields need no synchronisation beyond that.
 */
class PermissionRequest {

    /**
     * Installs the launcher that shows the dialog, or null when no Activity is
     * alive to show it. Set by `MainActivity` as it resumes and cleared as it
     * goes away.
     */
    var requester: (() -> Unit)? = null

    private val mutex = Mutex()

    /** The answer the in-flight dialog will produce; null while none is up. */
    private var pending: CompletableDeferred<Boolean>? = null

    /**
     * Shows the system dialog and waits for the result.
     *
     * False without asking is the only shortcut: with no launcher installed there
     * is no foreground to ask from, and inventing a dialog would leave the caller
     * waiting for an answer that can never arrive.
     */
    suspend fun request(): Boolean = mutex.withLock {
        withContext(Dispatchers.Main.immediate) {
            val launch = requester ?: return@withContext false
            val result = CompletableDeferred<Boolean>()
            pending = result
            try {
                launch()
                result.await()
            } finally {
                // Whatever ended the wait — an answer, a cancelled turn, or the
                // launcher throwing — the slot is released. A stale pending is the
                // worst outcome available here: the next request would wait on a
                // dialog nobody has on screen, and permission asking would stay
                // broken for the rest of the process.
                if (pending === result) pending = null
            }
        }
    }

    /** Delivers the Activity's answer to the waiting [request], if one still is. */
    fun complete(granted: Boolean) {
        pending?.complete(granted)
    }

    /**
     * The Activity went away. An unanswered request is denied rather than left
     * hanging: nobody is going to answer it, and a turn that waits forever is
     * worse than a turn that says it could not get permission.
     */
    fun clear() {
        requester = null
        pending?.complete(false)
    }
}
