package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam, Dec 14: no collection name. Each picked file is its own import, named after the file; several picked at once are
 * several imports. A name already taken gets a number.
 */
class ImportNamesTest {
    private val main = "../app/src/main"
    private val vm by lazy { File("$main/java/team/sopa/boar/documents/DocumentsViewModel.kt").readText() }
    private val screen by lazy { File("$main/java/team/sopa/boar/ui/documents/DocumentsScreen.kt").readText() }

    @Test fun `a free file name is the import's name`() {
        assertEquals("trip.pdf", ImportNames.unique("trip.pdf", emptyList()))
        assertEquals("trip.pdf", ImportNames.unique("trip.pdf", listOf("notes.md", "trip.pdf.bak")))
    }

    @Test fun `the same file name again gets the next number, whatever the case`() {
        assertEquals("trip.pdf (2)", ImportNames.unique("trip.pdf", listOf("Trip.PDF")))
        assertEquals("trip.pdf (4)", ImportNames.unique("trip.pdf", listOf("trip.pdf", "trip.pdf (2)", "TRIP.pdf (3)")))
        // CodeRabbit on PR 195: spaces around a name don't make it a different one.
        assertEquals("trip.pdf (2)", ImportNames.unique(" trip.pdf ", listOf("trip.pdf")))
        assertEquals("trip.pdf (3)", ImportNames.unique("trip.pdf", listOf(" trip.pdf", "trip.pdf (2) ")))
    }

    @Test fun `the view model imports each file as its own import, named after the file`() {
        assertTrue(vm.contains("fun import(uris: List<Uri>)"))
        assertFalse(vm.contains("typed"))
        assertTrue(vm.contains("for (uri in uris)"))
        val each = vm.substringAfter("for (uri in uris)").substringBefore("} finally {")
        assertTrue(each, each.contains("ImportNames.unique(file.name"))
        assertTrue(each, each.contains("listOf(file), name"))
        // One file that can't be read doesn't stop the others; a stop still stops.
        assertTrue(each, each.contains("catch (e: kotlinx.coroutines.CancellationException) { throw e }") && each.contains("errors +="))
    }

    @Test fun `the screen has no name field`() {
        assertTrue(screen.contains("vm.import(uris)"))
        assertFalse(screen.contains("namePlaceholder") || screen.contains("BasicTextField"))
        for (f in listOf("values/strings.xml", "values-pt/strings.xml", "values/strings_native.xml", "values-pt/strings_native.xml")) {
            val xml = File("$main/res/$f").readText()
            assertFalse(f, xml.contains("personalDocumentsManager_namePlaceholder") || xml.contains("native_documents_importBase"))
        }
    }

    @Test fun `an import named after its one file doesn't show the file name twice`() {
        assertTrue(screen.contains("for (col in state.collections)") && screen.contains("removing?.let"))
        val row = screen.substringAfter("for (col in state.collections)").substringBefore("removing?.let")
        assertTrue(row, row.contains("filter { it.isNotBlank() && it.trim() != col.name.trim() }"))
    }

    // CodeRabbit on PR 195: between an import's end and the list's refresh, its name was free again.
    @Test fun `a finished import's name stays taken, the list is refreshed as running clears`() {
        assertTrue(vm.contains("} finally {"))
        val end = vm.substringAfter("} finally {").substringBefore("runNextImport()")
        assertTrue(end, end.contains("stage = null, running = null, collections = saved() ?: it.collections"))
        // Read inside the update, never before it: a list read earlier could bring back an import removed meanwhile.
        assertFalse(vm.contains("val saved ="))
        assertFalse(end, end.contains("refresh()"))
    }

    // adam, Dec 14: an import is removed from the bin icon alone, no "Remove" word beside it; the word stays for TalkBack.
    @Test fun `an import's remove is the bin icon alone, named for TalkBack`() {
        val row = screen.substringAfter("for (col in state.collections)").substringBefore("removing?.let")
        assertTrue(row, row.contains("R.drawable.ic_delete") && row.contains("description = t(\"common.remove\")"))
        assertFalse(row, row.contains("Text(t(\"common.remove\")"))
    }

