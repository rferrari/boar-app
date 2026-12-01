package team.sopa.boar.engine.eval

import team.sopa.boar.engine.EngineTweaks

/**
 * The Evaluation wizard's state (2.2.0, BOAR-97; vaipraonde, 27 Nov: "first which models, then how to evaluate, then
 * go"). Plain and immutable, so tests drive it without the UI: Models → How → Phone setup → Ready.
 *
 * - [models]: the ticked model ids; the plan runs them in the step's list order.
 * - [depth] and [topics] (none ticked is All).
 * - [customSetup]: Auto (the chat's setup, untouched) or Custom, a [draft] of the engine setup for this run only
 *   (BOAR-82). The draft outlives a switch back to Auto, so Custom again shows what was edited.
 */
data class EvalWizard(
    val step: Step = Step.MODELS,
    val available: List<String> = emptyList(),
    val models: Set<String> = emptySet(),
    val depth: BenchDepth = BenchDepth.QUICK,
    val topics: Set<String> = emptySet(),
    val customSetup: Boolean = false,
    val draft: EngineTweaks? = null,
) {
    enum class Step { MODELS, HOW, SETUP, READY }

    /** Only Models can hold the wizard back: a run needs a model. */
    val canNext get() = step != Step.READY && (step != Step.MODELS || models.isNotEmpty())

    fun next(): EvalWizard = if (canNext) copy(step = Step.entries[step.ordinal + 1]) else this

    /** The step before, or null from Models: Back leaves the wizard. */
    fun back(): EvalWizard? = if (step == Step.MODELS) null else copy(step = Step.entries[step.ordinal - 1])

    fun toggleModel(id: String) = if (id !in available) this else copy(models = if (id in models) models - id else models + id)

    fun setDepth(d: BenchDepth) = copy(depth = d)

    fun toggleTopic(id: String) = copy(topics = if (id in topics) topics - id else topics + id)

    fun allTopics() = copy(topics = emptySet())

    /** Custom: the draft starts from [chat], the chat's setup, unless one was already edited in this wizard. */
    fun custom(chat: EngineTweaks) = copy(customSetup = true, draft = draft ?: chat)

    fun auto() = copy(customSetup = false)

    fun editDraft(change: (EngineTweaks) -> EngineTweaks) = if (!customSetup || draft == null) this else copy(draft = change(draft))

    /** The setup this run uses: the draft on Custom; null on Auto (the chat's own). */
    val setup: EngineTweaks? get() = if (customSetup) draft else null

    /**
     * [other] plans the same run: the same models, depth and topics (the step and the setup don't change the plan). A plan
     * made for a wizard that doesn't plan the same is not the one on screen, so Start waits for the new one (CodeRabbit).
     */
    fun plansSameAs(other: EvalWizard?): Boolean = other != null && models == other.models && depth == other.depth && topics == other.topics

    /** The run's plan: the ticked models from [all] in its order, the depth, the ticked topics in [topicFiles]' order. */
    fun plan(all: List<ModelRef>, topicFiles: Map<String, BenchTopic>, sets: EvalSets, labs: List<String>? = null): BenchPresets.Planned =
        BenchPresets.wizardPlan(all.filter { it.id in models }, depth, topicFiles.keys.filter { it in topics }, topicFiles, sets, labs)

    companion object {
        /** A new wizard over [all], with [recommended] (the phone's pick, as setup's) ticked when it is in the list. */
        fun start(all: List<ModelRef>, recommended: String?): EvalWizard {
            val ids = all.map { it.id }
            return EvalWizard(available = ids, models = setOfNotNull(recommended?.takeIf { it in ids }))
        }
    }
}
