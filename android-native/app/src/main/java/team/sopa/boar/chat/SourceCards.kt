package team.sopa.boar.chat

import team.sopa.boar.engine.answer.StagedAnswer
import team.sopa.boar.engine.rag.Chunk

/**
 * The quote cards for an answer that has sources but no staged view (My imports, Deep Research, Staged off, chats saved
 * before): built from its own sources as staged builds them (adam, Dec 13: one cards style for every answer).
 */
internal fun sourceCards(question: String, sources: List<Source>): StagedView {
    val chunks = sources.mapIndexed { i, s -> Chunk("source-$i", s.docId ?: s.title, s.title, s.body, s.source) }
    val (facts, more) = StagedAnswer.cards(question, chunks)
    fun view(f: team.sopa.boar.engine.answer.KeyFact) = sources.getOrNull(f.source)?.let { KeyFactView(f.sentence, it.body, it) }
    return StagedView(keyFacts = facts.mapNotNull(::view), more = more.mapNotNull(::view))
}
