package team.sopa.boar.ui.documents

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import team.sopa.boar.documents.DocumentsViewModel
import team.sopa.boar.engine.rag.CollectionDoc
import team.sopa.boar.engine.rag.KnowledgeBase
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar

/**
 * An import's stored text (adam, Dec 14): each passage as BOAR cut and saved it, in order, so the user sees what a PDF
 * really gave and what the search reads. Read only; the text can be selected and copied.
 */
@Composable
internal fun ImportPassages(col: KnowledgeBase.Collection, vm: DocumentsViewModel, onBack: () -> Unit) {
    val c = Boar.colors
    BackHandler { onBack() }
    // null while it loads; a failed read is not an empty import (CodeRabbit on PR 195).
    val passages by produceState<Result<List<CollectionDoc>>?>(null, col.id) { value = runCatching { vm.passages(col.id) } }
    Column(Modifier.fillMaxSize().background(c.bgTerminal).statusBarsPadding().navigationBarsPadding()) {
        team.sopa.boar.ui.PageHeader(col.name, onBack, subtitle = col.sourceFilename?.takeIf { it.trim() != col.name.trim() })
        val read = passages ?: return@Column
        val list = read.getOrNull() ?: run {
            Text(t("native.documents.passagesFailed"), style = Boar.type.subtext, color = c.crimson400, modifier = Modifier.padding(12.dp))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(if (list.isEmpty()) t("native.documents.noPassages") else t("native.documents.passagesNote", "count" to list.size),
                    style = Boar.type.subtext, color = c.textSecondary)
            }
            itemsIndexed(list) { i, p ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.bgCardElevated).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Its number, and its own title when that says more than the import's name (a part, a section).
                    Text("${i + 1} / ${list.size}" + (p.title.takeIf { it.isNotBlank() && it != col.name }?.let { " · $it" } ?: ""), style = Boar.type["mono.xs"], color = c.textDim)
                    SelectionContainer { Text(p.body, style = Boar.type.body, color = c.textPrimary) }
                }
            }
        }
    }
}
