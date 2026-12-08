package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam, Dec 8: a 1M-article Encyclopedia (English: the million most-read articles; Portuguese: the whole Wikipedia), so
 * setup has three packages. Basic is the 8.5 MB pack for phones short on space; Essential is the former Encyclopedia
 * (Vital Articles, or the Portuguese core); the Encyclopedia is the 1M pack. Setup recommends Essential and offers the
 * Encyclopedia, never picks it: it is several GB.
 */
class SetupPackagesTest {
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())

    @Test fun `setup recommends Essential when it fits, Basic when it doesn't, never the Encyclopedia`() {
        assertEquals("essential", SetupKnowledge.recommendedPackage(mapOf("basic" to 0L, "essential" to 0L, "encyclopedia" to 0L)))
        assertEquals("basic", SetupKnowledge.recommendedPackage(mapOf("basic" to 0L, "essential" to 1L, "encyclopedia" to 1L)))
        assertEquals("basic", SetupKnowledge.recommendedPackage(emptyMap()))
    }

    @Test fun `the three packages are the catalog's tiers, each language its own library`() {
        // Each package is the catalog tier of the same id; the 1.x tiers (minimum, standard, full) are gone (adam, Dec 8).
        assertEquals(listOf("basic", "essential", "encyclopedia"), catalog.tiers.map { it.id })
        val basic = catalog.tier("basic")!!
        val essential = catalog.tier("essential")!!
        val encyclopedia = catalog.tier("encyclopedia")!!
        assertEquals(listOf("wiki-essential-en-5500c-r2"), basic.packIdsFor("en"))
        // Basic in Portuguese is its own pack: the level 3 articles in Portuguese (adam, Dec 8).
        assertEquals(listOf("wiki-essential-pt-6000c-r2"), basic.packIdsFor("pt"))
        assertEquals(listOf("wiki-vital5-en-5500c-r2"), essential.packIdsFor("en"))
        assertEquals(listOf("wiki-core-pt-6000c-r2"), essential.packIdsFor("pt"))
        assertEquals(listOf("wiki-top1m-en-5500c-r2"), encyclopedia.packIdsFor("en"))
        assertEquals(listOf("wiki-all-pt-6000c-r2"), encyclopedia.packIdsFor("pt"))
        for (id in listOf("wiki-top1m-en-5500c-r2", "wiki-all-pt-6000c-r2")) {
            val p = catalog.byId(id)!!
            assertTrue(id, p.sizeBytes > 2_000_000_000L)
            assertEquals(PackTopic.GENERAL, PackTopic.key(id))
        }
    }

    @Test fun `setup has the three packages, with their names and lines in English and Portuguese`() {
        val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        assertTrue(vm.contains("""BASIC("basic"), ESSENTIAL("essential"), ENCYCLOPEDIA("encyclopedia")"""))
        assertTrue(vm.contains("SetupKnowledge.recommendedPackage("))
        for (dir in listOf("values", "values-pt")) {
            val xml = File("../app/src/main/res/$dir/strings.xml").readText()
            for (p in listOf("basic", "essential", "encyclopedia")) for (k in listOf("name", "body"))
                assertTrue("$dir $p $k", xml.contains("<string name=\"flows_onboarding_package_${p}_$k\""))
        }
    }
}
