package team.sopa.boar.engine.rag

/**
 * This phone's plugins for the prompt of a question to BOAR about itself (adam, 1 Dec: "add on context plugins available
 * and on/off status, so it knows it can do it, but needs to turn the plugin on"): each one's name, what it does and
 * whether it's on, then where to turn one on. The app builds [Plugin]s from the Plugins screen's own texts.
 */
object PluginsNote {
    data class Plugin(val name: String, val what: String, val on: Boolean)

    /** Null when there are no plugins. [pluginsOn]: Settings › Plugins' switch; off, every plugin is off. */
    fun of(plugins: List<Plugin>, pluginsOn: Boolean, pt: Boolean): String? {
        if (plugins.isEmpty()) return null
        val on = if (pt) "ligado" else "on"
        val off = if (pt) "desligado" else "off"
        val head = if (pt) "Plugins do BOAR neste celular (o que você pode fazer com eles):" else "BOAR's plugins on this phone (what you can do with them):"
        val lines = plugins.map { p -> "- ${p.name} (${if (pluginsOn && p.on) on else off}): ${p.what.trim()}" }
        val how = when {
            !pluginsOn && pt -> "Os plugins estão desligados: ligue em Configurações › Plugins, depois cada um em Menu › Plugins."
            !pluginsOn -> "Plugins are switched off: turn them on in Settings › Plugins, then each one in Menu › Plugins."
            pt -> "Para ligar um plugin desligado: Menu › Plugins, a chave ao lado dele."
            else -> "To turn on a plugin that is off: Menu › Plugins, the switch next to it."
        }
        return (listOf(head) + lines + how).joinToString("\n")
    }
}
