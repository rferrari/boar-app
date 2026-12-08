package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam, Dec 8: "maybe we need to upgrade how we measure". The 2.2 evolution numbers had right values and wrong
 * conditions (24 of 64): internal packs read as BOAR's, desktop as phone, lock-screen timings as speed. Every run now
 * writes what it ran on (RunManifest), and every phone row says whether its timing counts (RowValidity).
 */
class RunManifestTest {
    private val m = RunManifest(
        runId = "eval-1", kind = RunManifest.PHONE, createdAt = 1L, appVersion = "2.2.0", buildCommit = "abc12345",
        device = "Xiaomi POCO F3", totalRamBytes = 8_000_000_000L,
        models = listOf(RunManifest.Item("lfm3-1.7b-br-q4km", "models/lfm3.gguf", 1_115_637_248L, "2e86")),
        packs = listOf(RunManifest.Item("local-wiki-core-pt-6000c-r2-2026.12", "corpus/wiki-core-pt-6000c-r2-2026.12.sqlite", 10L, null)),
        searchModel = RunManifest.Item("granite-r2", "models/embedding.gguf", 115L, "beef"),
        styles = listOf("succinct"), creativity = "balanced", temperature = 0.3f, questionSets = listOf("portuguese-v1"),
    )

    @Test fun `a manifest round-trips through its file`() {
        val dir = kotlin.io.path.createTempDirectory("manifest").toFile()
        try {
            val f = m.write(dir)
            assertEquals("eval-1.manifest.json", f.name)
            assertEquals(m, RunManifest.read(f))
        } finally { dir.deleteRecursively() }
    }

    @Test fun `a manifest names what a comparison must match`() {
        assertEquals(RunManifest.SCHEMA, m.schema)
        val key = m.comparisonKey()
        assertTrue(key.contains("phone"))
        assertTrue(key.contains("local-wiki-core-pt-6000c-r2-2026.12"))
        assertTrue(key.contains("balanced"))
        assertEquals(key, m.copy(runId = "eval-2", models = emptyList()).comparisonKey())
        assertFalse(key == m.copy(kind = RunManifest.DESKTOP).comparisonKey())
        assertFalse(key == m.copy(packs = emptyList()).comparisonKey())
    }

    @Test fun `a row's timing counts only with the screen on and the phone not hot`() {
        assertTrue(RowValidity.timingValid(screenOn = true, thermalStatus = 0))
        assertTrue(RowValidity.timingValid(screenOn = true, thermalStatus = 2))
        assertFalse(RowValidity.timingValid(screenOn = false, thermalStatus = 0))
        assertFalse(RowValidity.timingValid(screenOn = true, thermalStatus = 3))
        // Unknown (a desktop row, an older phone): counts.
        assertTrue(RowValidity.timingValid(screenOn = null, thermalStatus = null))
        assertNull(RowValidity.reason(screenOn = true, thermalStatus = 1))
        assertEquals("screen-off", RowValidity.reason(screenOn = false, thermalStatus = 0))
        assertEquals("thermal-3", RowValidity.reason(screenOn = true, thermalStatus = 3))
    }

    @Test fun `the phone and the desktop runners write a manifest and the phone rows their validity`() {
        val phone = File("../app/src/main/java/team/sopa/boar/eval/DeviceEvalRunner.kt").readText()
        assertTrue(phone.contains("RunManifest("))
        assertTrue(phone.contains("kind = RunManifest.PHONE"))
        assertTrue(phone.contains("\"timingValid\""))
        assertTrue(phone.contains("\"screenOn\""))
        val desktop = File("src/test/java/team/sopa/boar/engine/eval/DesktopRunner.kt").readText()
        assertTrue(desktop.contains("kind = RunManifest.DESKTOP"))
    }

    @Test fun `the scorecard's times leave out rows whose timing doesn't count`() {
        val src = File("src/main/java/team/sopa/boar/engine/eval/Scorecard.kt").readText()
        assertTrue(src.contains("timingValid"))
    }

    @Test fun `a row read twice keeps the worse reading, a screen off at its start included`() {
        assertEquals(false to 3, RowValidity.worst(false to 1, true to 3))
        assertEquals(true to 2, RowValidity.worst(true to 2, true to 0))
        assertEquals(null to null, RowValidity.worst(null to null, null to null))
    }

    @Test fun `a run without the knowledge base is not compared with one that searched it`() {
        assertTrue(m.copy(knowledgeBase = true).comparisonKey() != m.copy(knowledgeBase = false).comparisonKey())
    }

    @Test fun `the runners list only the packs the search opened`() {
        val phone = File("../app/src/main/java/team/sopa/boar/eval/DeviceEvalRunner.kt").readText()
        val marker = "private fun writeManifest("
        assertTrue(phone.contains(marker))
        val write = phone.substringAfter(marker).substringBefore("\n    }\n")
        assertTrue(write.contains("retrieval?.packs"))
        assertFalse(write.contains("listFiles"))
        val desktop = File("src/test/java/team/sopa/boar/engine/eval/DesktopRunner.kt").readText()
        assertTrue(desktop.contains("packs = packs.map"))
    }
}
