package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam, Dec 8: a 1M-article Encyclopedia (English: the million most-read articles; Portuguese: the whole Wikipedia).
 * Essential is the former Encyclopedia (Vital Articles, or the Portuguese core); the Encyclopedia is the 1M pack. Setup
 * recommends Essential and offers the Encyclopedia, never picks it: it is several GB. adam, Dec 12: the 8.5 MB Basic is
 * gone; without room for Essential, setup says how much to free, or goes on without a library.
 */
class SetupPackagesTest {
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())

    @Test fun `setup recommends Essential when it fits, nothing when it doesn't, never the Encyclopedia`() {
        assertEquals("essential", SetupKnowledge.recommendedPackage(mapOf("none" to 0L, "essential" to 0L, "encyclopedia" to 0L)))
        assertEquals(null, SetupKnowledge.recommendedPackage(mapOf("none" to 0L, "essential" to 1L, "encyclopedia" to 1L)))
        assertEquals(null, SetupKnowledge.recommendedPackage(emptyMap()))
    }

    @Test fun `the two packages are the catalog's tiers, each language its own library`() {
        // Each package is the catalog tier of the same id; the 1.x tiers (minimum, standard, full) are gone (adam, Dec 8),
        // and Basic too (adam, Dec 12).
        assertEquals(listOf("essential", "encyclopedia"), catalog.tiers.map { it.id })
        assertEquals(null, catalog.tier("basic"))
        val essential = catalog.tier("essential")!!
        val encyclopedia = catalog.tier("encyclopedia")!!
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

    @Test fun `setup has the two packages and no library, with their names and lines in English and Portuguese`() {
        val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        assertTrue(vm.contains("""ESSENTIAL("essential"), ENCYCLOPEDIA("encyclopedia"), NONE("none")"""))
        assertFalse(vm.contains("BASIC("))
        assertTrue(vm.contains("SetupKnowledge.recommendedPackage("))
        // Essential stays the choice when it doesn't fit, so its card says how much to free.
        assertTrue(vm.contains("val packageId: SetupPackage = SetupPackage.ESSENTIAL"))
        for (dir in listOf("values", "values-pt")) {
            val xml = File("../app/src/main/res/$dir/strings.xml").readText()
            for (p in listOf("essential", "encyclopedia")) for (k in listOf("name", "body"))
                assertTrue("$dir $p $k", xml.contains("<string name=\"flows_onboarding_package_${p}_$k\""))
            assertFalse(dir, xml.contains("flows_onboarding_package_basic_"))
            val native = File("../app/src/main/res/$dir/strings_native.xml").readText()
            assertTrue(dir, native.contains("<string name=\"native_setup_noLibrary\""))
            assertTrue(dir, native.contains("<string name=\"native_setup_noLibraryNote\""))
        }
    }

    @Test fun `without room for Essential the package step says how much to free, or goes on without a library`() {
        val screen = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
        val marker = "private fun PackageStep("
        assertTrue(screen.contains(marker))
        val step = screen.substringAfter(marker).substringBefore("\n}\n")
        // The cards are the catalog's packages; no library is a link, never a card.
        assertTrue(step.contains("state.plans.filter { it.pkg != SetupPackage.NONE }"))
        assertTrue(step.contains("flows.onboarding.noSpace"))
        assertTrue(step.contains("native.setup.noLibrary"))
        assertTrue(step.contains("vm.installWithoutLibrary()"))
        val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        val fnMarker = "fun installWithoutLibrary()"
        assertTrue(vm.contains(fnMarker))
        val fn = vm.substringAfter(fnMarker).substringBefore("\n    }\n")
        assertTrue(fn.contains("choosePackage(SetupPackage.NONE)"))
        assertTrue(fn.contains("install()"))
        // No tier "none": its downloads are the models alone.
        assertEquals(null, catalog.tier("none"))
    }
}
