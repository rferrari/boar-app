package team.sopa.boar.engine.rag

/**
 * A health or first-aid question by its meaning (health-meaning-20261205). The health route and the health words
 * ([NothingRelevant.isHealth]) catch questions that name the thing; on fresh questions in everyday words they found 26%
 * and 33% of health questions (43% and 50% of first aid): "my 2 year old just drank some of the blue stuff under the
 * sink", "grandma hit her head and keeps asking the same thing". The search already embeds the question with the
 * search model; here that vector meets one learned direction ([WEIGHTS], a logistic regression on 933 labelled EN/PT
 * questions and prototypes, v3 of health-tune-20261206): one dot product, no extra embedding.
 *
 * Measured on the desktop with granite r2, held-out (a set written apart from the training data, 80 health and 120
 * non-health questions): route, words or meaning found 78 of 80 health questions and all 40 first-aid ones; route or
 * words alone found 26 and 20. False alarms rose from 9 to 16 of 120 (half the set is health-sounding near-misses; the
 * meaning's own were pet care, "that beat is sick", a PC virus, an overheating laptop). A false alarm only swaps in
 * the first-aid wording of the "nothing relevant" note. It misses suicidal thoughts said without health words more
 * often than anything else; the route has no crisis words either.
 *
 * v3 (Dec 6) added pets, gadgets, slang and metaphors as negatives and the [GATE]. On a third fresh held-out set it
 * found the same first aid as v2 (36 of 40; it misses drain cleaner on an arm and, in Portuguese, hot oil, a seizure, a
 * fallen man's hip) with half the false alarms (12 instead of 25 of 120), still above the 3% wanted.
 *
 * Only for the search model it was trained on (granite r2, 384 dimensions); with any other model no question is
 * health by meaning. Off: the route and the words alone, as before.
 */
object HealthMeaning {
    /** The switch, read by [NothingRelevant.healthNote]. */
    @Volatile var enabled: Boolean = true

    /** The search model whose vectors [WEIGHTS] reads. */
    const val MODEL_SHA256 = SearchModelFloors.GRANITE_R2_SHA256

    /** The score from which a question is health by its meaning alone (health-tune-20261206, v3). */
    const val THRESHOLD = 0.35

    /**
     * The score a question the route or the health words catch must still reach: below it the meaning overrules them
     * ("the stock market is bleeding", a bleach stain). On a fresh held-out set it halved the false alarms (25 to 12 of
     * 120) with the same first aid found (36 of 40).
     */
    const val GATE = -0.25

    const val BIAS = -1.63254f

