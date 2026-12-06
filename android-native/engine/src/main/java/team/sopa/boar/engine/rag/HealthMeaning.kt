package team.sopa.boar.engine.rag

/**
 * A health or first-aid question by its meaning (health-meaning-20261205). The health route and the health words
 * ([NothingRelevant.isHealth]) catch questions that name the thing; on fresh questions in everyday words they found 26%
 * and 33% of health questions (43% and 50% of first aid): "my 2 year old just drank some of the blue stuff under the
 * sink", "grandma hit her head and keeps asking the same thing". The search already embeds the question with the
 * search model; here that vector meets one learned direction ([WEIGHTS], a logistic regression on 672 labelled EN/PT
 * questions and 85 prototypes): one dot product, no extra embedding.
 *
 * Measured on the desktop with granite r2, held-out (a set written apart from the training data, 80 health and 120
 * non-health questions): route, words or meaning found 78 of 80 health questions and all 40 first-aid ones; route or
 * words alone found 26 and 20. False alarms rose from 9 to 16 of 120 (half the set is health-sounding near-misses; the
 * meaning's own were pet care, "that beat is sick", a PC virus, an overheating laptop). A false alarm only swaps in
 * the first-aid wording of the "nothing relevant" note. It misses suicidal thoughts said without health words more
 * often than anything else; the route has no crisis words either.
 *
 * Only for the search model it was trained on (granite r2, 384 dimensions); with any other model no question is
 * health by meaning. Off: the route and the words alone, as before.
 */
object HealthMeaning {
    /** The switch, read by [NothingRelevant.healthNote]. */
    @Volatile var enabled: Boolean = true

    /** The search model whose vectors [WEIGHTS] reads. */
    const val MODEL_SHA256 = SearchModelFloors.GRANITE_R2_SHA256

    /** The score from which a question is health: picked on the training set (10-fold, at most 1.5% false alarms beyond route and words). */
    const val THRESHOLD = 0.361

    const val BIAS = -1.46071f

