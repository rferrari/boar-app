package team.sopa.boar.engine.eval

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** adam, 27 Nov: Evaluation's JSONL and CSV are saved on the phone (Save as), not handed to the share sheet. */
class EvalSaveOnPhoneTest {
    private val vm = java.io.File("../app/src/main/java/team/sopa/boar/eval/EvaluationViewModel.kt").readText()
    // 2.2.0: the export buttons are on the run page (EvalRun.kt).
    private val screen = java.io.File("../app/src/main/java/team/sopa/boar/ui/eval/EvalRun.kt").readText()

    @Test fun `JSONL and CSV open Save as and write the file there, no share sheet`() {
        assertFalse(vm.contains("ACTION_SEND") || vm.contains("fun exportIntent("))
        assertTrue(vm.contains("suspend fun saveTo(format: String, uri: android.net.Uri): Boolean"))
        assertTrue(screen.contains("ActivityResultContracts.CreateDocument(\"text/csv\")"))
        assertTrue(screen.contains("ActivityResultContracts.CreateDocument(\"application/octet-stream\")"))
        assertTrue(screen.contains("vm.saveTo(") && !screen.contains("vm.exportIntent("))
        for (d in listOf("values", "values-pt")) {
            val x = java.io.File("../app/src/main/res/$d/strings_native.xml").readText()
            assertTrue(d, x.contains("name=\"native_eval_fileSaved\"") && x.contains("name=\"native_eval_fileSaveFailed\""))
        }
    }
}
