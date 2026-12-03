package team.sopa.boar.engine.labs

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * adam, Dec 2: "on designer when a new image is made, scroll the media gallery to the last one". The strip under the canvas
 * (newest first) scrolls to the new picture when one finishes, and only then: not when the page opens, not after a delete.
 */
class DesignerGalleryScrollTest {
    private val screen = java.io.File("../app/src/labs/plugins/designer/java/team/sopa/boar/labs/designer/ImageLabScreen.kt").readText()

    private fun strip(): String {
        val start = "private fun HistoryStrip("
        assertTrue(screen.contains(start))
        val after = screen.substringAfter(start)
        assertTrue(after.contains("/** Designer's tools"))
        return after.substringBefore("/** Designer's tools")
    }

    @Test fun `the strip scrolls to the newest picture when a new one finishes`() {
        val s = strip()
        assertTrue(s.contains("rememberLazyListState()") && s.contains("state = list"))
        // Keyed to the newest picture: the effect runs when it changes, and scrolls to it (index 0, newest first).
        assertTrue(s.contains("LaunchedEffect(newest)") && s.contains("list.animateScrollToItem(0)"))
        assertTrue(s.contains("val newest = state.gallery.firstOrNull()"))
    }

    @Test fun `no jump when the page opens or a picture is deleted`() {
        val s = strip()
        // What was newest when the strip appeared is remembered, and the decision is DesignerGallery.scrollsToNewest
        // (its behaviour: DesignerGalleryTest): opening the page doesn't scroll; a delete leaves an older newest.
        assertTrue(s.contains("var seen by remember { mutableStateOf(newest?.lastModified() ?: 0L) }"))
        assertTrue(s.contains("DesignerGallery.scrollsToNewest(newest?.lastModified(), seen)"))
    }

    @Test fun `the new picture is the selected one in the strip`() {
        val s = strip()
        assertTrue(s.contains("val sel = f == state.image"))
        // A finished drawing becomes the shown one (state.image), which the strip outlines.
        val lab = java.io.File("../app/src/labs/plugins/designer/java/team/sopa/boar/labs/designer/ImageLab.kt").readText()
        assertTrue(lab.contains("it.copy(phase = null, image = d.file"))
    }
}
