package team.sopa.boar.engine.models

/**
 * The answer model the setup wizard recommends, from the phone's RAM (port of src/ui-android/setupModel.ts).
 *
 * Measured (eval_scores, 2026-10-02): on a POCO F3 (8 GB, reads 7.3 GB) the 1.5B answers at 16-18 tok/s,
 * while 4B-class models ran at ~5 tok/s with 3.4-3.9 GB peak memory. On a POCO X6 Pro (12 GB, reads
 * 10.7 GB) Android closed the backgrounded app holding the 4B. So the 4B is recommended only from 12 GB
 * phones; 8 GB phones get the 1.5B.
 */
object SetupModel {
    /** 12 GB phones report about 10.7 GB, 8 GB phones about 7.3 GB. */
    const val RECOMMEND_DEFAULT_MIN_RAM_BYTES: Long = 10L * 1024 * 1024 * 1024

    /**
     * A 12 GB phone, as Android reports it (10 GiB and up): the 4B's tier, LFM2.5's pick, Ling's "fine from" RAM (its
     * catalog fineFromRamGiB is the same 10) and Read more sources (SearchArm.qualifies). The one place for the rule.
     */
    fun twelveGbPhone(totalRamBytes: Long): Boolean = totalRamBytes >= RECOMMEND_DEFAULT_MIN_RAM_BYTES

    /**
     * [language]: the setup language ("pt", "pt-BR", "en"; null = unknown). A Portuguese user gets the catalog's
     * Portuguese answer model on every phone (LFM3-1.7B-BR, adam Dec 8), unless it's too big for this phone; everyone
     * else the RAM rule.
     */
    fun recommended(models: List<CatalogAsset>, totalRamBytes: Long, language: String? = null): CatalogAsset? {
        val lang = language?.substringBefore('-')?.substringBefore('_')?.lowercase()
        if (lang != null) models.firstOrNull { it.kind == AssetKind.LLM && it.language == lang && !tooBigForPhone(it, totalRamBytes) }?.let { return it }
        val tier = if (twelveGbPhone(totalRamBytes)) AnswerTier.DEFAULT else AnswerTier.COMPACT
        // The tier's model in no particular language (Qwen3), not a language's own.
        return models.firstOrNull { it.answerTier == tier && it.language == null } ?: models.firstOrNull { it.answerTier == tier } ?: models.firstOrNull()
    }

    /**
     * The key of a model's badge and line in setup ("flows.onboarding.recommended.<key>", "flows.onboarding.tierLine.<key>"):
     * a language's own model by its language (LFM3-BR: "pt", fine-tuned for Brazilian Portuguese), else its tier.
     */
    fun setupKey(m: CatalogAsset): String = m.language ?: if (m.answerTier == AnswerTier.COMPACT) "compact" else "default"

    /**
     * Whether setup's note "the best-answers model may not run well on this phone" explains [rec]: the light tier picked
     * for the phone's memory, not a language's own model (LFM3-BR for Portuguese, also light, picked on any phone).
     */
    fun compactForMemory(rec: CatalogAsset?): Boolean = rec?.answerTier == AnswerTier.COMPACT && rec.language == null

    /**
     * True when the model is bigger than this phone is recommended for: it may be slow or closed in the background.
     * The 4B (2.5 GB) is heavy under 12 GB, as measured above; that is a file over a quarter of the RAM, which
     * the same rule applies to the other catalog models (7-8B, ~5 GB: heavy on a 12 GB phone too). Never the compact tier.
     */
    fun heavyForPhone(model: CatalogAsset, totalRamBytes: Long): Boolean = when {
        model.answerTier == AnswerTier.COMPACT || totalRamBytes <= 0 -> false
        model.answerTier == AnswerTier.DEFAULT || model.pick != null -> !twelveGbPhone(totalRamBytes)
        model.fineFromRamGiB != null -> totalRamBytes < model.fineFromRamGiB * 1024L * 1024 * 1024
        else -> model.sizeBytes > totalRamBytes / 4
    }

    /**
     * Too big for this phone, not just heavy: an answer model whose file is over half the RAM (adam, Dec 3: on the 8 GB
     * F3, LFM2.5 8B took 2 min 20 s for two sentences, "hide those models high memory so user even dont try"). The Model
     * Catalog folds it under "Too big for this phone" and setup doesn't offer it. The 4B on an 8 GB phone is heavy, not
     * too big; on a 12 GB phone (reads 10.7 GB) no catalog model is. Never when the RAM is unknown, never the compact tier.
     */
    fun tooBigForPhone(model: CatalogAsset, totalRamBytes: Long): Boolean =
        model.kind == AssetKind.LLM && model.answerTier != AnswerTier.COMPACT && totalRamBytes > 0 && model.sizeBytes > totalRamBytes / 2

    /** Setup's answer models: those that fit this phone, plus any already on it ([present], by id). */
    fun forSetup(models: List<CatalogAsset>, totalRamBytes: Long, present: Set<String>): List<CatalogAsset> =
        models.filter { !tooBigForPhone(it, totalRamBytes) || it.id in present }

    /**
     * A second suggestion (the catalog's [CatalogAsset.pick]) on phones of 12 GB and up: LFM2.5 8B answered at about
     * 13 tok/s on a 12 GB phone (Oct 18), while an 8 GB phone closed the app after switching to it (chaos run 13, Oct 20).
     */
    fun picked(model: CatalogAsset, totalRamBytes: Long): Boolean = model.pick != null && twelveGbPhone(totalRamBytes)

    /** The model to download: the user's pick, else one already on the phone, else the recommended one. */
    fun toInstall(models: List<CatalogAsset>, present: Set<String>, totalRamBytes: Long, chosenId: String? = null): CatalogAsset? =
        models.firstOrNull { it.id == chosenId } ?: models.firstOrNull { it.id in present } ?: recommended(models, totalRamBytes)
}
