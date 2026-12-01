package team.sopa.boar.engine.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * CodeRabbit (BoarServices.reloadForTweaks): an engine setting changed while an answer was being written kept the old
 * model, and the next load reused it (same file, same engine) with the old setup for every later answer.
 */
class ResidentReloadTest {
    private fun needed(sameFile: Boolean = true, loaded: Boolean = true, repack: Boolean = false, sameEngine: Boolean = true,
                       settingsChanged: Boolean = false, answering: Boolean = false) =
        ResidentReload.needed(sameFile, loaded, repack, sameEngine, settingsChanged, answering)

    @Test fun `the loaded model is reused when nothing changed`() {
        assertFalse(needed())
    }

    @Test fun `another file, no model, a repack or another engine loads again`() {
        assertTrue(needed(sameFile = false)); assertTrue(needed(loaded = false)); assertTrue(needed(repack = true)); assertTrue(needed(sameEngine = false))
    }

    @Test fun `a setting changed while it answered reloads at the next load, never under an answer`() {
        assertTrue(needed(settingsChanged = true))
        assertFalse(needed(settingsChanged = true, answering = true))
    }

    @Test fun `the host marks the change before waiting and reloads the model at the next load`() {
        val s = File("../app/src/main/java/team/sopa/boar/app/BoarServices.kt").readText()
        assertTrue(s.contains("fun reloadForTweaks() { host.settingsChanged(); lifeScope.launch { if (stopAnswersAndWait()) host.unload(onlyIfIdle = true) } }"))
        val marker = "override suspend fun load(modelId: String): StepEngine? = lock.withLock {"
        assertTrue(s.contains(marker))
        val load = s.substringAfter(marker).substringBefore("SessionEngine(session!!")
        assertTrue(load.contains("ResidentReload.needed(filename == asset.filename, session != null, reload, provider === residentProvider, staleSettings, session?.isGenerating == true)"))
        assertTrue(load.contains("staleSettings = false"))
    }
}
