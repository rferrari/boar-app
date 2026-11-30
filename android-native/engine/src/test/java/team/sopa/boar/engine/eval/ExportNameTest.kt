package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

/** adam, 30 Nov: "instead just eva, write boar-eval-… clear the date format more human reading". */
class ExportNameTest {
    @Test fun `a run's file is boar-eval with its start in the phone's time`() {
        val sp = TimeZone.getTimeZone("America/Sao_Paulo")
        assertEquals("boar-eval-2026-11-30-1939.jsonl", ExportName.of("eval-2026-11-30T22-39-50-280Z", "jsonl", sp))
        assertEquals("boar-eval-2026-11-30-1939.csv", ExportName.of("eval-2026-11-30T22-39-50-280Z", "csv", sp))
    }

    @Test fun `a run id it can't read keeps a plain name`() {
        assertEquals("boar-eval.jsonl", ExportName.of(null, "jsonl", TimeZone.getTimeZone("UTC")))
        assertEquals("boar-eval-odd-id.csv", ExportName.of("odd-id", "csv", TimeZone.getTimeZone("UTC")))
    }
}
