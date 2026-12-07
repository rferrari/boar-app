package team.sopa.boar.engine.models

/**
 * A test build's local copy of BOAR's own release files (adam, Dec 3: "test on f3 and x6 before uploading new models or
 * packs"). Built with -Pboar.downloadMirror=http://127.0.0.1:8899 and run with `adb reverse tcp:8899 tcp:8899`, the
 * phone fetches BOAR's own files (its GitHub releases and its Hugging Face repos) from the laptop instead, by file name,
 * byte for byte the files to upload later (the sha256 check still applies). Other hosts (other Hugging Face repos) are
 * untouched. Empty in every normal build.
 */
object DownloadMirror {
    const val RELEASES = "https://github.com/rferrari/boar-app/releases/download/"
    const val HUGGING_FACE = "https://huggingface.co/BOAR-App/"
    const val HUGGING_FACE_DATA = "https://huggingface.co/datasets/BOAR-App/"

    @Volatile var base: String = ""

    /** [sourceUrl] as this build fetches it. */
    fun url(sourceUrl: String, base: String = this.base): String =
        if (base.isBlank() || listOf(RELEASES, HUGGING_FACE, HUGGING_FACE_DATA).none { sourceUrl.startsWith(it) }) sourceUrl
        else base.trimEnd('/') + "/" + sourceUrl.substringAfterLast('/').substringBefore('?')
}
