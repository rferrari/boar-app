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
        insertChunk(Chunk("custom-1-labs-doc0-c0", "custom-1-labs-doc0", "blood-test (part 1/1)", "LDL 162 mg/dL, HDL 48 mg/dL.", source = "blood-test.pdf", collectionId = "custom-1-labs"), at(ownCos))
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

    // F3, Dec 13: a PDF's text comes as short lines and each line is a sentence, so the 4 sentences a passage keeps were
    // "Innovative Tech", "Solutions, Inc.", "Product Launch Report:", "SmartHome Hub": the phone's line never reached the model.
    private val pdf = Chunk("custom-3-import-1-doc0-c0", "custom-3-import-1-doc0", "sample-5-page-pdf-a4-size",
        "Innovative Tech\nSolutions, Inc.\nProduct Launch Report:\nSmartHome Hub\nPrepared by:\nAlex Johnson\nsample-files.com\n+1-555-123-4567\nIntroduction\n" +
            "This report outlines the launch strategy for\nour new SmartHome Hub, a central device\ndesigned to connect and control all smart\nhome devices seamlessly.",
        collectionId = "custom-3-import-1")
    private val phones = Chunk("wiki-p1", "phone-1", "Telephone number", (1..12).joinToString(" ") { "A telephone number is a phone number assigned to a line of a company ($it)." })

    @Test fun `a file part of short lines keeps more than 4 of them`() {
        val kept = Compress.forAnswer("whats the Innovative Tech Solutions phone number?", listOf(phones, pdf), "lookup").chunks
        val own = kept.first { it.chunkId == pdf.chunkId }
        assertTrue(own.body, own.body.contains("+1-555-123-4567"))
        // The library passage is still there.
        assertTrue(kept.map { it.chunkId }.toString(), kept.any { it.chunkId == phones.chunkId })
    }

    @Test fun `a file part of full sentences keeps as many as a library passage`() {
        val prose = Chunk("custom-2-home-doc0-c0", "custom-2-home-doc0", "apartment (part 1/5)",
            (1..9).joinToString(" ") { "Clause $it of the lease says the tenant and the landlord agree on the term, the rent and the deposit as written here." }, collectionId = "custom-2-home")
        val own = Compress.forAnswer("When does my lease end?", listOf(phones, prose), "lookup").chunks.first { it.chunkId == prose.chunkId }
        assertEquals(own.body, Compress.ANSWER_SENTENCES, Compress.splitSentences(own.body).size)
    }

    // The same PDF's first pages as imported (F3): a heading's line ("Prepared by:", "Objectives") has the question's word,
    // the line after it has the answer and none of the question's words.
    private val pages = pdf.copy(body = "Innovative Tech\nSolutions, Inc.\nProduct Launch Report:\nSmartHome Hub\nPrepared by:\nAlex Johnson\nsample-files.com\n+1-555-123-4567\nIntroduction\nThis report outlines the launch strategy for\nour new SmartHome Hub, a central device\ndesigned to connect and control all smart\nhome devices seamlessly. Our goal is to\nrevolutionize home automation and\nestablish ourselves as market leaders in this\ngrowing sector.\n2\nObjectives\n1. To introduce the SmartHome Hub and its\nkey features.\n2. To present market research findings and\ncompetitor analysis.\n3. To outline our marketing strategy and\nsales projections.\n3\nKey Features\n1. Universal Compatibility: Works with all\nmajor smart home brands.\n2. AI-Powered Assistant: Learns user habits\nfor proactive home management.\n3. Enhanced Security: Military-grade\nencryption for data protection.")

    @Test fun `a heading line of a file part brings the line after it`() {
        fun sent(q: String) = Compress.forAnswer(q, listOf(phones, pages), "lookup").chunks.first { it.chunkId == pages.chunkId }.body
        assertTrue(sent("Who prepared the SmartHome Hub report?"), sent("Who prepared the SmartHome Hub report?").contains("Prepared by: Alex Johnson"))
        assertTrue(sent("whats the objectives?"), sent("whats the objectives?").contains("Objectives 1. To introduce the SmartHome Hub"))
    }

    // F3, Dec 13: with the Facts plugin on, the chat's search asks for 8 passages and the plugin keeps the first 4. The
    // file's part took the 8th place, so it never reached an answer on the phone.
    @Test fun `a caller that keeps half the passages gets the file part in its half`() {
        val found = retriever(kb(0.83), SearchModelFloors.GRANITE_R2).retrieve(question, 8, questionVec, ownPlace = 4)
        assertTrue(found.map { it.chunkId }.toString(), found.take(4).any { it.chunkId == "custom-1-labs-doc0-c0" })
    }

    @Test fun `the chat's search with a plugin stage asks for the file place in the half it keeps`() {
        val src = java.io.File("../app/src/main/java/team/sopa/boar/app/BoarServices.kt").readText()
        assertTrue(src.contains("fun search("))
        val body = src.substringAfter("fun search(").substringBefore("// --- Memory pressure")
        // StagedSearch asks for twice topK with the file place at topK; BoarServices passes both through.
        assertTrue(body, body.contains("retriever.retrieve(query, k, params = params, ownPlace = own)"))
        assertEquals(listOf(8 to 4), mutableListOf<Pair<Int, Int>>().also { asked ->
            team.sopa.boar.engine.rag.StagedSearch.run("q", 4, false, listOf({ _, c, _ -> c })) { k, own -> asked += k to own; emptyList() }
        })
    }

    // CodeRabbit: a caller keeps the first 4 of 8. The part already further down the 8, or a weaker part of its import
    // there, left it outside the 4.
    @Test fun `the part is moved into the kept places when the search has it further down`() {
        fun c(id: String, col: String? = null) = Chunk(id, id, id, id, collectionId = col)
        val part = c("custom-1-a-doc0-c1", "custom-1-a")
        val later = listOf("a", "b", "c", "d", "e", "f").map { c(it) }.toMutableList().apply { add(5, part) }
        val placed = OwnFiles.place(later, part, 4)
        assertEquals(placed.map { it.chunkId }.toString(), 3, placed.indexOfFirst { it.chunkId == part.chunkId })
        assertEquals(1, placed.count { it.chunkId == part.chunkId })
        val weaker = c("custom-1-a-doc0-c0", "custom-1-a")
        val withWeaker = listOf("a", "b", "c", "d", "e").map { c(it) } + weaker
        assertTrue(OwnFiles.place(withWeaker, part, 4).take(4).any { it.chunkId == part.chunkId })
    }

    // CodeRabbit: "my imports" in a question makes it one about BOAR (its guide's passages first), and that path kept no
    // place for the file.
    @Test fun `a question that says my imports still gets the file's part`() {
        val kb = kb(0.83).apply { insertChunk(Chunk("boar-en-guide-imports", "boar-en-guide", "My imports", "My imports answers only from what you imported."), at(0.9)) }
        val found = retriever(kb, SearchModelFloors.GRANITE_R2).retrieve("What was my cholesterol result in my imports?", 4, questionVec)
        assertTrue(found.map { it.chunkId }.toString(), found.any { it.chunkId == "boar-en-guide-imports" })
        assertTrue(found.map { it.chunkId }.toString(), found.any { it.chunkId == "custom-1-labs-doc0-c0" })
    }

    // Validator, 24 Dec: "What was my LDL in my blood test?" under Detailed went to the paired computer, though the phone
    // would have answered it from the imported file.
    private fun Retriever.reads(q: String) = readsOwnFiles(q) { retrieve(q, 4) }

    @Test fun `a question the user's file would answer is known before any answer`() {
        assertTrue(retriever(kb(0.83), SearchModelFloors.GRANITE_R2).reads(question))
        assertEquals(false, retriever(kb(0.60), SearchModelFloors.GRANITE_R2).reads(question))
    }

    @Test fun `a file far by meaning counts when it has the question's words`() {
        // A keyword hit of the user's files has no similarity floor in the answer's search (X6, Oct 21).
        val r = retriever(kb(0.50), SearchModelFloors.GRANITE_R2)
        assertTrue(r.retrieve("What were LDL and HDL?", 4).any { it.collectionId != null })
        assertTrue(r.reads("What were LDL and HDL?"))
    }

    @Test fun `the file's name or all the files are enough, without a search`() {
        val far = retriever(kb(0.10), SearchModelFloors.GRANITE_R2)
        assertTrue(far.readsOwnFiles("What does the blood test say?") { error("searched") })
        assertTrue(far.readsOwnFiles("Summarize my files") { error("searched") })
        assertTrue(far.readsOwnFiles("Resuma minhas importações") { error("searched") })
        assertEquals(false, far.reads("What is a heat pump?"))
    }

    @Test fun `without files nothing is searched, and a library article isn't the user's`() {
        val kb = KnowledgeBase(JdbcSqlite()).apply { insertChunk(Chunk("wiki-0", "doc-0", "Cholesterol", "Cholesterol result."), at(0.99)) }
        assertEquals(false, retriever(kb, SearchModelFloors.GRANITE_R2).readsOwnFiles(question) { error("searched") })
        val far = kb(0.10)
        assertTrue(retriever(far, SearchModelFloors.GRANITE_R2).retrieve(question, 4).isNotEmpty())
        assertEquals(false, retriever(far, SearchModelFloors.GRANITE_R2).reads(question))
    }

    @Test fun `a Portuguese question found by the English names of its subject counts`() {
        // The answer's search looks again with the lexicon's English names: the file is found by those words alone.
        val kb = kb(0.10).apply {
            createCollection("custom-2-heart", "heart", "scan.pdf", 1, 1, 9_000, now = 2)
            insertChunk(Chunk("custom-2-heart-doc0-c0", "custom-2-heart-doc0", "scan (part 1/1)", "Aortic valve: mild stenosis.", source = "scan.pdf", collectionId = "custom-2-heart"), at(0.30))
        }
        val r = Retriever(kb, { emptyList() }, { t -> if ("Aortic valve" in t) at(0.30) else questionVec }, { mapOf("válvula aórtica" to "Aortic valve") }, SearchModelFloors.GRANITE_R2)
        val q = "Como está a minha válvula aórtica?"
        assertEquals(r.retrieve(q, 4).any { it.collectionId != null }, r.reads(q))
        assertTrue(r.reads(q))
    }
}
