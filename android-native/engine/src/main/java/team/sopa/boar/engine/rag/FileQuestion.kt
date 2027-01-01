package team.sopa.boar.engine.rag

import java.text.Normalizer
import team.sopa.boar.engine.answer.FollowUp

/**
 * Whether a question is about the user's imported files as files, in any answer style (BOAR-262). A normal question
 * searches the packs and the imports together and is [None], also when a file holds its answer ("When does my car
 * insurance expire?"): the search keeps a place for the file (Retriever.withOwnFilePlace). Only a question that says it is
 * about the files gets them alone. When in doubt it is [None]: the search then still finds the files.
 */
sealed interface FileQuestion {
    data object None : FileQuestion
    /** "Which files did I import?": answered from the database, without the model ([listText]). */
    data object ListFiles : FileQuestion
    /** About the files as a whole, or something in them: "Summarize my files", "Which of my files mentions rent?". */
    data object Files : FileQuestion
    /** About one file: "Summarize my housing file". */
    data class Named(val file: OwnFiles.File) : FileQuestion

    /** The model answers it from the files alone. */
    val readsFiles: Boolean get() = this is Files || this is Named

    companion object {
        /** A longer message brings its own text ("Summarize my notes: …"). */
        const val MAX_CHARS = 300

        private val MARKS = Regex("\\p{M}+")
        private fun fold(s: String) =
            MARKS.replace(Normalizer.normalize(s.lowercase().replace('\u2019', '\''), Normalizer.Form.NFD), "")

        private const val NOUN = "(?:files?|documents?|docs?|notes?|pdfs?|spreadsheets?|uploads?|imports?|arquivos?|documentos?|notas?|anotac(?:ao|oes)|documentacao|planilhas?|importac(?:ao|oes))"
        private const val MY = "(?:my|our|meus?|minhas?|nossos?|nossas?)"
        /** Up to three words between "my" and "file": "my car insurance file". None of them turns it into another sentence. */
        private const val GAP = "(?:(?!(?:to|has|have|had|is|are|was|with|and|or|of|from|on|in|for|that|which|e|ou|tem|com|de|do|da|para|em|que)\\b)[a-z0-9][a-z0-9._-]*\\s+){0,3}"

        /** "my files", "my housing file", "meus arquivos". */
        private val MINE = Regex("\\b$MY\\s+($GAP)$NOUN\\b")
        /** "the files I imported", "did I import", "arquivos que importei". */
        private val IMPORTED = Regex("\\b(?:i(?: have|'ve)?(?: just)? imported|did i(?: just)? import|have i imported|(?:eu )?importei)\\b")
        /** "do I have a medical file?", "tenho algum arquivo sobre o carro?". */
        private val HAVE = Regex("\\b(?:do i have|tenho)\\s+$GAP$NOUN\\b")
        /** [HAVE] and nothing more. */
        private val ONLY_HAVE = Regex("\\W*(?:do i have|(?:eu )?tenho)\\s+$GAP$NOUN\\W*")
        /** "the housing file": counts only when the words name a file. */
        private val THE = Regex("\\b(?:the|this|that|o|a|os|as|no|na|do|da|ao|este|esse)\\s+($GAP)$NOUN\\b")
        /** Its name after the noun: "meu arquivo de moradia", "the file about housing", "the file called trip". */
        private val AFTER = Regex("\\b$NOUN\\s+(?:de|do|da|dos|das|sobre|about|on|called|named|chamad[oa])\\s+((?:(?!(?:and|or|e|ou)\\b)[a-z0-9._-]+\\s*){1,4})")

        /** "meu arquivo moradia", "my file housing". */
        private val MINE_AFTER = Regex("\\b$MY\\s+(?:file|document|doc|pdf|arquivo|documento|planilha)\\s+((?:(?!(?:and|or|e|ou)\\b)[a-z0-9._-]+\\s*){1,3})")

        /** Another file after the first: "my housing file and trip file". */
        private val AND_FILE = Regex("\\b(?:and|e|or|ou)\\s+(?:(?:the|$MY|o|a)\\s+)?($GAP)$NOUN\\b")

        /** What is asked of a file's text. */
        private val ASKS = Regex(
            "\\b(?:summari[sz]e|summary|sum up|overview|main points|key points|main ideas|says?|said|mentions?|contains?|covers?|talks? about|" +
                "what(?:'s| is| are) in|what(?:'s| is| are) .{0,60}\\babout|tell me about|according to|do i have|which of|" +
                "(?:in|from|across|through) (?:my|our|the)|" +
                "resum[aoei]\\w*|visao geral|pontos principais|principais pontos|ideias principais|diz|dizem|falam?|mencionam?|contem|segundo|de acordo com|" +
                "o que (?:tem|ha|esta)|tenho algu(?:m|ma)|tenho uma?|quais d(?:os|as)|(?:em|n[oa]s?) $MY)\\b",
        )

        /** A question on how to do something with files, not on what they say. */
        private val HOW_TO = Regex("^\\W*(?:(?:how|where) (?:do|can|could|should|would|to)\\b|(?:como|onde) (?:faco|posso|devo|eu|se|importo|adiciono|apago|removo)\\b|can i\\b|can you (?:open|read|delete|import)\\b|posso\\b)")
        /** "Where do my files mention rent?" asks what they say; "Where can I import my files so you can say…" doesn't. */
        private val WHERE_SAYS = Regex("^\\W*(?:where|onde)\\b(?!.*\\b(?:import|add|put|upload|delete|remove|importar|importo|adicionar|adiciono|colocar|coloco|apagar|remover)\\b).*\\b(?:mentions?|says?|talks? about|mencionam?|falam?|diz|dizem)\\b")
        private val IN_BOAR = Regex("\\s+(?:in|into|to|no|na|para o|pro)\\s+(?:the\\s+)?boar(?:\\s+app)?\\W*$")
        private val ACCORDING = Regex("\\b(?:according to|segundo|de acordo com)\\b")

        /** Asks for the library too: both are searched. */
        private val LIBRARY = Regex("\\b(?:wikipedia|encyclopa?edia|knowledge packs?|(?:your|the offline) library|general knowledge|enciclopedia|pacotes? de conhecimento|conhecimento geral|(?:sua|tua) biblioteca)\\b")

        private val WORD = Regex("[a-z0-9]+")

        /** The only words a question that asks for the list has; anything more asks about something in the files. */
        private val LIST_WORDS = setOf(
            "which", "what", "list", "show", "tell", "give", "name", "names", "how", "many", "me", "all", "of", "the", "a", "any", "are", "there", "my", "our", "i", "ve", "do", "did",
            "have", "had", "import", "imported", "imports", "just", "so", "far", "please", "that", "you", "can", "see", "now", "boar", "in",
            "quais", "que", "qual", "quantos", "quantas", "liste", "listar", "lista", "mostre", "mostrar", "diga", "os", "as", "o", "todos", "todas", "meus", "minhas", "nossos", "nossas",
            "sao", "eu", "ja", "tenho", "importei", "importados", "importadas", "importacoes", "nomes", "dos", "das", "de", "por", "favor", "voce", "ve",
        )
        private val LISTS = setOf("which", "what", "list", "show", "tell", "give", "names", "how", "quais", "que", "quantos", "quantas", "liste", "listar", "lista", "mostre", "mostrar", "diga")
        private val OWNER = setOf("my", "our", "i", "meus", "minhas", "nossos", "nossas", "importei", "tenho")
        private val PLURAL_NOUN = Regex("(?:files|documents|docs|notes|pdfs|spreadsheets|uploads|imports|imported|import|arquivos|documentos|notas|anotacoes|planilhas|importacoes|importei)")
        private val NOUN_WORD = Regex(NOUN)

        private fun asksForList(q: String): Boolean {
            val words = WORD.findAll(q).map { it.value }.toList()
            return words.isNotEmpty() && words.any { it in LISTS } && words.any { it in OWNER } && words.any(PLURAL_NOUN::matches) &&
                words.all { it in LIST_WORDS || NOUN_WORD.matches(it) } && "in" !in words
        }

        /** One question on its own; [files]: the switched-on ones (KnowledgeBase.ownFiles). */
        fun of(question: String, files: List<OwnFiles.File>): FileQuestion {
            val q = fold(question).trim()
            if (q.isEmpty() || q.length > MAX_CHARS || LIBRARY.containsMatchIn(q)) return None
            if (HOW_TO.containsMatchIn(q) && !ACCORDING.containsMatchIn(q) && !WHERE_SAYS.containsMatchIn(q)) return None
            // "Summarize my notes: milk and eggs" brings its text; "my files: what do they say?" goes on asking.
            val given = q.substringAfter(": ", "")
            if (given.isNotBlank() && '?' !in given && ASKS.containsMatchIn(q.substringBefore(": ")) && !ASKS.containsMatchIn(given)) return None
            // "Do I have a medical file?": the names answer it. A 1.7B with the file in front of it said "I don't".
            if (asksForList(IN_BOAR.replace(q, "")) || ONLY_HAVE.matches(q)) return ListFiles
            val asks = ASKS.containsMatchIn(q)
            val after = (AFTER.findAll(q) + MINE_AFTER.findAll(q)).map { it.groupValues[1] }.toList()

            // Files by their whole names: "housing-summary.txt".
            val whole = files.distinctBy { it.name }.filter { it.name.contains('.') && Regex("(?<![a-z0-9._-])${Regex.escape(fold(it.name))}(?![a-z0-9])").containsMatchIn(q) }

            val mine = MINE.findAll(q).map { it.groupValues[1] }.toList()
            val own = mine.isNotEmpty() || IMPORTED.containsMatchIn(q) || HAVE.containsMatchIn(q)
            if (own || whole.isNotEmpty() || (asks && (after.isNotEmpty() || THE.containsMatchIn(q)))) {
                val phrases = mine + THE.findAll(q).map { it.groupValues[1] } + AND_FILE.findAll(q).map { it.groupValues[1] } + after
                val named = (whole + phrases.filter { p -> whole.none { fold(it.name) in p } }.mapNotNull { OwnFiles.namedBy(it, files) }).distinctBy { it.name }
                if (named.size == 1) return Named(named.single())
                if (named.size > 1) return Files
            }
            if (own) return if (asks) Files else None
            // "What does my blood test say?": no word for a file, but all the words of one's name.
            if (asks && Regex("\\b$MY\\b").containsMatchIn(q)) OwnFiles.named(question, files)?.let { return Named(it) }
            return None
        }

        private val GOES_ON = Regex("^\\W*(?:and|what about|how about|e|e sobre|e quanto)\\b")

        /**
         * [of], with the chat's [earlier] questions, oldest first: "What does it say about limits?" after a question on a file
         * is on that file, as the search takes it (FollowUp.plan).
         */
        fun of(question: String, files: List<OwnFiles.File>, earlier: List<String>): FileQuestion {
            val now = of(question, files)
            if (now != None || earlier.isEmpty() || LIBRARY.containsMatchIn(fold(question))) return now
            val history = ConversationHistory(turns = earlier.map { ConversationTurn("user", it) })
            val plan = FollowUp.plan(question, history)
            if (plan.direct == null && !(plan.fallback != null && GOES_ON.containsMatchIn(fold(question)))) return None
            return of(earlier.last(), files, earlier.dropLast(1)).takeIf { it.readsFiles } ?: None
        }

        /** The answer to [ListFiles]; [off]: the files of switched-off imports. */
        fun listText(on: List<OwnFiles.File>, off: List<OwnFiles.File>, portuguese: Boolean): String {
            fun names(files: List<OwnFiles.File>): String {
                val names = files.map { it.name }.distinct()
                val more = names.size - OwnFiles.NOTE_MAX_FILES
                return (names.take(OwnFiles.NOTE_MAX_FILES).map { "- $it" } +
                    listOfNotNull(if (more > 0) (if (portuguese) "- e mais $more" else "- and $more more") else null)).joinToString("\n")
            }
            val nOn = on.map { it.name }.distinct().size
            val where = if (portuguese) "Conhecimento → Minhas importações" else "Knowledge → My imports"
            if (on.isEmpty() && off.isEmpty()) return if (portuguese) "Você ainda não importou nenhum arquivo. Para adicionar, abra $where no menu."
                else "You haven't imported any files yet. To add some, open $where in the menu."
            val first = when {
                on.isEmpty() -> null
                portuguese -> (if (nOn == 1) "Você tem 1 arquivo importado:" else "Você tem $nOn arquivos importados:") + "\n\n" + names(on)
                else -> (if (nOn == 1) "You have 1 imported file:" else "You have $nOn imported files:") + "\n\n" + names(on)
            }
            val second = if (off.isEmpty()) null
                else (if (portuguese) "Desligados, então não pesquiso neles (ligue em $where):" else "Switched off, so I don't search them (turn them on in $where):") + "\n\n" + names(off)
            return listOfNotNull(first, second).joinToString("\n\n")
        }
    }
}
