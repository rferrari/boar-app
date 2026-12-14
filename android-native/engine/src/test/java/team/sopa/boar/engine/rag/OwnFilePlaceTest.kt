package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite

/**
 * An imported file in the normal answer styles (12 Dec, OwnFilesProbe): library articles the question names took all 4
 * places, so "What was my LDL cholesterol?" never reached the file that held it. With the Granite r2 search model, the
 * best part of the user's files at meaning similarity 0.82 or more takes one of the places.
 */
class OwnFilePlaceTest {
    private val question = "What was my cholesterol result?"
    private val questionVec = floatArrayOf(1f, 0f, 0f)

    /** A unit vector at cosine [cos] with the question. */
    private fun at(cos: Double) = floatArrayOf(cos.toFloat(), kotlin.math.sqrt(1 - cos * cos).toFloat(), 0f)

    private fun kb(ownCos: Double) = KnowledgeBase(JdbcSqlite()).apply {
        // Four library articles, closer to the question than the file is.
        listOf("Cholesterol", "Lipoprotein", "Hypercholesterolemia", "Statin").forEachIndexed { i, t ->
            insertChunk(Chunk("wiki-$i", "doc-$i", t, "$t is discussed in medicine and biochemistry."), at(0.95 - i * 0.01))
        }
        createCollection("custom-1-labs", "labs", "blood-test.pdf", 1, 1, 9_000, now = 1)
        insertChunk(Chunk("custom-1-labs-doc0-c0", "custom-1-labs-doc0", "blood-test (part 1/1)", "LDL 162 mg/dL, HDL 48 mg/dL.", collectionId = "custom-1-labs"), at(ownCos))
    }

    private fun retriever(kb: KnowledgeBase, floors: SearchModelFloors) = Retriever(kb, { emptyList() }, { questionVec }, { emptyMap() }, floors)

    @Test fun `with Granite r2 the file's best part takes one of the 4 places`() {
        val found = retriever(kb(0.83), SearchModelFloors.GRANITE_R2).retrieve(question, 4, questionVec)
        assertEquals(found.map { it.chunkId }.toString(), 4, found.size)
        assertTrue(found.map { it.chunkId }.toString(), found.any { it.chunkId == "custom-1-labs-doc0-c0" })
    }

    @Test fun `a file part under 0 82 doesn't take a place`() {
        val found = retriever(kb(0.81), SearchModelFloors.GRANITE_R2).retrieve(question, 4, questionVec)
        assertTrue(found.map { it.chunkId }.toString(), found.none { it.collectionId != null })
    }

    @Test fun `with bge-small, never calibrated for it, no place is kept for the files`() {
        assertEquals(null, SearchModelFloors.BGE_SMALL.ownFilePlace)
        val found = retriever(kb(0.83), SearchModelFloors.BGE_SMALL).retrieve(question, 4, questionVec)
        assertTrue(found.map { it.chunkId }.toString(), found.none { it.collectionId != null })
    }

    @Test fun `a file part already in the places isn't added again`() {
        val found = retriever(kb(0.99), SearchModelFloors.GRANITE_R2).retrieve(question, 4, questionVec)
        assertEquals(4, found.size)
        assertEquals(1, found.count { it.collectionId != null })
    }

    @Test fun `files' cards closer to the question don't keep the text part out`() {
        val kb = kb(0.83).apply {
            (1..3).forEach { i ->
                createCollection("custom-${i + 1}-f$i", "f$i", "f$i.pdf", 1, 1, 1_000, now = 1)
                insertChunk(Chunk("custom-${i + 1}-f$i-doc0${OwnFiles.CARD_SUFFIX}", "custom-${i + 1}-f$i-doc0", "f$i (about this file)", "A file.", collectionId = "custom-${i + 1}-f$i"), at(0.99 - i * 0.01))
            }
        }
        val found = retriever(kb, SearchModelFloors.GRANITE_R2).retrieve(question, 4, questionVec)
        assertTrue(found.map { it.chunkId }.toString(), found.any { it.chunkId == "custom-1-labs-doc0-c0" })
    }

