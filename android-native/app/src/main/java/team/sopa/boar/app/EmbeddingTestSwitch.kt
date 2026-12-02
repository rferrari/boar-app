package team.sopa.boar.app

import java.io.File

/**
 * The embedding test (t9 0436), debug and devtest builds only: a search model pushed to files/embedding-test/
 * embedding.gguf (granite-embedding-107m-multilingual) replaces the catalog's from the next app start, in the chat
 * (BoarServices) and in the bench runner (DeviceEvalRunner), and only packs built with that file (by SHA-256) load.
 * Release builds never read it: [file] is null there whatever is on disk (BuildConfig.DEBUG is false). Delete the file
 * and restart to go back.
 */
object EmbeddingTestSwitch {
    const val PATH = "embedding-test/embedding.gguf"

    /** The pushed search model, or null: release builds, or no file. */
    fun file(filesDir: File): File? =
        if (team.sopa.boar.BuildConfig.DEBUG) File(filesDir, PATH).takeIf { it.isFile } else null

    fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val buf = ByteArray(1 shl 20); while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
