package team.sopa.boar.engine.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * BOAR-39: a model whose last load closed the app is blocked ([team.sopa.boar.engine.models.LoadGuard]), so the chat
 * answers with another one, but Models still showed it as "Active" with no button: there was no way to try it again.
 * A blocked active model is not shown as active, so its card shows Use, whose tap confirms it (`loadGuard.confirm`).
 */
class BlockedModelUseTest {
    private val vm = File("../app/src/main/java/team/sopa/boar/models/ModelsViewModel.kt").readText()
    private val screen = File("../app/src/main/java/team/sopa/boar/ui/models/ModelsScreen.kt").readText()

    @Test fun `the models state knows which answer models are blocked`() {
        assertTrue(vm.contains("val blocked: Set<String> = emptySet()"))
        assertTrue(vm.contains("blocked = items.filter { it.kind == AssetKind.LLM && services.loadGuard.isBlocked(it.id) }.map { it.id }.toSet()"))
    }

    @Test fun `a blocked active model is not shown as active, so its card offers Use`() {
        assertTrue(screen.contains("val active = if (a.kind == AssetKind.LLM) a.id == state.activeLlm && a.id !in state.blocked else state.rows[a.id]?.present == true"))
        // The card's last branch is Use, which confirms the model (CR-2's confirmation) before loading it.
        assertTrue(screen.contains("else -> SmallButton(t(\"catalogItemCard.selectUse\"), enabled = !busy) { vm.use(item) }"))
        assertTrue(vm.contains("if (a.kind == AssetKind.LLM) services.loadGuard.confirm(a.id)"))
    }
}
