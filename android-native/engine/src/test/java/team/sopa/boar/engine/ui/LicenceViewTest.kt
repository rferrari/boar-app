package team.sopa.boar.engine.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The "Licence and sources" view and About's licence lines (licence audit, Dec 5; adam approved its recommendations).
 * Read from the app's sources.
 */
class LicenceViewTest {
    private fun app(path: String) = File("../app/src/main/java/team/sopa/boar/$path").readText()
    private fun res(d: String) = File("../app/src/main/res/$d/strings_native.xml").readText()
    private fun section(src: String, from: String, to: String): String {
        assertTrue("missing $from", src.contains(from))
        val rest = src.substringAfter(from)
        assertTrue("missing $to after $from", rest.contains(to))
        return rest.substringBefore(to)
    }

    private val screen by lazy { app("ui/about/LicencesScreen.kt") }
    private val about by lazy { app("ui/about/AboutScreen.kt") }
    private val main by lazy { app("MainActivity.kt") }
    private val models by lazy { app("ui/models/ModelsScreen.kt") }
    private val chat by lazy { app("ui/chat/ChatScreen.kt") }

    @Test fun `the view shows each installed pack's notice, licence, sources and built date, read off the main thread`() {
        val body = section(screen, "fun LicencesScreen(", "\n}\n")
        assertTrue(body.contains("services.packs") && body.contains("Dispatchers.IO"))
        assertTrue(body.contains("PackLicences.of("))
        val card = section(screen, "private fun PackCard(", "\n}\n")
        for (shown in listOf("l.notice", "l.license", "l.sources", "l.builtAt", "PackLicences.licenceLinks(")) assertTrue(shown, card.contains(shown))
        // A pack without a notice (the r2 core packs today) still says what was changed and where the authors are.
        assertTrue(card.contains("native.licences.noNotice"))
        // The law pack's disclaimer, in the app's language, above its notice.
        assertTrue(card.indexOf("native.licences.legal") in 0 until card.indexOf("l.notice?.let"))
        // Links copy, as About's do: nothing opens a browser.
        for (opens in listOf("Intent.ACTION_VIEW", "LocalUriHandler", "openUri", "startActivity")) assertFalse(opens, screen.contains(opens))
    }

    @Test fun `reachable from a pack's card on Knowledge and from About`() {
        val card = section(models, "private fun CatalogCard(", "\n}\n")
        assertTrue(card.contains("onLicence: ((String) -> Unit)? = null"))
        assertTrue(Regex("if \\(corpus && present && onLicence != null\\)").containsMatchIn(card))
        assertTrue(card.contains("native.licences.title") && card.contains("onLicence(item.id)"))
        assertTrue(section(models, "fun KnowledgePacks(", "\n}\n").contains("onLicence = onLicence"))
        assertTrue(main.contains("KnowledgePacks(modelsState, models, startOpen = focus == \"packs\", onLicence = { id -> licencesFrom = \"documents:packs\"; screen = \"licences:\$id\" })"))
        val packs = section(about, "AboutSection(R.drawable.ic_settings_knowledge, t(\"native.about.packsTitle\"))", "AboutSection(R.drawable.ic_credits")
        assertTrue(packs.contains("native.licences.title") && packs.contains("onLicences()"))
        assertTrue(main.contains("AboutScreen(onLicences = { licencesFrom = screen; screen = \"licences\" })"))
        val route = section(main, "if (screen.startsWith(\"licences\")) {", "return")
        assertTrue(route.contains("BackHandler { screen = licencesFrom }") && route.contains("LicencesScreen(services, focus)"))
    }

    @Test fun `About names the licence text, the changes and the credits the installed packs need`() {
        val credits = section(about, "private fun PackCredits(", "\n}\n")
        assertTrue(credits.contains("PackLicences.CC_BY_SA_4") && credits.contains("native.about.changes"))
        // CDC and NLM lines only while a pack with their text is installed, from the packs' meta.
        assertTrue(credits.contains("PackCredit.CDC in credits") && credits.contains("native.about.creditCdc"))
        assertTrue(credits.contains("PackCredit.NLM in credits") && credits.contains("native.about.creditNlm"))
        assertTrue(credits.contains("creditLines"))
        assertTrue(section(about, "AboutSection(R.drawable.ic_credits", "native.about.holdToCopy").contains("PackCredits()"))
        // Wikipedia in English and Portuguese, named.
        assertTrue(res("values").contains("Wikipedia in English and Portuguese"))
        assertTrue(res("values-pt").contains("Wikipédia em inglês e em português"))
    }

    @Test fun `Built with Llama shows while the catalog offers a Llama model`() {
        val credits = section(about, "private fun Credits(", "\n}\n")
        assertTrue(credits.contains("startsWith(\"Llama\")") && credits.contains("native.about.builtWithLlama"))
        for (d in listOf("values", "values-pt")) assertTrue(d, Regex("name=\"native_about_builtWithLlama\"[^>]*>Built with Llama<").containsMatchIn(res(d)))
    }

    @Test fun `an answer citing a law text says once, under it, that it is not legal advice`() {
        val bubble = section(chat, "private fun Bubble(", "private fun Receipt.instant()")
        val note = Regex("if \\(team\\.sopa\\.boar\\.engine\\.rag\\.PackLicences\\.citesLawText\\(m\\.sources\\.map \\{ it\\.source }\\)\\)[^\\n]*native\\.chat\\.legalNote")
        assertTrue(note.containsMatchIn(bubble))
        // Under the separator, with the answer's other notes, not while it streams.
        assertTrue(bubble.indexOf("native.chat.legalNote") > bubble.indexOf("m.receipt?.styleNote?.let"))
    }

    @Test fun `strings in English and Portuguese`() {
        val keys = listOf("licences_title", "licences_intro", "licences_none", "licences_licence", "licences_sources", "licences_built",
            "licences_notice", "licences_noNotice", "licences_legal", "licences_documents", "licences_credits", "about_changes", "about_licenceText", "about_creditCdc",
            "about_creditNlm", "about_builtWithLlama", "about_builtWithLlamaNote", "about_licencesNote", "chat_legalNote")
        for (d in listOf("values", "values-pt")) for (k in keys) assertTrue("$d $k", res(d).contains("name=\"native_$k\""))
        assertTrue(res("values").contains("not legal advice") && res("values-pt").contains("não é aconselhamento jurídico"))
        assertTrue(res("values").contains("converted to plain text and shortened; passages selected and compressed for answers"))
        assertTrue(res("values-pt").contains("convertidos em texto simples e encurtados"))
        // NLM's own credit line, word for word.
        for (d in listOf("values", "values-pt")) assertTrue(d, res(d).contains("Courtesy of MedlinePlus from the National Library of Medicine"))
        assertTrue(res("values").contains("does not imply endorsement by CDC"))
    }

    @Test fun `NOTICE names the search model the app ships, and Llama`() {
        val notice = File("../NOTICE").readText()
        assertTrue(notice.contains("granite-embedding-97m-multilingual-r2 (IBM) — Apache License 2.0"))
        assertFalse("no build of this branch ships bge-small", notice.contains("bge-small-en-v1.5 (BAAI)"))
        assertTrue(notice.contains("Built with Llama") && notice.contains("Llama 3.2 is licensed under the Llama 3.2 Community License"))
        val catalog = File("../app/src/main/assets/boar-data/catalog.json").readText()
        assertTrue(catalog.contains("granite-embedding-97m-multilingual-r2") && !catalog.contains("bge-small"))
        assertEquals(1, Regex("Wikipedia text in the knowledge base and packs").findAll(notice).count())
    }
}
