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
     * BOAR" ([skipTools]), Deep Research, Personal Files or a recap of the chat: those are the phone's. A question under
     * another style that the user's files would answer stays too: Retriever.readsOwnFiles, asked after this.
     */
    fun asks(tool: String?, skipTools: Boolean, deep: Boolean, personal: Boolean, recap: Boolean): Boolean =
        tool == null && !skipTools && !deep && !personal && !recap

    /**
     * A question or answer already in the chat. For an answer: its [style] (null: not known), its sources' document ids,
     * its [path] (Receipt.path: "deep", "chat"), the plugin that wrote or helped it ([tool]), and whether its question could
     * have gone to the computer ([mayLeave]: the computer answered it, or it was free to when the phone did).
     */
    data class Earlier(val role: String, val style: String? = null, val docIds: List<String?> = emptyList(), val path: String? = null, val tool: String? = null, val mayLeave: Boolean = false)

    /**
     * The question with the chat's earlier turns; alone once the chat holds something that stays on the phone, since later
     * answers may repeat it: Personal Files, an imported file cited under any style, Deep Research, a recap, a plugin's
     * answer, or one not known to be free to leave ([Earlier.mayLeave]): kept for the user's files though its answer cited
     * none, or answered before a computer was paired, when nothing looked. A
     * question with no answer (stopped or failed before its first word) counts too: nothing says how it was asked.
     */
    fun turns(question: String, history: List<ConversationTurn>, earlier: List<Earlier>): List<DesktopClient.Turn> {
        val unanswered = earlier.indices.any { earlier[it].role == "user" && earlier.getOrNull(it + 1)?.role != "assistant" }
        val private = unanswered || earlier.any { it.role != "user" && staysHere(it) }
        return (if (private) emptyList() else history).map { DesktopClient.Turn(it.role, it.text) } + DesktopClient.Turn("user", question)
    }

    private fun staysHere(a: Earlier) =
        !a.mayLeave || a.style == null || PersonalFiles.isOn(a.style) || a.path == "deep" || a.path == "chat" || a.tool != null || a.docIds.any(::isOwnFile)

    /** An imported file's document id ("<collection>-doc<n>-<name>", DocumentImport.plan); a pack's starts with "pack:". */
    private fun isOwnFile(docId: String?) = docId != null && !docId.startsWith("pack:") && OWN_DOC.containsMatchIn(docId)
    private val OWN_DOC = Regex("-doc\\d+-")
}
