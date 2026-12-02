package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The debug bench tools' request fields: meaning-all, packs, knowledgeBase, embedBench, a question's expectedKbTitles. */
class DebugBenchFieldsTest {
    private fun refused(json: String, field: String) {
        val e = runCatching { DeviceEval.parseRequest(json) }.exceptionOrNull()
        assertTrue("$json -> $e", e is EvalRequestException && e.message.orEmpty().contains("\"$field\""))
    }

    private val own = """"pipeline":"legacy","evalSetVersion":"embedding-test-v1","questions":[
        {"id":"q01-en","query":"How do plants turn sunlight into chemical energy?","category":"embedding-en","expectedKbTitles":["Photosynthesis"]},
        {"id":"q01-pt","query":"Como as plantas transformam a luz do sol em energia química?"}]"""

    @Test fun `meaning-all is a retrieval value, a made-up one is still refused`() {
        assertEquals(DeviceEval.MEANING_ALL, DeviceEval.parseRequest("""{"requestId":"r","retrieval":"meaning-all"}""").retrieval)
        assertEquals("meaning", DeviceEval.parseRequest("""{"requestId":"r","retrieval":"meaning"}""").retrieval)
        refused("""{"requestId":"r","retrieval":"meaning-some"}""", "retrieval")
    }

    // CodeRabbit on #148: meaning-all scans the library packs, so with Personal Files it would bring library passages in.
    @Test fun `meaning-all is refused with the Personal Files style`() {
        refused("""{"requestId":"r","retrieval":"meaning-all","style":"personal"}""", "retrieval")
        assertEquals("personal", DeviceEval.parseRequest("""{"requestId":"r","style":"personal"}""").style)
    }

    @Test fun `without the new fields a request is as before and runs in any build`() {
        val r = DeviceEval.parseRequest("""{"requestId":"r","models":["qwen3-1.7b"],"retrieval":"balanced","searchOnly":true,"searchArm":"D"}""")
        assertNull(r.packs); assertNull(r.knowledgeBase); assertNull(r.embedBench)
        assertEquals(emptyList<String>(), DeviceEval.debugOnlyFields(r))
        // A question set of its own without expectations runs in any build too.
        val plain = DeviceEval.parseRequest("""{"requestId":"r","pipeline":"legacy","questions":[{"id":"q","query":"Q?"}]}""")
        assertEquals(emptyList<String>(), DeviceEval.debugOnlyFields(plain))
    }

    @Test fun `packs and knowledgeBase are read and are debug-only`() {
        val r = DeviceEval.parseRequest("""{"requestId":"r","packs":["et-l4-granite"," et-l4-bge "],"knowledgeBase":false}""")
        assertEquals(listOf("et-l4-granite", "et-l4-bge"), r.packs)
        assertEquals(false, r.knowledgeBase)
        assertEquals(listOf("packs", "knowledgeBase"), DeviceEval.debugOnlyFields(r))
    }

    @Test fun `bad packs and knowledgeBase are refused`() {
        refused("""{"requestId":"r","packs":[]}""", "packs")
        refused("""{"requestId":"r","packs":"et-l4-granite"}""", "packs")
        refused("""{"requestId":"r","packs":[""]}""", "packs")
        refused("""{"requestId":"r","knowledgeBase":"no"}""", "knowledgeBase")
    }

    @Test fun `own questions may carry the article that answers them, which is debug-only`() {
        val r = DeviceEval.parseRequest("""{"requestId":"r",$own}""")
        val qs = r.questions!!
        assertEquals(listOf("Photosynthesis"), qs[0].expectedKbTitles)
        assertEquals("embedding-en", qs[0].category)
        assertEquals(emptyList<String>(), qs[1].expectedKbTitles)
        assertEquals("embedding-test-v1", qs[1].setVersion)
        assertEquals(listOf("expectedKbTitles"), DeviceEval.debugOnlyFields(r))
        refused("""{"requestId":"r","pipeline":"legacy","questions":[{"id":"q","query":"Q?","expectedKbTitles":"Photosynthesis"}]}""", "expectedKbTitles")
    }

    @Test fun `every debug field together is named, meaning-all included`() {
        val r = DeviceEval.parseRequest("""{"requestId":"r","retrieval":"meaning-all","packs":["p"],"knowledgeBase":true,$own}""")
        assertEquals(listOf("retrieval", "packs", "knowledgeBase", "expectedKbTitles"), DeviceEval.debugOnlyFields(r))
        val e = DeviceEval.parseRequest("""{"requestId":"r","embedBench":{}}""")
        assertEquals(listOf("embedBench"), DeviceEval.debugOnlyFields(e))
    }

    @Test fun `embedBench runs alone and its object is checked when the request is read`() {
        val r = DeviceEval.parseRequest("""{"requestId":"eb-bge-1","embedBench":{"limit":200,"pack":"et-l4-bge"}}""")
        assertEquals(EmbedBench.Config(limit = 200, pack = "et-l4-bge"), r.embedBench)
        refused("""{"requestId":"r","embedBench":{},"models":["qwen3-1.7b"]}""", "embedBench")
        refused("""{"requestId":"r","embedBench":"bge"}""", "embedBench")
        refused("""{"requestId":"r","embedBench":{"model":"../../etc/x.gguf"}}""", "embedBench")
    }
}
