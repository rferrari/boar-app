package team.sopa.boar.engine.eval

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** CodeRabbit's findings on PR #127 (validator, 27 Nov), logged on BOAR-97 for 2.2.0. */
class Boar97FindingsTest {
    private val app = "../app/src/main/java/team/sopa/boar"

    // (1) An engine change unloaded the model even if an answer started between the wait and the unload.
    @Test fun `an engine change never unloads a model that is answering`() {
        val s = File("$app/app/BoarServices.kt").readText()
        assertTrue(s.contains("fun reloadForTweaks() { host.settingsChanged(); lifeScope.launch { if (stopAnswersAndWait()) host.unload(onlyIfIdle = true) } }"))
        assertTrue(s.contains("suspend fun unload(onlyIfIdle: Boolean = false) = lock.withLock {"))
        assertTrue(s.contains("if (onlyIfIdle && session?.isGenerating == true) return@withLock"))
    }

    // (2) The Device setup test has to require the engine rows in the Engine group, not only somewhere in the file.
    @Test fun `Device setup's Engine group shows the engine rows`() {
        val setup = File("$app/ui/eval/DeviceSetup.kt").readText()
        val engine = setup.substringAfter("t(\"native.deviceSetup.engine\")").substringBefore("\n        }\n")
        assertTrue(engine.contains("EngineRows(services)"))
    }

    // (3) The telemetry's last-evaluation line read the run's JSONL on the screen's thread.
    @Test fun `the last evaluation line is read off the screen's thread`() {
        val setup = File("$app/ui/eval/DeviceSetup.kt").readText()
        val telemetry = setup.substringAfter("val evals").substringBefore("// Decimal GB")
        assertFalse(telemetry.contains("remember(evals)"))
        assertTrue(telemetry.contains("produceState"))
        assertTrue(telemetry.contains("withContext(kotlinx.coroutines.Dispatchers.IO)"))
    }
}