    /** The learned direction, for L2-normalized granite r2 question vectors. */
    val WEIGHTS = floatArrayOf(
        -1.37996f, 0.78935f, -1.69123f, 1.74177f, -0.79544f, 0.93939f, -0.28948f, -1.04845f,
        2.78250f, -1.13223f, 0.76073f, 1.16252f, -2.40188f, -0.95964f, -0.50149f, 0.08703f,
        -1.51978f, 0.30795f, 2.22280f, 0.40339f, -0.41088f, 0.21586f, -1.07647f, -0.56835f,
        0.93795f, 0.94519f, 0.30366f, 0.42551f, -1.32213f, 0.37597f, 1.33469f, -0.83257f,
        0.05472f, 0.45599f, -0.06995f, 1.40459f, 0.10202f, -1.11784f, 0.05873f, 0.22067f,
        0.30819f, -2.35784f, -2.17674f, -0.61602f, 0.45536f, -0.30115f, 0.15898f, 3.12064f,
        -0.02005f, -0.93512f, -2.28725f, 1.72688f, 0.82881f, 0.88613f, -0.11356f, 2.03595f,
        0.08459f, -0.99771f, 0.24363f, 0.66578f, 0.53451f, 0.17236f, 1.55436f, -0.66230f,
        -0.25209f, 1.02212f, 0.20346f, 1.45810f, -1.46581f, -0.61580f, 0.43321f, -0.30102f,
        -0.77925f, -2.41949f, -1.04403f, 0.51340f, -0.95157f, 0.46268f, 1.78636f, -0.14280f,
        1.16441f, 0.94652f, 1.02417f, 0.48389f, 0.86700f, 1.38573f, 0.91002f, 0.73531f,
        -0.00152f, -0.11126f, -1.27339f, -0.53997f, -0.52044f, 0.17171f, 0.38974f, 1.17646f,
        0.79784f, -0.66909f, -1.27543f, -0.90607f, 1.29873f, 1.20151f, 0.99061f, -0.86885f,
        -0.31972f, 2.40829f, 0.59272f, -1.39065f, -1.73525f, -0.25913f, -2.30382f, -0.64263f,
        -0.49716f, -0.81022f, -0.19104f, -0.67283f, 0.84028f, 0.42292f, 0.53946f, 0.53151f,
        0.42663f, 1.67728f, 0.89592f, -2.12172f, 0.79871f, -1.07014f, -1.35044f, -0.06369f,
        2.16763f, -0.99704f, 0.96441f, 3.26087f, 0.51182f, -0.95166f, 0.22630f, 0.01362f,
        2.00899f, 2.26667f, -2.81907f, -0.70289f, 2.25713f, -0.44675f, -0.08913f, 2.02135f,
        -0.22404f, 0.57546f, -3.92580f, 1.06334f, -0.31128f, 0.76447f, -1.11803f, 0.19361f,
        1.17040f, 0.50466f, -1.10039f, -0.15273f, 0.30136f, 0.06865f, -0.76143f, 1.64229f,
        1.21711f, -0.08701f, 1.49377f, 0.50437f, 0.34917f, -0.97913f, 0.40984f, 0.61766f,
        -0.35333f, -0.49755f, -2.78400f, -0.09705f, 0.32625f, 0.15689f, 1.19547f, -0.48276f,
        1.25352f, 0.89574f, 0.74990f, 0.71756f, 1.89005f, -0.94471f, 0.94448f, -0.36869f,
        -0.20512f, 0.68380f, -0.23487f, -0.32390f, 1.24238f, -0.26260f, 1.13577f, -0.28423f,
        -0.27567f, -0.82546f, -0.46045f, 0.41211f, 0.52175f, -0.98089f, -1.21670f, -1.89497f,
        -1.65273f, -0.40721f, 0.36945f, 0.51917f, 1.24009f, 0.43803f, -0.13820f, 1.19745f,
        -0.78095f, -1.35348f, -1.04734f, 0.27911f, 0.94931f, 1.16898f, 1.36872f, 3.24422f,
        -1.18295f, 0.36173f, -0.32167f, -0.33270f, 0.64588f, -0.14986f, 0.68234f, 0.64837f,
        0.76296f, 0.39041f, 0.65654f, 0.48959f, -0.86057f, -1.21940f, -0.88986f, -0.88570f,
        -0.86068f, 0.11132f, 0.87220f, -0.80825f, 0.48020f, -0.25283f, -0.34318f, -0.70556f,
        0.02474f, -0.57385f, -1.10993f, -1.03717f, 0.37998f, -0.48459f, 1.02027f, -0.38394f,
        0.61717f, 0.21400f, 0.15295f, -0.92015f, -0.34113f, -0.69208f, -0.19248f, 2.60550f,
        -0.39740f, -0.26684f, 1.46136f, -0.45461f, 0.75557f, 1.06281f, -0.41408f, 0.33344f,
        -0.13215f, -0.70440f, -2.33512f, 1.91294f, -0.18547f, 0.49262f, -1.18014f, 0.00661f,
        -1.54654f, 1.28175f, -0.68323f, 2.18815f, -0.91456f, 0.55967f, -0.60164f, -0.34214f,
        -1.33882f, 0.53796f, 0.90985f, -0.85522f, -0.37699f, -1.27399f, 0.54151f, 0.27393f,
        -0.58978f, 0.49324f, -1.66882f, 0.76533f, 0.76113f, -0.15530f, 0.45422f, 0.74483f,
        0.52303f, -0.86030f, -1.05897f, -0.90023f, -0.16030f, 0.09649f, -0.87978f, 0.36257f,
        0.13713f, 1.55875f, -0.74974f, -0.90073f, -1.25202f, -0.03217f, 0.20891f, -1.18145f,
        0.37128f, -0.52106f, 0.67741f, -1.23732f, 0.17866f, 0.41633f, 0.63818f, 0.75971f,
        0.14796f, 0.58273f, 0.23656f, -0.09101f, 1.29170f, 0.93247f, -0.59947f, -1.97105f,
        -0.98152f, 1.64240f, -0.51737f, -0.10065f, 1.03848f, 0.35243f, -1.10191f, -0.73448f,
        0.28701f, -0.21551f, 0.08477f, -1.38962f, 1.38957f, -1.37854f, -0.76888f, 1.45465f,
        0.25611f, -2.49344f, -0.58638f, -2.99170f, 0.22544f, -2.81319f, 0.70117f, 0.83531f,
        0.12386f, -1.02754f, 0.34046f, -0.26611f, -0.50357f, 0.53839f, -1.40421f, -0.07382f,
        0.39960f, -0.41313f, -2.18266f, -0.07275f, 1.13955f, 0.58834f, -2.16163f, 0.59651f,
        -1.56243f, 1.18350f, 1.68891f, -1.58917f, -0.60086f, -0.11156f, -0.10814f, 1.61389f,
        0.48869f, 0.86510f, 0.40179f, 0.41330f, -1.37245f, -1.78944f, -0.72652f, -0.57002f,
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

    /** Scores of recent searches that sent nothing, by the text searched (a few kept; null: no usable vector). */
    private val scores = object : LinkedHashMap<String, Double?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Double?>?) = size > 8
    }

    /** Called by the search with the vector it already computed for [text]. */
    fun remember(text: String, vec: FloatArray?, modelSha256: String?) {
        val v = if (vec != null && modelSha256 == MODEL_SHA256 && vec.size == WEIGHTS.size) score(vec) else null
        synchronized(scores) { scores[text] = v }
    }

    /** The remembered score of [text]'s search (null: off, never searched, or no vector from the trained model). */
    fun scoreOf(text: String): Double? = if (!enabled) null else synchronized(scores) { scores[text] }

    /** The search of [text] found nothing and its vector reads as health (and the switch is on). */
    fun verdict(text: String): Boolean = scoreOf(text)?.let { it >= THRESHOLD } == true

    /**
     * Health by the route or the words ([byWords]) and the meaning of [text]'s search together: the meaning alone from
     * [THRESHOLD], the route or the words only when the meaning reaches [GATE]; without a score, the route or the words.
     */
    fun gated(text: String, byWords: Boolean): Boolean {
        val s = scoreOf(text) ?: return byWords
        return s >= THRESHOLD || (byWords && s >= GATE)
    }

    fun clear() = synchronized(scores) { scores.clear() }
}
