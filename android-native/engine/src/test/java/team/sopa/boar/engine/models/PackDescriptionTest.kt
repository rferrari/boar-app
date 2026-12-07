package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A pack description over 120 characters shows cut at a word, with "… more" (adam, Dec 7). */
class PackDescriptionTest {
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())

    @Test fun `short text is unchanged, with no cut`() {
        assertNull(PackDescription.cut("Animals, plants and ecosystems from English Wikipedia."))
        assertNull(PackDescription.cut("x".repeat(120)))
        assertNull(PackDescription.cut(""))
    }

    @Test fun `the cut ends at a word boundary, at or under 120 characters`() {
        val text = "Film, music, literature, painting and architecture from English Wikipedia: artists, bands, actors, books, films and famous buildings."
        val cut = PackDescription.cut(text)!!
        assertEquals("Film, music, literature, painting and architecture from English Wikipedia: artists, bands, actors, books, films and", cut)
        assertTrue(cut.length <= 120)
    }

    @Test fun `the cut drops a trailing comma, keeps a full stop`() {
        val lusophone = "Official law texts of Brazil, Portugal, Mozambique and Timor-Leste: constitutions, civil and penal codes, labour law, and statutes on children."
        assertEquals("Official law texts of Brazil, Portugal, Mozambique and Timor-Leste: constitutions, civil and penal codes, labour law", PackDescription.cut(lusophone))
        val core = "The general encyclopedia in Portuguese: about 51,000 Portuguese Wikipedia articles covering every major subject. Each article up to 6,000 characters."
        assertEquals("The general encyclopedia in Portuguese: about 51,000 Portuguese Wikipedia articles covering every major subject. Each", PackDescription.cut(core))
    }

    @Test fun `a word longer than the limit is cut at the limit`() {
        assertEquals("y".repeat(120), PackDescription.cut("y".repeat(130)))
    }

    @Test fun `no cut splits a word in any catalog description`() {
        for (p in catalog.corpusCatalog) {
            val d = p.description
            val cut = PackDescription.cut(d) ?: continue
            assertTrue(p.id, cut.length <= 120 && cut.isNotEmpty())
            assertTrue(p.id, d.startsWith(cut))
            // The next character after the cut (or after the dropped punctuation) starts a new word.
            val rest = d.substring(cut.length)
            assertTrue(p.id, rest.first() == ' ' || rest.first() in ",;:")
        }
    }

    @Test fun `setup and the pack views fold a long description behind more and less`() {
        val ui = File("../app/src/main/java/team/sopa/boar/ui/PackDescriptionText.kt")
        assertTrue(ui.isFile)
        val src = ui.readText()
        assertTrue(src.contains("PackDescription.cut("))
        assertTrue(src.contains("native.packs.more") && src.contains("native.packs.less"))
        for ((dir, more, less) in listOf(Triple("values", "more", "less"), Triple("values-pt", "mais", "menos"))) {
            val xml = File("../app/src/main/res/$dir/strings_native.xml").readText()
            assertTrue(dir, xml.contains("<string name=\"native_packs_more\" formatted=\"false\">$more</string>"))
            assertTrue(dir, xml.contains("<string name=\"native_packs_less\" formatted=\"false\">$less</string>"))
        }
        assertTrue(File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText().contains("PackDescriptionText("))
        assertTrue(File("../app/src/main/java/team/sopa/boar/ui/models/ModelsScreen.kt").readText().contains("PackDescriptionText("))
    }
}