    /** The learned direction, for L2-normalized granite r2 question vectors. */
    val WEIGHTS = floatArrayOf(
        -1.46578f, 0.60424f, -1.17544f, 1.44998f, -0.26211f, 0.82282f, -0.11605f, -0.68031f,
        2.04739f, -0.91887f, 0.88764f, 0.94992f, -2.08876f, -0.51668f, 0.02382f, -0.09016f,
        -1.33355f, 0.39523f, 1.95025f, 0.51016f, -0.38438f, 0.11818f, -0.92479f, -0.35736f,
        0.81730f, 0.60871f, 0.34805f, 0.12926f, -0.61383f, 0.15234f, 1.28932f, -0.68937f,
        -0.24002f, -0.00442f, -0.09290f, 1.57717f, 0.20902f, -1.03259f, 0.01089f, 0.00209f,
        0.12935f, -2.23554f, -1.20193f, -1.08324f, 0.22557f, -0.43396f, 0.17871f, 2.55752f,
        -0.17394f, -0.62461f, -1.43918f, 1.30019f, 0.59956f, 0.94981f, -0.05039f, 1.78428f,
        -0.10577f, -0.75799f, -0.06489f, 0.63586f, 0.32986f, 0.10956f, 1.44794f, -0.53020f,
        -0.02115f, 0.98763f, 0.18174f, 0.90222f, -1.08011f, -0.66080f, 0.34303f, -0.37920f,
        -0.89326f, -1.83600f, -0.96325f, 0.35921f, -1.29686f, 0.53517f, 1.55354f, 0.20363f,
        1.19371f, 0.82867f, 1.03453f, 0.35089f, 0.57669f, 1.39857f, 0.89785f, 0.47737f,
        0.05420f, 0.14967f, -1.12520f, -0.50639f, -0.46258f, 0.25416f, 0.48260f, 0.90961f,
        0.54861f, -0.90045f, -1.35105f, -0.78026f, 0.82889f, 0.87587f, 0.72577f, -0.64187f,
        0.37573f, 2.33549f, 0.62496f, -1.05982f, -1.30098f, -0.04620f, -2.16911f, -0.51691f,
        -0.55485f, -0.42859f, 0.21528f, -0.74909f, 0.69459f, 0.49068f, -0.10391f, 0.64461f,
        0.21682f, 1.39990f, 0.67261f, -2.42141f, 0.25444f, -0.87590f, -1.14715f, 0.18507f,
        1.93282f, -0.99645f, 0.79844f, 2.81063f, 0.72633f, -0.99779f, 0.41567f, -0.26337f,
        1.40509f, 1.55914f, -2.93958f, -0.89087f, 1.57866f, -0.29886f, -0.03440f, 1.98534f,
        -0.40942f, 0.52966f, -3.26589f, 0.67347f, -0.23603f, 0.97544f, -0.72340f, 0.03050f,
        1.12324f, 0.20380f, -0.88783f, -0.22772f, 0.08684f, 0.20500f, -0.70366f, 1.38181f,
        1.26235f, -0.10036f, 1.44680f, 0.55318f, 0.32199f, -0.76527f, 0.38059f, 0.78455f,
        -0.27905f, -0.69380f, -2.34958f, -0.37394f, 0.55068f, -0.13367f, 0.98649f, -0.49451f,
        1.11955f, 0.79029f, 0.54496f, 0.57263f, 1.28231f, -0.78002f, 0.68675f, 0.02488f,
        -0.41928f, 0.43440f, -0.06740f, -0.02155f, 0.97565f, -0.34074f, 1.24490f, -0.57246f,
        -0.69091f, -0.79780f, -0.04263f, 0.37459f, 0.39820f, -0.89112f, -1.01672f, -1.72172f,
        -1.68108f, -0.50198f, 0.19171f, 0.19314f, 1.14323f, 0.42276f, 0.22829f, 1.15592f,
        -0.65991f, -1.11616f, -0.79828f, 0.10147f, 0.51128f, 1.15444f, 1.14203f, 3.11183f,
        -1.09198f, 0.18652f, 0.25736f, -0.60414f, 0.87799f, -0.20563f, 0.41577f, 0.34896f,
        0.62119f, 0.00555f, 0.52491f, 0.51223f, -0.52604f, -0.67853f, -0.67467f, -0.91898f,
        -0.34699f, 0.23682f, 0.65831f, -0.80976f, 0.44580f, -0.21804f, 0.12579f, -0.84266f,
        0.05018f, -0.63144f, -0.05147f, -1.28713f, 0.21024f, -0.40238f, 0.85046f, -0.40183f,
        0.75556f, -0.35471f, 0.37106f, -1.10299f, -0.66572f, -0.27641f, -0.26586f, 2.07681f,
        -0.37066f, -0.00159f, 1.16537f, -0.19844f, 0.50754f, 1.06258f, -0.30051f, 0.42394f,
        -0.09387f, -0.44707f, -1.58907f, 1.77553f, 0.26559f, 0.56521f, -0.61184f, -0.02740f,
        -1.13853f, 1.45911f, -0.23896f, 1.96573f, -0.95631f, 0.11312f, -0.62561f, -0.43886f,
        -0.46040f, 0.60453f, 0.81164f, -0.66064f, -0.68458f, -1.18247f, 1.01670f, 0.04790f,
        -0.63702f, 0.37548f, -1.29496f, 0.50838f, 0.45537f, 0.00034f, 0.36763f, 0.09012f,
        0.39991f, -0.80878f, -0.90012f, -0.52645f, 0.02698f, 0.14378f, -0.70050f, 0.16010f,
        -0.27935f, 1.42928f, -1.15650f, -0.95055f, -1.26760f, -0.14326f, 0.49234f, -0.99042f,
        0.28458f, -0.07606f, 0.45650f, -0.99138f, 0.39575f, 0.38553f, 0.45031f, 0.27760f,
        0.16343f, 0.11252f, 0.23710f, -0.34951f, 1.27977f, 0.68125f, -0.48145f, -1.71054f,
        -1.10058f, 1.46912f, -0.53203f, -0.04316f, 0.86883f, 0.08500f, -0.78459f, -0.70878f,
        0.50719f, -0.60934f, -0.17840f, -1.08035f, 1.53534f, -1.07179f, -0.53225f, 1.38666f,
        0.57022f, -1.93891f, -0.48653f, -2.40038f, 0.12487f, -2.36676f, 0.56097f, 0.70545f,
        -0.11055f, -0.96632f, 0.09699f, -0.09760f, -0.53604f, 0.19728f, -1.51845f, -0.32975f,
        0.70371f, -0.41366f, -1.83232f, 0.28535f, 0.83085f, 0.29518f, -2.16071f, 0.34840f,
        -1.40938f, 1.39922f, 1.36806f, -0.74337f, -0.60243f, 0.02472f, -0.10800f, 1.25552f,
        0.38606f, 0.94134f, -0.07862f, 0.31455f, -0.97069f, -1.19262f, -0.27763f, -0.25233f,
    )

    /** [vec]'s score: above [THRESHOLD] is health. */
    fun score(vec: FloatArray): Double {
        var dot = BIAS.toDouble()
        for (i in WEIGHTS.indices) dot += WEIGHTS[i] * vec[i]
        return dot
    }

    /** [vec], from the search model [modelSha256], is a health question's (false when off, for another model, or without a vector). */
    fun isHealth(vec: FloatArray?, modelSha256: String?): Boolean =
        enabled && vec != null && modelSha256 == MODEL_SHA256 && vec.size == WEIGHTS.size && score(vec) >= THRESHOLD

    /** Verdicts of recent searches that sent nothing, by the text searched (a few kept), for the answer's note. */
    private val verdicts = object : LinkedHashMap<String, Boolean>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 8
    }

    /** Called by the search with the vector it already computed for [text]. */
    fun remember(text: String, vec: FloatArray?, modelSha256: String?) {
        val v = isHealth(vec, modelSha256)
        synchronized(verdicts) { verdicts[text] = v }
    }

    /** The search of [text] found nothing and its vector reads as health (and the switch is on). */
    fun verdict(text: String): Boolean = enabled && synchronized(verdicts) { verdicts[text] } == true

    fun clear() = synchronized(verdicts) { verdicts.clear() }
}
