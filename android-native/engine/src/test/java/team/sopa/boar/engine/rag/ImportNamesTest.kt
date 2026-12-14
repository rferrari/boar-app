package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** adam, Dec 13: a collection's name is optional. Left empty, it is the next "Import N" ("Importação N"). */
class ImportNamesTest {
    @Test fun `the first unnamed import is Import 1`() {
        assertEquals("Import 1", ImportNames.next(emptyList(), "Import"))
        assertEquals("Importação 1", ImportNames.next(listOf("Receitas"), "Importação"))
    }

    @Test fun `the next number follows the highest taken, whatever the case`() {
        assertEquals("Import 4", ImportNames.next(listOf("Import 1", "import 3", "Trip notes"), "Import"))
    }

    @Test fun `a name that only starts like one doesn't count`() {
        assertEquals("Import 1", ImportNames.next(listOf("Import 2 notes", "Imports 5", "Import"), "Import"))
    }

    @Test fun `the screen imports without a name and the view model names it`() {
        val main = "../app/src/main"
        val screen = File("$main/java/team/sopa/boar/ui/documents/DocumentsScreen.kt").readText()
        assertFalse(screen.contains("nameMissing"))
        val vm = File("$main/java/team/sopa/boar/documents/DocumentsViewModel.kt").readText()
        assertTrue(vm.contains("fun import(uris: List<Uri>, typed: String)"))
        val import = vm.substringAfter("fun import(uris: List<Uri>, typed: String)").substringBefore("\n    }\n")
        assertTrue(import.contains("ImportNames.next("))
        assertTrue(import.contains("native.documents.importBase"))
        assertTrue(File("$main/res/values/strings_native.xml").readText().contains("name=\"native_documents_importBase\" formatted=\"false\">Import<"))
        assertTrue(File("$main/res/values-pt/strings_native.xml").readText().contains("name=\"native_documents_importBase\" formatted=\"false\">Importação<"))
        assertTrue(File("$main/res/values/strings.xml").readText().contains("name=\"personalDocumentsManager_namePlaceholder\" formatted=\"false\">Collection name (optional)<"))
        assertTrue(File("$main/res/values-pt/strings.xml").readText().contains("name=\"personalDocumentsManager_namePlaceholder\" formatted=\"false\">Nome da coleção (opcional)<"))
    }

    // CodeRabbit on PR 195: between an import's end and the list's refresh, its name was free again.
    @Test fun `a finished import's name stays taken, the list is refreshed as running clears`() {
        val vm = File("../app/src/main/java/team/sopa/boar/documents/DocumentsViewModel.kt").readText()
        assertTrue(vm.contains("} finally {"))
        val end = vm.substringAfter("} finally {").substringBefore("runNextImport()")
        assertTrue(end, end.contains("copy(stage = null, running = null, collections = saved ?: it.collections)"))
        assertFalse(end, end.contains("refresh()"))
    }

    // adam, Dec 14: a collection is removed from the bin icon alone, no "Remove" word beside it; the word stays for TalkBack.
    @Test fun `a collection's remove is the bin icon alone, named for TalkBack`() {
        val screen = File("../app/src/main/java/team/sopa/boar/ui/documents/DocumentsScreen.kt").readText()
        assertTrue(screen.contains("for (col in state.collections)") && screen.contains("removing?.let"))
        val row = screen.substringAfter("for (col in state.collections)").substringBefore("removing?.let")
        assertTrue(row, row.contains("R.drawable.ic_delete") && row.contains("description = t(\"common.remove\")"))
        assertFalse(row, row.contains("Text(t(\"common.remove\")"))
    }
}
