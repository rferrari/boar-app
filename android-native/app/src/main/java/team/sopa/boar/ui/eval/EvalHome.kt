package team.sopa.boar.ui.eval

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import team.sopa.boar.eval.EvaluationState
import team.sopa.boar.eval.EvaluationViewModel
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar

/**
 * The Evaluation's entry (2.2.0, BOAR-97): a big New evaluation card, then every run kept on the phone, newest first,
 * from this page and from adb (adam, Nov 14). A tap opens a run's result; Delete is there.
 */
@Composable
internal fun EvalHome(state: EvaluationState, vm: EvaluationViewModel, onClose: () -> Unit, deviceSetup: (@Composable () -> Unit)? = null, onExit: (() -> Unit)? = null) {
    var confirmDelete by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    DeleteRunDialog(confirmDelete, vm) { confirmDelete = null }
    val c = Boar.colors
    val topicsById = androidx.compose.runtime.remember(state.topics) { state.topics.associateBy { it.id } }
    var setupOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(c.bgSurface).statusBarsPadding().navigationBarsPadding()) {
        team.sopa.boar.ui.PageHeader(t("evaluation.title"), onClose, onClose = onExit)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.emeraldBgSubtle)
                    .border(2.dp, c.emeraldBorder, RoundedCornerShape(16.dp))
                    .clickable(enabled = state.configs != null, role = Role.Button) { vm.newEvaluation() }.padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    team.sopa.boar.ui.PackIcon(team.sopa.boar.R.drawable.ic_measure, 28.dp, c.textAccentEmerald)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(t("native.eval.home.new"), style = Boar.type.title, color = c.textHeading, fontWeight = FontWeight.Bold)
                        Text(t("native.eval.home.newSub"), style = Boar.type.body, color = c.textSecondary)
                    }
                    team.sopa.boar.ui.PackIcon(team.sopa.boar.R.drawable.ic_arrow_forward, 18.dp, c.textAccentEmerald)
                }
            }
            item {
                Text(t("native.eval.saved.title", "count" to state.saved.size), style = Boar.type.body, color = c.textHeading,
                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
            }
            if (state.saved.isEmpty()) item { Note(t("native.eval.saved.empty")) }
            items(state.saved, key = { "saved/" + it.runId }) { run ->
                SavedRunRow(run, current = false, enabled = !state.running, score = state.savedScores[run.runId], topics = topicsById,
                    onDelete = { confirmDelete = run.runId }) { vm.open(run.runId) }
            }
            // Device setup (BOAR-81), folded: the advanced settings' only way in. The home page never shows during a run.
            if (deviceSetup != null) {
                item { Box(Modifier.padding(top = 12.dp)) { SectionToggle(t("native.eval.deviceSetup"), setupOpen) { setupOpen = !setupOpen } } }
                if (setupOpen) item { deviceSetup() }
            }
        }
    }
}