    @Test fun `the part's own file card leaves when the part takes the place`() {
        val kb = kb(0.83).apply {
            insertChunk(Chunk("custom-1-labs-doc0${OwnFiles.CARD_SUFFIX}", "custom-1-labs-doc0", "blood-test (about this file)", "A blood test.", collectionId = "custom-1-labs"), at(0.99))
        }
        val found = retriever(kb, SearchModelFloors.GRANITE_R2).retrieve(question, 4, questionVec)
        assertEquals(found.map { it.chunkId }.toString(), listOf("custom-1-labs-doc0-c0"), found.filter { it.collectionId != null }.map { it.chunkId })
    }

    @Test fun `a weaker part of the files in the places gives its place to the best one`() {
        // "What is our flight number to Lisbon?" (OwnFilesProbe): part 1 of the trip came in by the usual search and kept
        // part 2, the flight, out.
        val kb = kb(0.83).apply {
            insertChunk(Chunk("custom-1-labs-doc1-c0", "custom-1-labs-doc1", "blood-test (part 2/2)", "My cholesterol result letter, page two.", collectionId = "custom-1-labs"), at(0.78))
        }
        val r = retriever(kb, SearchModelFloors.GRANITE_R2)
        val found = r.retrieve(question, 4, questionVec)
        assertEquals(found.map { it.chunkId }.toString(), listOf("custom-1-labs-doc0-c0"), found.filter { it.collectionId != null }.map { it.chunkId })
        assertEquals(4, found.size)
    }

    @Test fun `a part with the question's words goes before a closer part without them`() {
        // "What is our flight number to Lisbon?" (OwnFilesProbe): the trip's opening (0.890) was closer by meaning than the
        // part with the flight (0.859), which only the keyword search found.
        val kb = kb(0.90).apply {
            insertChunk(Chunk("custom-1-labs-doc1-c0", "custom-1-labs-doc1", "blood-test (part 2/2)", "My cholesterol result: LDL 162.", collectionId = "custom-1-labs"), at(0.85))
        }
        val found = retriever(kb, SearchModelFloors.GRANITE_R2).retrieve(question, 4, questionVec)
        assertTrue(found.map { it.chunkId }.toString(), found.any { it.chunkId == "custom-1-labs-doc1-c0" })
    }

    @Test fun `a keyword part over the floor is found past keyword parts under it`() {
        val kb = kb(0.70).apply {
            insertChunk(Chunk("custom-1-labs-doc0-c1", "custom-1-labs-doc0", "blood-test (part 2/6)", "Reference ranges for adults.", collectionId = "custom-1-labs"), at(0.90))
            (2..4).forEach { i ->
                insertChunk(Chunk("custom-1-labs-doc0-c$i", "custom-1-labs-doc0", "blood-test (part ${i + 1}/6)", "Cholesterol result cholesterol result cholesterol result, see page $i.", collectionId = "custom-1-labs"), at(0.50))
            }
            insertChunk(Chunk("custom-1-labs-doc0-c5", "custom-1-labs-doc0", "blood-test (part 6/6)", "My cholesterol result: LDL 162 mg/dL in a long report about many other measurements taken that day.", collectionId = "custom-1-labs"), at(0.85))
        }
        val found = retriever(kb, SearchModelFloors.GRANITE_R2).retrieve(question, 4, questionVec)
        assertTrue(found.map { it.chunkId }.toString(), found.any { it.chunkId == "custom-1-labs-doc0-c5" })
        // The keyword search's own limit counts only the hits at the floor.
        val hits = kb.lexicalSearch(question, questionVec, 1, ownOnly = true, minSimilarity = 0.82)
        assertEquals(listOf("custom-1-labs-doc0-c5"), hits.map { it.chunkId })
    }

