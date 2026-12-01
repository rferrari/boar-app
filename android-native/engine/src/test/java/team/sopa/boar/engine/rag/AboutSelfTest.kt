package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * adam, 30 Nov ("richer about replies"; t9 2048): a question to BOAR about itself reads the BOAR Guide, not Wikipedia,
 * and "What BOAR is" and "Plugins" are always among its sources (what it can do: draw, make PDFs, plugins on).
 */
class AboutSelfTest {
    @Test fun `questions to BOAR about itself are about BOAR, in English and Portuguese`() {
        for (q in listOf("Who are you?", "What are you?", "What can you do?", "How can you help me?", "How do you work?",
            "Are you an AI?", "Are you offline?", "What is your name?", "Can you draw?", "How do I turn on plugins?", "How do I turn on plugins in BOAR?",
            "Quem é você?", "O que você é?", "O que você pode fazer?", "Como você funciona?", "Você é uma IA?", "Qual é o seu nome?"))
            assertTrue(q, BoarPack.aboutBoar(q))
    }

    @Test fun `look-alikes stay ordinary questions`() {
        for (q in listOf("Who are you, Mozi?", "Who Are You (album)", "What can you do about a nosebleed?", "Who are you voting for in the poem?",
            "How do I turn on plugins in WordPress?", "How do I enable plugins in Chrome?"))
            assertFalse(q, BoarPack.aboutBoar(q))
    }

    private fun c(title: String, sim: Double, lang: String = "en") = Chunk("${BoarPack.PREFIX}$lang-guide-x-${title.hashCode()}", "d", title, "body", similarity = sim, score = sim)

    @Test fun `a self question gets What BOAR is and Plugins first, then the search's best`() {
        val hits = listOf(c("BOAR Guide · Answer styles", 0.8), c("BOAR Guide · Plugins", 0.6), c("BOAR Guide · What BOAR is", 0.58),
            c("BOAR Guide · Privacy", 0.7), c("Guia do BOAR · O que é o BOAR", 0.9, "pt"))
        assertEquals(listOf("BOAR Guide · What BOAR is", "BOAR Guide · Plugins", "BOAR Guide · Answer styles"),
            BoarPack.forSelfQuestion(hits, "en", 3).map { it.title })
        // X6, 1 Dec: "Can you draw?" missed Designer, named in "The plugins" (its later part too).
        val more = hits + c("BOAR Guide · The plugins", 0.5) + c("BOAR Guide · The plugins (2)", 0.4)
        assertEquals(listOf("BOAR Guide · What BOAR is", "BOAR Guide · The plugins", "BOAR Guide · The plugins (2)", "BOAR Guide · Plugins", "BOAR Guide · Answer styles"),
            BoarPack.forSelfQuestion(more, "en", 5).map { it.title })
        assertEquals("Guia do BOAR · O que é o BOAR", BoarPack.forSelfQuestion(hits, "pt", 3).first().title)
    }

    // X6, 1 Dec: "Who are you?" and "What can you do?" are classed as conversation, which skips the search entirely.
    @Test fun `a self question searches even when its task type would skip the search`() {
        assertTrue(BoarPack.searchesAnyway("Who are you?"))
        assertTrue(BoarPack.searchesAnyway("What can you do?"))
        org.junit.Assert.assertFalse(BoarPack.searchesAnyway("hello"))
    }
}
