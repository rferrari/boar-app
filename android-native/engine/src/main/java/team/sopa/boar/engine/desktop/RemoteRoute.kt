package team.sopa.boar.engine.desktop

import team.sopa.boar.engine.answer.PersonalFiles
import team.sopa.boar.engine.rag.ConversationTurn

/** What leaves the phone for a paired computer, and what never does. */
object RemoteRoute {
    /** The style [turns] reads for an answer a computer wrote: it never saw the user's files. */
    const val REMOTE = "remote"

    /**
     * Whether a question may go to the paired computer. Not when a plugin answered it or has something for the model to
     * read ([tool]): a safety answer (CO) is never replaced, also when a merged queue turned it into context. Not "Ask
     * BOAR" ([skipTools]), Deep Research, Personal Files or a recap of the chat: those are the phone's.
     */
    fun asks(tool: String?, skipTools: Boolean, deep: Boolean, personal: Boolean, recap: Boolean): Boolean =
        tool == null && !skipTools && !deep && !personal && !recap

    /** An earlier answer of the chat: its [style] (null: not known) and its sources' document ids. */
    data class Earlier(val style: String?, val docIds: List<String?>)

    /**
     * The question with the chat's earlier turns; alone when an earlier answer was, or may have been, written from the
     * user's own files, which stay on the phone: Personal Files, or an imported file cited under any style.
     */
    fun turns(question: String, history: List<ConversationTurn>, answers: List<Earlier>): List<DesktopClient.Turn> {
        val private = answers.any { a -> a.style == null || PersonalFiles.isOn(a.style) || a.docIds.any(::isOwnFile) }
        return (if (private) emptyList() else history).map { DesktopClient.Turn(it.role, it.text) } + DesktopClient.Turn("user", question)
    }

    /** An imported file's document id ("<collection>-doc<n>-<name>", DocumentImport.plan); a pack's starts with "pack:". */
    private fun isOwnFile(docId: String?) = docId != null && !docId.startsWith("pack:") && OWN_DOC.containsMatchIn(docId)
    private val OWN_DOC = Regex("-doc\\d+-")
}