    // F3, Dec 13: "whats the Innovative Tech Solutions phone number?" in Succinct never reached the imported PDF that
    // held it: "whats" was a word the file had to have, so 3 of its 6 words matched where 4 were needed.
    @Test fun `whats without its apostrophe is no keyword a file must have`() {
        fun terms(q: String) = RagPure.buildLexicalQuery(q)!!.terms.map { it.forms.first() }
        assertEquals(listOf("innovative", "tech", "solutions", "phone", "number"), terms("whats the Innovative Tech Solutions phone number?"))
        assertEquals(listOf("objectives"), terms("whats the objectives?"))
        assertEquals(listOf("charger"), terms("wheres the charger and whos it for, hows that"))
        val pdf = "Innovative Tech Solutions, Inc. Product Launch Report: SmartHome Hub. +1-555-123-4567"
        val lq = RagPure.buildLexicalQuery("whats the Innovative Tech Solutions phone number?")!!
        assertTrue(RagPure.countMatchedTerms(pdf, lq.terms) >= RagPure.requiredTermMatches(lq.terms.size))
    }

    @Test fun `the part takes its own card's place, so the sources past the places stay`() {
        fun c(id: String, doc: String = id) = Chunk(id, doc, id, id)
        val card = c("custom-1-a-doc0${OwnFiles.CARD_SUFFIX}", "custom-1-a-doc0").copy(collectionId = "custom-1-a")
        val part = c("custom-1-a-doc0-c1", "custom-1-a-doc0").copy(collectionId = "custom-1-a")
        val placed = OwnFiles.place(listOf(card) + listOf("b", "c", "d", "lay1", "lay2").map { c(it) }, part, 4)
        assertEquals(listOf(part.chunkId, "b", "c", "d", "lay1", "lay2"), placed.map { it.chunkId })
    }

    @Test fun `the file part takes one place only, and what the search keeps past the places stays`() {
        fun c(id: String) = Chunk(id, id, id, id)
        val part = c("own")
        assertEquals(listOf("a", "b", "c", "own", "lay1", "lay2"), OwnFiles.withPlace(listOf("a", "b", "c", "d", "lay1", "lay2").map(::c), part, 4).map { it.chunkId })
        assertEquals(listOf("a", "b", "own"), OwnFiles.withPlace(listOf("a", "b").map(::c), part, 4).map { it.chunkId })
    }

    @Test fun `a file's meaning hit says which collection it came from`() {
        val hits = kb(0.83).semanticSearch(questionVec, 10, 0.5, ownOnly = true)
        assertEquals(listOf("custom-1-labs"), hits.map { it.collectionId })
    }

    @Test fun `the answer's compression keeps the file part next to library articles`() {
        // "When does my lease end?" (OwnFilesProbe): found at rank 2, cut by Compress.forAnswer for the library's sentences.
        val q = "When does my lease end?"
        val lib = (1..3).map { i ->
            Chunk("wiki-l$i", "lease-$i", "Lease $i", (1..12).joinToString(" ") { "A lease ends when its term ends, and a lease can end early by agreement of the parties ($i.$it)." })
        }
        val own = Chunk("custom-2-home-doc0-c0", "custom-2-home-doc0", "apartment (part 3/5)", "Term: 1 March 2025 to 28 February 2027. Rent 2,400.", collectionId = "custom-2-home")
        val kept = Compress.forAnswer(q, listOf(lib[0], own, lib[1], lib[2]), "lookup").chunks
        assertTrue(kept.map { it.chunkId }.toString(), kept.any { it.chunkId == own.chunkId })
    }

    @Test fun `the kept file part keeps a sentence without the question's words after its opening`() {
        val q = "When does my lease end?"
        val lib = Chunk("wiki-l1", "lease-1", "Lease", (1..12).joinToString(" ") { "A lease ends when its term ends, and a lease can end early by agreement ($it)." })
        val own = Chunk("custom-2-home-doc0-c0", "custom-2-home-doc0", "apartment (part 1/5)", "Residential lease for flat 3B, Rua das Flores 12. Term: 1 March 2025 to 28 February 2027.", collectionId = "custom-2-home")
        val kept = Compress.forAnswer(q, listOf(lib, own), "lookup").chunks.first { it.chunkId == own.chunkId }
        assertTrue(kept.body, kept.body.contains("28 February 2027"))
    }
}
