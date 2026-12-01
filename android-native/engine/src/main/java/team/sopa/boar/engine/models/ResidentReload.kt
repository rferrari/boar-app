package team.sopa.boar.engine.models

/**
 * Whether the app's model host loads the model again instead of reusing the one in memory. An engine setting changed
 * while an answer was being written leaves the model in place (it must finish); the change is kept and the model reloads
 * at the next load that finds it idle, so later answers don't keep the old setup (CodeRabbit). Pure.
 */
object ResidentReload {
    fun needed(sameFile: Boolean, loaded: Boolean, repack: Boolean, sameEngine: Boolean, settingsChanged: Boolean, answering: Boolean): Boolean =
        !sameFile || !loaded || repack || !sameEngine || (settingsChanged && !answering)
}
