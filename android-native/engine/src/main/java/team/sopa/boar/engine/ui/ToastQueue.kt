package team.sopa.boar.engine.ui

/**
 * The app's toasts, one at a time: a toast shown while another is up waits for it (t9 0405: "New avatar unlocked" covered
 * "The chat now uses this setup."). [hide] of the one showing moves to the next; of any other, it changes nothing.
 */
class ToastQueue<T : Any> {
    private val waiting = ArrayDeque<T>()

    @Volatile var current: T? = null
        private set

    @Synchronized fun show(t: T) { if (current == null) current = t else waiting.addLast(t) }

    @Synchronized fun hide(t: T) {
        if (current == t) current = waiting.removeFirstOrNull()
    }
}
