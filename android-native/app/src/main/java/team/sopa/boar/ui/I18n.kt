package team.sopa.boar.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * BOAR's texts (res/values/strings.xml and values-pt, the source), by their i18next-style keys:
 * t("chatScreen.roleYou"), t("chatScreen.reasoningElapsed", "seconds" to 4). "{{var}}" placeholders are filled here,
 * and count-based keys pick key_one / key_other by the language's rule, as i18next does.
 */
object I18n {
    private val ids = ConcurrentHashMap<String, Int>()

    private fun resName(key: String) = key.replace('.', '_').replace("-", "__")

    private fun id(context: Context, key: String): Int = ids.getOrPut(key) {
        context.resources.getIdentifier(resName(key), "string", context.packageName)
    }

    /** i18next's plural category (Intl.PluralRules): English "one" is 1, Portuguese "one" is 0 and 1. */
    fun pluralCategory(count: Number, language: String): String {
        val d = count.toDouble()
        val integer = d == kotlin.math.floor(d)
        return when (language) {
            "pt" -> if (integer && (d == 0.0 || d == 1.0)) "one" else "other"
            else -> if (integer && d == 1.0) "one" else "other"
        }
    }

    fun t(context: Context, key: String, vararg args: Pair<String, Any?>): String {
        val count = args.firstOrNull { it.first == "count" }?.second as? Number
        val language = context.resources.configuration.locales[0]?.language ?: Locale.getDefault().language
        var resolved = key
        if (count != null) {
            val plural = "${key}_${pluralCategory(count, language)}"
            if (id(context, plural) != 0) resolved = plural else if (id(context, "${key}_other") != 0) resolved = "${key}_other"
        }
        // Native wording wins where it differs from the Expo app's (strings.xml is generated from the shared locales):
        // "native.personalities.succinct.description" over "personalities.succinct.description".
        if (!resolved.startsWith("native.") && id(context, "native.$resolved") != 0) resolved = "native.$resolved"
        val rid = id(context, resolved)
        var s = if (rid != 0) context.getString(rid) else key
        for ((name, value) in args) s = s.replace("{{$name}}", value?.toString() ?: "")
        return s
    }
}

/**
 * A catalog asset's description in the user's language: a knowledge pack's packs.<id>.description (adam, Dec 7), else
 * the catalog's English. Models added before the rename keep the old name in their saved description.
 */
@Composable
fun assetDescription(asset: team.sopa.boar.engine.models.CatalogAsset): String {
    val key = "packs.${asset.id}.description"
    val text = t(key)
    return if (text != key) text else asset.description.replace("not vetted by aoair", "not vetted by BOAR")
}

/**
 * A catalog asset's title in the app's language: a knowledge pack's packs.<id>.label (adam, Dec 7: "Arts, literature &
 * music (Portuguese)" in English, "Artes, literatura e música (inglês)" in Portuguese), else its catalog short name.
 */
@Composable
fun assetLabel(asset: team.sopa.boar.engine.models.CatalogAsset): String {
    val key = "packs.${asset.id}.label"
    val text = t(key)
    return if (text != key) text else asset.shortName
}

/** t("chatScreen.roleYou") in a composable. */
@Composable
fun t(key: String, vararg args: Pair<String, Any?>): String = I18n.t(LocalContext.current, key, *args)
