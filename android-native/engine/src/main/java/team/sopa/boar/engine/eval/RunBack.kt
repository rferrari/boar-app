package team.sopa.boar.engine.eval

/**
 * Back on the evaluation run screen (adam, 30 Nov: "the back button doesn't work while running. It should be disabled
 * or a toast about stopping first"): while a run goes, Back stays and says to stop first; after Stop or the end, it leaves.
 */
object RunBack {
    enum class Action { STOP_FIRST, LEAVE }

    fun onBack(running: Boolean): Action = if (running) Action.STOP_FIRST else Action.LEAVE
}
