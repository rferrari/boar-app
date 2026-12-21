package team.sopa.boar.app

import android.content.Context
import android.os.StatFs
import java.io.File
import java.security.MessageDigest
import team.sopa.boar.engine.models.UsbImport

/**
 * USB offline setup, the phone's half (UsbImport has the rules; scripts/usb-setup.mjs is the computer's half). Models and
 * packs pushed to `Android/data/<pkg>/files/usb-import/` are moved into the app's files one at a time, each checked against
 * its SHA-256 while it's copied, and the pushed copy is deleted, so the phone needs room for one extra file at most.
 * Checked at every start, so the same flow adds a pack to a BOAR that's already set up. Nothing here uses the network.
 *
 * Progress goes to `usb-import/status.json`, which the computer reads over adb.
 */
class UsbImporter(private val services: BoarServices, context: Context) {
    class NotEnoughSpace(val neededBytes: Long) : Exception("not enough space: $neededBytes bytes needed")
    class Corrupt(val file: String) : Exception("$file doesn't match its SHA-256")

    private val dir: File? = context.getExternalFilesDir(null)?.let { File(it, UsbImport.DIR) }
    private val files: File = context.filesDir

    /** The manifest the computer pushed last; until it's there, a push may still be running and nothing is imported. */
    private fun manifestFile() = dir?.let { File(it, UsbImport.MANIFEST) }?.takeIf { it.isFile }

    fun manifest(): UsbImport.Manifest = UsbImport.parse(manifestFile()?.let { runCatching { it.readText() }.getOrNull() })

    fun plan(): UsbImport.Plan {
        val d = dir ?: return UsbImport.Plan(emptyList(), emptyMap())
        val names = d.listFiles { f -> f.isFile }.orEmpty().associate { it.name to it.length() }
        return UsbImport.plan(names, services.catalog.models, manifest())
    }

    /** Something to import: the manifest is there (the push finished) and at least one file matches. */
    fun pending(): Boolean = manifestFile() != null && plan().items.isNotEmpty()


    /** One import at a time in the process: a rotation recomposes the screen and would start a second copy. */
    fun run(onProgress: (String, Long, Long) -> Unit) = synchronized(LOCK) {
        // Any failure ends as "failed" in status.json, so the computer stops waiting; the pushed files stay for a retry.
        try { runLocked(onProgress) } catch (e: Throwable) { if (e !is NotEnoughSpace && e !is Corrupt) status("failed", error = e.message ?: e.javaClass.simpleName); throw e }
    }

    private fun runLocked(onProgress: (String, Long, Long) -> Unit) {
        val manifest = manifest()
        val plan = plan()
        plan.refused.forEach { (name, why) -> android.util.Log.w("BOAR_USB", "refused $name: $why") }
        val total = plan.items.sumOf { it.asset.sizeBytes }
        val biggest = plan.items.maxOfOrNull { it.asset.sizeBytes } ?: 0L
        // A copy a stopped import left behind is never resumed: free its space before counting.
        plan.items.forEach { File(services.fileOf(it.asset).path + ".part").delete() }
        val free = StatFs(files.path).availableBytes
        if (free < biggest + SPACE_MARGIN_BYTES) throw NotEnoughSpace(biggest + SPACE_MARGIN_BYTES).also { status("failed", error = it.message) }
        var done = 0L
        val buf = ByteArray(1 shl 20)
        for (item in plan.items) {
            val src = File(dir, item.source)
            val dest = services.fileOf(item.asset)
            dest.parentFile?.mkdirs()
            val part = File(dest.path + ".part")
            val sha = MessageDigest.getInstance("SHA-256")
            var lastReport = 0L
            try {
                src.inputStream().use { input ->
                    part.outputStream().use { out ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            sha.update(buf, 0, n)
                            done += n
                            if (done - lastReport >= REPORT_EVERY_BYTES) {
                                lastReport = done
                                onProgress(item.asset.id, done, total)
                                status("copying", item.asset.id, done, total)
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                part.delete()
                status("failed", item.asset.id, done, total, e.message)
                throw e
            }
            val hex = sha.digest().joinToString("") { "%02x".format(it) }
            if (!hex.equals(item.asset.sha256, ignoreCase = true)) {
                part.delete()
                // The bad copy is removed from the phone too: pushing again is the fix.
                src.delete()
                status("failed", item.asset.id, done, total, "SHA-256 mismatch: ${item.source}")
                throw Corrupt(item.source)
            }
            if (!part.renameTo(dest)) { part.delete(); throw java.io.IOException("can't move ${item.asset.filename} in place") }
            src.delete()
            // A model outside the catalog is listed like one added from Hugging Face once its file is in place.
            if (manifest.models.any { it.id == item.asset.id }) services.addDiscovered(item.asset)
        }
        services.reloadPacks()
        manifest.activeModelId?.takeIf { id -> services.catalog.byId(id)?.let(services::isInstalled) == true }
            ?.let { services.settings.setActiveModelId("llm", it) }
        File(dir, UsbImport.MANIFEST).delete()
        onProgress("", total, total)
    }

    /** The language the computer picked, when it isn't the one set: the caller applies it (the activity restarts). */
    fun languageToApply(language: String?): String? = language?.takeIf { it != services.settings.languageId }

    /** `usb-import/status.json`, for the computer: copying, indexing, done or failed. */
    fun status(state: String, file: String? = null, done: Long = 0, total: Long = 0, error: String? = null) {
        val d = dir ?: return
        runCatching {
            d.mkdirs()
            val o = org.json.JSONObject().put("state", state).put("done", done).put("total", total).put("at", System.currentTimeMillis())
            file?.let { o.put("file", it) }
            error?.let { o.put("error", it) }
            val tmp = File(d, UsbImport.STATUS + ".tmp")
            tmp.writeText(o.toString())
            // BOAR writes it as its own user, closed to others: adb's shell, which follows it from the computer, has to read it.
            tmp.setReadable(true, false)
            tmp.renameTo(File(d, UsbImport.STATUS))
        }
    }

    companion object {
        private val LOCK = Any()
        /** Room left after the biggest file, for chats, the index and Android itself. */
        const val SPACE_MARGIN_BYTES = 500L * 1024 * 1024
        private const val REPORT_EVERY_BYTES = 16L * 1024 * 1024
    }
}
