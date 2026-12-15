package team.sopa.boar.labs.facts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import team.sopa.boar.R
import team.sopa.boar.engine.rag.Facts
import team.sopa.boar.engine.routing.LabTools
import team.sopa.boar.labs.LabContext
import team.sopa.boar.labs.LabPlugin
import team.sopa.boar.labs.LabStatus
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar

/**
 * Boar Facts: the FACTS step of r4to's src/routing/answer.ts, around src/rag/facts.ts (PR #85, BOAR R&D, MIT;
 * engine/rag Facts). A question that names a place, landmark, event or award in the Wikidata table (res/raw, CC0) and
 * asks one property of it (population, area, capital, height, dates, plugs and voltage, a winner) gets the value with
 * its source line, or a computed verdict for two of them. Since Dec 15 that line is a source the model reads and cites,
 * not an answer in its place. English only. Never on health or wallet-secret questions.
 */
object FactsLab : LabPlugin {
    override val id = "facts"
    override val emoji = "📇"
    override val art = team.sopa.boar.R.drawable.lab_facts
    override val status = LabStatus.BETA

    /** The fact table, read on the first question (760 KB of JSON). */
    private val table: Facts? by lazy {
        LabContext.app?.resources?.openRawResource(R.raw.lab_facts_facts_v1)?.use { Facts(it.reader().readText()) }
    }

    /**
     * The table's line for the question (one property of one entity, a comparison of two, or the figures of the
     * countries it names) goes to the model as one more numbered source, after the search's own; the model answers and
     * cites it (adam, Dec 15: Facts as a source, never an answer in the model's place). Health and wallet-secret
     * questions get none.
     */
    override val searchStage: team.sopa.boar.plugins.SearchStage = team.sopa.boar.plugins.SearchStage { query, chunks, topK ->
        chunks.take(topK) + listOfNotNull(LabTools.factsSource(table, query, team.sopa.boar.plugins.PipelineStages.userTurns))
    }

    @Composable
    override fun Content() {
        val c = Boar.colors
        // The plugin page template (Nov 12), with what it knows in three groups (adam): Places, Measures, Other.
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(t("native.labs.facts.summary"), style = Boar.type.bodyLg, color = c.textPrimary)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (g in listOf("places", "measures", "other")) Column {
                    Text(t("native.labs.facts.$g"), style = Boar.type.body, color = c.textHeading, fontWeight = FontWeight.SemiBold)
                    Text(t("native.labs.facts.${g}List"), style = Boar.type.body, color = c.textSecondary)
                }
            }
            Text(t("native.labs.facts.source"), style = Boar.type.caption, color = c.textMuted)
            team.sopa.boar.labs.AnswerPage(null, t("native.labs.facts.exampleQ"), t("native.labs.facts.exampleA"),
                (1..3).map { t("native.labs.facts.example$it") }, t("native.labs.facts.how"))
        }
    }
}
