package team.sopa.boar.engine.eval

import org.junit.Assert.assertTrue
import org.junit.Test

/** adam, 27 Nov: Evaluation's expected time names no test phone ("from the F3's medians"). */
class EvalExpectedLabelTest {
    @Test fun `the expected time without a run on this phone says typical timings, not the F3`() {
        for ((d, want) in listOf("values" to "from typical timings", "values-pt" to "por tempos típicos")) {
            val x = java.io.File("../app/src/main/res/$d/strings_native.xml").readText()
            assertTrue(d, x.contains("name=\"native_eval_expected_fromSeed\" formatted=\"false\">$want<"))
            assertTrue(d, !Regex("name=\"native_eval_[^\"]*\"[^>]*>[^<]*\\bF3\\b").containsMatchIn(x))
        }
    }
}
