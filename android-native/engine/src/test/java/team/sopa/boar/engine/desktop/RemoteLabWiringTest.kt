package team.sopa.boar.engine.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.labs.LabDefaults
import java.io.File

/** BOAR Remote is for team builds: nothing of it reaches a release, and the chat asks it at the right point. */
class RemoteLabWiringTest {
    private fun app(p: String) = File("../app/$p").readText()
    private fun section(s: String, from: String, to: String): String {
        assertTrue(from, s.contains(from))
        return s.substringAfter(from).also { assertTrue(to, it.contains(to)) }.substringBefore(to)
    }

    @Test fun `not in a release, and off until a computer is paired`() {
        assertFalse(app("src/labs/released.txt").lines().any { it.substringBefore('#').trim().startsWith("remote") })
        assertFalse("remote" in LabDefaults.ON || "remote" in LabDefaults.PENDING_ALPHA)
        assertTrue(app("src/labs/plugins/remote/plugin.properties").lines().contains("unlisted=true"))
    }

    @Test fun `the camera and the pairing screen are declared only by the plugin`() {
        val main = app("src/main/AndroidManifest.xml")
        assertFalse(main.contains("permission.CAMERA") || main.contains("PairActivity") || main.contains("\"boar\""))
        assertTrue(app("src/labs/plugins/remote/AndroidManifest.xml").contains("permission.CAMERA"))
        val gradle = app("build.gradle.kts")
        assertTrue(gradle.contains("if (experimental && plugin.inBuild() && plugin.dir.resolve(\"AndroidManifest.xml\").isFile)"))
        assertTrue(gradle.contains("if (labPlugins.any { it.id == \"remote\" && it.inBuild() }) {"))
    }

    @Test fun `no code outside the plugin names its classes`() {
        val outside = listOf("../app/src/main/java", "../app/src/labs/java").flatMap { File(it).walk().filter { f -> f.extension == "kt" }.toList() }
        assertTrue(outside.size > 50)
        assertEquals(emptyList<String>(), outside.filter { "labs.remote." in it.readText().replace("native.labs.remote.", "") }.map { it.name })
    }

    @Test fun `the chat asks the computer after the plugins and before loading a model`() {
        val send = section(app("src/main/java/team/sopa/boar/chat/ChatViewModel.kt"), "private fun send(query: String", "job?.invokeOnCompletion")
        val order = listOf("else AnswerTools.run(", "RemoteRoute.asks(tool?.tool, skipTools, deep, personal,", "RemoteAsk.Outcome.Phone -> {", "val session = if (instant != null || staged || byRemote) null else services.activeSession()")
        assertEquals(order.map { send.indexOf(it) }, order.map { send.indexOf(it) }.filter { it >= 0 }.sorted())
        assertTrue(section(send, "is team.sopa.boar.engine.desktop.RemoteAsk.Outcome.Phone -> {", "else -> Unit").contains("restartText()"))
        assertTrue(send.contains("if (skipTools || personal || fromRemote != null ||"))
        // The files are looked at before the question leaves; a look that fails keeps it here.
        val files = "!withContext(Dispatchers.IO) { runCatching { services.retriever.readsOwnFiles(q) {"
        val look = section(send, files, "RemoteAnswers.answer(answerer, turns,")
        // The answer's own search, follow-ups and plugins' stages included.
        assertTrue(look.contains("FollowUp.search(q, history,") && look.contains("services.search(it, team.sopa.boar.engine.answer.AnswerPipeline.ANSWER_CONTEXT_CHUNKS)"))
        assertTrue(look.contains("} }.getOrDefault(true) }) {"))
        assertTrue(send.contains(files) && send.indexOf(files) < send.indexOf("RemoteAnswers.answer(answerer, turns,"))
        // Only a question that passed the look is marked free to go, and the mark is kept with the phone's answer.
        assertTrue(look.contains("} }.getOrDefault(true) }) {\n                    mayLeave = true\n"))
        assertEquals(1, Regex("mayLeave = true").findAll(send).count())
        assertTrue(send.contains("?.why?.key), mayLeave = mayLeave)"))
        val receipt = app("src/main/java/team/sopa/boar/chat/Receipt.kt")
        assertTrue(receipt.contains("if (mayLeave) \"mayLeave\" to JsonPrimitive(true)") && receipt.contains("mayLeave = s(\"mayLeave\") == \"true\")"))
        assertTrue(send.contains("RemoteRoute.turns(q, history.turns, prior.map { m ->") && send.contains("m.receipt?.path, m.receipt?.tool, mayLeave = m.receipt?.by == Receipt.BY_REMOTE || m.receipt?.mayLeave == true)"))
    }

