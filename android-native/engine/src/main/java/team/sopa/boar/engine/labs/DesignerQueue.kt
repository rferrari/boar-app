package team.sopa.boar.engine.labs

/**
 * Designer's queue (adam, 27 Nov: "we should also queue designer prompts inputs"): while a picture is being drawn, Send
 * puts the words in line, with the style picked then, and each is drawn in turn, as the chat queues questions. Pure.
 */
object DesignerQueue {
    /** Words waiting; more than this is a list nobody will wait for. */
    const val MAX = 10

    data class Item(val id: Long, val subject: String, val style: String?)

    /** [subject] trimmed at the end of [queue]; blank, or a full queue, leaves it as it is. */
    fun add(queue: List<Item>, subject: String, style: String?, id: Long): List<Item> {
        val s = subject.trim()
        return if (s.isEmpty() || queue.size >= MAX) queue else queue + Item(id, s, style)
    }

    /** The first in line and the rest; null when nothing waits. */
    fun next(queue: List<Item>): Pair<Item, List<Item>>? = queue.firstOrNull()?.let { it to queue.drop(1) }

    fun remove(queue: List<Item>, id: Long): List<Item> = queue.filter { it.id != id }
}
