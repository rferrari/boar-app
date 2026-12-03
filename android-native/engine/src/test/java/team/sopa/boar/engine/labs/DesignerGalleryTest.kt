package team.sopa.boar.engine.labs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the history strip scrolls to the front (CodeRabbit, PR 151: the decision, apart from the strip's wiring). */
class DesignerGalleryTest {
    @Test fun `opening the page with drawings doesn't scroll - the strip starts from the newest`() {
        val newest = 1_000L
        assertFalse(DesignerGallery.scrollsToNewest(newest, seen = newest))
    }

    @Test fun `an empty gallery never scrolls`() {
        assertFalse(DesignerGallery.scrollsToNewest(null, seen = 0L))
        assertFalse(DesignerGallery.scrollsToNewest(null, seen = 1_000L))
    }

    @Test fun `a new drawing scrolls the strip to it, also the first one in an empty gallery`() {
        assertTrue(DesignerGallery.scrollsToNewest(2_000L, seen = 1_000L))
        assertTrue(DesignerGallery.scrollsToNewest(500L, seen = 0L))
    }

    @Test fun `deleting the newest drawing doesn't scroll - the one before it is older than what was seen`() {
        assertFalse(DesignerGallery.scrollsToNewest(900L, seen = 1_000L))
    }
}
