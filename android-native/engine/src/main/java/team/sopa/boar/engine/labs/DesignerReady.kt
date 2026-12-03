package team.sopa.boar.engine.labs

/**
 * What Designer still needs before it can draw: its engine (libsdcli*.so, only in builds made with it) or its drawing
 * model (downloaded once). The chat's 🎨 said "download the model" whenever either was missing, which sent the user to a
 * download that couldn't help in a build without the engine (Dec 2).
 */
object DesignerReady {
    enum class Missing { NONE, ENGINE, MODEL }

    /** The engine first: without it, downloading the model doesn't make Designer draw. */
    fun missing(engineFound: Boolean, modelPresent: Boolean): Missing = when {
        !engineFound -> Missing.ENGINE
        !modelPresent -> Missing.MODEL
        else -> Missing.NONE
    }

    /** 🎨's label in an answer's 🧩 sheet. */
    fun illustrateKey(missing: Missing, running: Boolean, done: Boolean): String = when (missing) {
        Missing.ENGINE -> "native.labs.image.illustrateNeedsEngine"
        Missing.MODEL -> "native.labs.image.illustrateNeedsModel"
        Missing.NONE -> when {
            running -> "native.labs.image.illustrateRunning"
            done -> "native.labs.image.illustrateAgain"
            else -> "native.labs.image.illustrate"
        }
    }

    /** The note under the answer when Illustrate can't start. */
    fun notReadyKey(missing: Missing): String =
        if (missing == Missing.ENGINE) "native.labs.image.illustrateNoEngine" else "native.labs.image.illustrateNotReady"
}