    @Test fun `the header looks for the computer only while the chat is on screen and one is paired`() {
        val header = section(app("src/main/java/team/sopa/boar/ui/chat/ChatScreen.kt"), "private fun Header(", "ConnectionLine(state.online,")
        assertTrue(header.contains("repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { team.sopa.boar.plugins.RemoteAnswers.watch() }"))
        assertTrue(header.contains("state.modelLabel, remoteModel)"))
        val watch = section(app("src/main/java/team/sopa/boar/plugins/RemoteAnswers.kt"), "suspend fun watch()", "fun cancel()")
        assertTrue(watch.contains("val a = current()") && watch.contains("if (a == null) null else"))
        // The phone answered instead: the header says so at once.
        val phone = section(app("src/main/java/team/sopa/boar/chat/ChatViewModel.kt"), "is team.sopa.boar.engine.desktop.RemoteAsk.Outcome.Phone -> {", "else -> Unit")
        assertTrue(phone.contains("RemoteAnswers.here.value = null"))
    }

    @Test fun `Stop reaches the computer`() {
        val stop = section(app("src/main/java/team/sopa/boar/chat/ChatViewModel.kt"), "    fun stop() {", "\n    }")
        assertTrue(stop.contains("RemoteAnswers.cancel()"))
        // The answerer that has the question, also when its plugin was turned off or its computer forgotten meanwhile.
        val send = section(app("src/main/java/team/sopa/boar/chat/ChatViewModel.kt"), "private fun send(query: String", "job?.invokeOnCompletion")
        assertTrue(send.contains("RemoteAnswers.answer(answerer, turns,") && !send.contains("answerer.answer("))
        val slot = app("src/main/java/team/sopa/boar/plugins/RemoteAnswers.kt")
        assertTrue(slot.contains("fun cancel() { asked?.let { runCatching { it.cancel() } } }"))
        // The question to stop is read at the tap, not on the thread that closes it: by then the next one may be asked.
        val lab = app("src/labs/plugins/remote/java/team/sopa/boar/labs/remote/RemoteLab.kt")
        assertTrue(lab.contains("override fun cancel() { val a = asking ?: return; thread("))
    }

    @Test fun `a pairing cancelled while it waits saves nothing`() {
        val f = app("src/labs/plugins/remote/java/team/sopa/boar/labs/remote/PairActivity.kt")
        val pair = section(f, "private fun pair(", "return Step.Paired(label)")
        val order = listOf("for (url in link.urls) {", "if (cancelled()) return null", "client.pair(url,", "if (cancelled()) return null", "store.save(", "LabPrefs.setEnabled(")
        var at = 0
        for (o in order) { at = pair.indexOf(o, at); assertTrue(o, at >= 0); at += o.length }
        assertTrue(f.contains("::openBoar, ::finish) { isFinishing }"))
    }

    @Test fun `two pack copies never count the same free space`() {
        val copy = section(app("src/labs/plugins/remote/java/team/sopa/boar/labs/remote/PackCopies.kt"), "synchronized(reserved) {", "            }\n")
        assertTrue(copy.contains("reserved.filterKeys") && copy.contains("StorageBudget.check(") && copy.contains("reserved[pack.file] = pack.sizeBytes"))
    }

    @Test fun `a camera that can't open shows the other way to scan`() {
        val s = app("src/labs/plugins/remote/java/team/sopa/boar/labs/remote/QrScanner.kt")
        assertTrue(section(s, "ProcessCameraProvider.awaitInstance", "DisposableEffect(Unit) {").contains("catch (e: CancellationException) {"))
        assertTrue(s.contains("failed()"))
        assertTrue(app("src/labs/plugins/remote/java/team/sopa/boar/labs/remote/RemoteLab.kt").contains("onFailed = { scanning = false; note = \"native.labs.remote.cameraDenied\" }"))
    }

    @Test fun `every reason the phone answered has its line, in EN and PT`() {
        for (d in listOf("values", "values-pt")) {
            val s = app("src/labs/plugins/remote/res/$d/strings_lab_remote.xml")
            for (w in RemoteAsk.Why.entries) for (k in listOf("byPhone_${w.key}", "status_${w.key}", "byComputer_local")) assertTrue("$d $k", s.contains("name=\"native_labs_remote_$k\""))
        }
    }
}