    // adam, Dec 14: tap an import to read the text BOAR stored from it, passage by passage.
    @Test fun `a tap on an import opens its stored text`() {
        val row = screen.substringAfter("for (col in state.collections)").substringBefore("removing?.let")
        assertTrue(row, row.contains("clickable { inspecting = col }"))
        assertTrue(screen.contains("ImportPassages(col, vm) { inspecting = null }"))
        val page = File("$main/java/team/sopa/boar/ui/documents/ImportPassages.kt").readText()
        assertTrue(page.contains("BackHandler { onBack() }") && page.contains("vm.passages(col.id)") && page.contains("LazyColumn") && page.contains("SelectionContainer"))
        assertTrue(page.contains("native.documents.passagesFailed") && !page.contains("getOrDefault(emptyList())"))
        assertTrue(vm.contains("suspend fun passages(id: String)"))
        assertTrue(vm.substringAfter("suspend fun passages(id: String)").substringBefore("\n    }").let { it.contains("Dispatchers.IO") && it.contains("collectionPassages(id)") })
        for (f in listOf("values/strings_native.xml", "values-pt/strings_native.xml")) {
            val xml = File("$main/res/$f").readText()
            for (k in listOf("native_documents_passagesFailed", "native_documents_passagesNote_one", "native_documents_passagesNote_other", "native_documents_noPassages"))
                assertTrue("$f $k", xml.contains("name=\"$k\""))
        }
    }

    // adam, Dec 14: no on/off switch and no "View text" line on an import. Every import is searched; one switched off
    // before is on again, since nothing could switch it back.
    @Test fun `an import has no switch and no View text line, and none stays off`() {
        val row = screen.substringAfter("for (col in state.collections)").substringBefore("removing?.let")
        assertFalse(row, row.contains("Switch(") || row.contains("viewText"))
        assertFalse(screen.contains("material3.Switch") || vm.contains("fun setActive"))
        for (f in listOf("values/strings_native.xml", "values-pt/strings_native.xml")) assertFalse(f, File("$main/res/$f").readText().contains("native_documents_viewText"))
        val db = team.sopa.boar.engine.db.JdbcSqlite()
        KnowledgeBase(db).apply { createCollection("c1", "a.pdf", "a.pdf", 1, 1, 10); setCollectionActive("c1", false) }
        assertTrue(KnowledgeBase(db).collections().single().active)
    }

    // adam, Dec 14: an import's row says only "N passages" (it is always one file), counted as its text page counts
    // them: without the file's card. No "chunk" in the app's words.
    @Test fun `an import's row says only its passages, counted without the card`() {
        val row = screen.substringAfter("for (col in state.collections)").substringBefore("removing?.let")
        assertFalse(row, row.contains("docCount"))
        assertTrue(row, row.contains("t(\"personalDocumentsManager.chunkCount\", \"count\" to col.passages)"))
        val en = File("$main/res/values/strings.xml").readText()
        assertTrue(en.contains("chunkCount_one\" formatted=\"false\">{{count}} passage<") && en.contains("chunkCount_other\" formatted=\"false\">{{count}} passages<"))
        for (f in listOf("values/strings.xml", "values/strings_native.xml")) assertFalse(f, File("$main/res/$f").readLines().any { "personalDocumentsManager" in it && "chunk" in it.substringAfter(">") })
        val kb = KnowledgeBase(team.sopa.boar.engine.db.JdbcSqlite())
        kb.createCollection("c1", "a.pdf", "a.pdf", 1, 3, 10)
        for (i in 0 until 2) kb.insertChunk(Chunk("c1-doc0-a-c$i", "c1-doc0-a", "a", "body $i", collectionId = "c1"), floatArrayOf(1f))
        kb.insertChunk(Chunk("c1-doc0-a" + OwnFiles.CARD_SUFFIX, "c1-doc0-a", "a", "card", collectionId = "c1"), floatArrayOf(1f))
        assertEquals(2L, kb.collections().single().passages)
        assertEquals(kb.collectionPassages("c1").size.toLong(), kb.collections().single().passages)
    }

    // CodeRabbit on PR 195: with no switch, the "not found" hint points to importing, and the guide's sources paragraph
    // says a card opens the reader (the "Read the whole article" control is gone).
    @Test fun `the not-found hint and the guide match imports without a switch`() {
        for (f in listOf("values/strings_native.xml", "values-pt/strings_native.xml")) {
            val hint = File("$main/res/$f").readLines().single { "native_personal_notFoundHint" in it }
            assertFalse(f, hint.contains("switched on") || hint.contains("ligada") || hint.contains("collection") || hint.contains("coleção"))
        }
        for (g in listOf("en", "pt")) {
            val guide = File("$main/assets/boar-guide/$g.md").readText()
            assertFalse(g, guide.contains("Read the whole article") || guide.contains("Ler o artigo inteiro"))
        }
    }
}
