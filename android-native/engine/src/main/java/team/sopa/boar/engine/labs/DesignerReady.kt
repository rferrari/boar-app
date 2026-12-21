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

    /**
     * 🎨 in the answer's 🧩 sheet only when this build can draw: a greyed "Illustrate (this version has no drawing engine)"
     * row doesn't fit and helps nobody (adam, Dec 21).
     */
    fun inSheet(missing: Missing): Boolean = missing != Missing.ENGINE

    /** Without the model, 🎨 opens Designer's page, where the download is (adam, Dec 21), instead of a greyed row. */
    fun opensPage(missing: Missing): Boolean = missing == Missing.MODEL

    /** 🎨's label in an answer's 🧩 sheet. */
    fun illustrateKey(missing: Missing, running: Boolean, done: Boolean): String = when (missing) {
        // Not shown (inSheet), but a label all the same.
        Missing.ENGINE -> "native.labs.image.illustrateNoEngine"
        Missing.MODEL -> "native.labs.image.illustrateGetModel"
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
