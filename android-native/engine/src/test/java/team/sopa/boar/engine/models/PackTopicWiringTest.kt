package team.sopa.boar.engine.models

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Setup's topic pills and Knowledge's topic filter are wired to [PackTopic] (adam, Dec 7). */
class PackTopicWiringTest {
    private val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
    private val setup = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
    private val models = File("../app/src/main/java/team/sopa/boar/ui/models/ModelsScreen.kt").readText()

    @Test fun `setup offers the topic packs of its language and downloads the picked ones`() {
        assertTrue(vm.contains("PackTopic.offered(services.catalog, setupLanguage())"))
        assertTrue(vm.contains("fun toggleTopic(id: String)"))
        assertTrue(vm.contains("_state.value.topicIds.mapNotNull(catalog::byId)"))
        // Kept across a restart, and the package step shows when there are topics to pick.
        assertTrue(vm.contains(".put(\"topicIds\", org.json.JSONArray(s.topicIds.toList()))"))
        assertTrue(vm.contains("skipChoice(encyclopedia?.shortfallBytes) && _state.value.topics.isEmpty()"))
    }

    @Test fun `the package step shows the pills, title only`() {
        assertTrue(setup.contains("TopicPills(state, vm)"))
        val marker = "private fun TopicPills("
        assertTrue(setup.contains(marker))
        val pills = setup.substringAfter(marker).substringBefore("\n}\n")
        assertTrue(pills.contains("PackTopic.shortTitle(assetLabel(a))"))
        assertTrue(pills.contains("vm.toggleTopic(a.id)"))
        assertTrue(!pills.contains("assetDescription"))
        assertTrue("a picked pill shows by its fill, no check mark (adam, Dec 7)", !pills.contains("✓") && pills.contains("c.emerald600"))
        assertTrue("a screen reader hears whether a pill is picked", pills.contains("toggleable(on, role = androidx.compose.ui.semantics.Role.Checkbox)"))
    }

    @Test fun `Knowledge filters by one or more topics after the language`() {
        // Several topics at once (adam, Dec 7: "make the pills multiple selection").
        assertTrue(models.contains("MultiChipRow(t(\"native.packs.topic\")"))
        assertTrue(models.contains("PackTopic.filter(byLanguage, shownTopics)"))
        for (dir in listOf("values", "values-pt")) {
            val s = File("../app/src/main/res/$dir/strings_native.xml").readText()
            for (k in listOf("native_packs_topic\"", "native_packs_topicGeneral\"", "native_setup_topicsTitle\"", "native_setup_topicsSub\""))
                assertTrue("$dir $k", s.contains(k))
        }
    }

    @Test fun `Knowledge's topic chips show a picked one by colour, with no check mark`() {
        val browse = File("../app/src/main/java/team/sopa/boar/ui/models/BrowseScreen.kt").readText()
        assertTrue(browse.contains("fun <T : Any> MultiChipRow("))
        val chips = browse.substringAfter("fun <T : Any> MultiChipRow(").substringBefore("\n}\n")
        assertTrue(chips.contains("c.emerald600"))
        assertTrue(!chips.contains("✓"))
        assertTrue("a screen reader hears which chips are on", chips.contains("selectable(on, role = androidx.compose.ui.semantics.Role.Checkbox)"))
    }
}
