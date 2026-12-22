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
        // A whole file, not a download stopped half way (PR 206 review).
        return UsbImport.plan(names, services.catalog.models, manifest()) { services.isInstalled(it) }
    }

    /**
     * A push to finish: its manifest stays until the import and, on a first setup, the index are done ([complete]), so BOAR
     * closed half way picks it up at the next start, even when every file is already in (PR 206 review).
     */
    fun pending(): Boolean {
        // Before Android 11 other apps with storage access can write this folder: the import is off there (PR 206 review).
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return false
        val m = manifestFile() ?: return false
        // A push the person put off with "Not now" waits until the computer sends another one (a new transfer id).
        val put = runCatching { deferMarker.readText() }.getOrNull()
        // A push without an id (older script) is "" on both sides, so "Not now" holds for it too (PR 206 review).
        return put == null || UsbImport.parse(runCatching { m.readText() }.getOrNull()).transfer.orEmpty() != put
    }

    private val deferMarker get() = File(files, "usb-import-deferred")

    /** "Not now": this push is left as it is, and BOAR opens without it until the computer sends a new one. */
    fun defer() {
        val m = manifestFile()
        runCatching { deferMarker.writeText(m?.let { UsbImport.parse(runCatching { it.readText() }.getOrNull()).transfer }.orEmpty()) }
        status("failed", error = "put off on the phone (Not now)")
        // The first-setup marker stays: the next push still finishes the index (PR 206 review).
    }

    /** A first setup over USB that hasn't finished its index: kept in BOAR's files, so a restart still finishes setup. */
    private val setupMarker = File(files, "usb-import-setup")
    fun firstSetupPending(): Boolean = setupMarker.isFile
    fun markFirstSetup() { runCatching { setupMarker.writeText("1") } }

    /** This push is done: its manifest goes, unless a newer push replaced it meanwhile (another transfer id). */
    fun complete() {
        val m = manifestFile()
        if (m != null && UsbImport.parse(runCatching { m.readText() }.getOrNull()).transfer == transfer) m.delete()
        setupMarker.delete()
        deferMarker.delete()
    }

    /** This push's id (its manifest's), repeated in every status, so the computer reads only its own result. */
    private var transfer: String? = null

    /** What the import left out: refused files (name to reason) and files the push listed that weren't on the phone. */
    @Volatile var leftOut: Map<String, String> = emptyMap()
        private set


    /** One import at a time in the process: a rotation recomposes the screen and would start a second copy. */
    fun run(onProgress: (String, Long, Long) -> Unit) = synchronized(LOCK) {
        // Any failure ends as "failed" in status.json, so the computer stops waiting; the pushed files stay for a retry.
        try { runLocked(onProgress) } catch (e: Throwable) { if (e !is NotEnoughSpace && e !is Corrupt) status("failed", error = e.message ?: e.javaClass.simpleName); throw e }
    }

    private fun runLocked(onProgress: (String, Long, Long) -> Unit) {
        val manifest = manifest()
        transfer = manifest.transfer
        val plan = plan()
        plan.refused.forEach { (name, why) -> android.util.Log.w("BOAR_USB", "refused $name: $why") }
        leftOut = plan.refused + plan.missing.associateWith { "not on the phone" }
        val total = plan.items.sumOf { it.asset.sizeBytes }
        val biggest = plan.items.maxOfOrNull { it.asset.sizeBytes } ?: 0L
        // A copy a stopped import left behind is never resumed: free its space before counting.
        plan.items.forEach { File(services.fileOf(it.asset).path + ".part").delete() }
        val free = StatFs(files.path).availableBytes
        // Nothing to copy (every file already in, after a restart): no space is needed (PR 206 review).
        if (plan.items.isNotEmpty() && free < biggest + SPACE_MARGIN_BYTES) throw NotEnoughSpace(biggest + SPACE_MARGIN_BYTES).also { status("failed", error = it.message) }
        var done = 0L
        val buf = ByteArray(1 shl 20)
        for (item in plan.items) {
            val src = File(dir, item.source)
            val dest = services.fileOf(item.asset)
            // Only inside BOAR's own files (UsbImport.parse keeps a manifest model in models/; this is the second lock).
            if (!dest.canonicalPath.startsWith(files.canonicalPath + File.separator)) throw java.io.IOException("refused: ${item.asset.filename} is outside BOAR's files")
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
            // A model outside the catalog is listed like one added from Hugging Face once its file is in place; a catalog
            // file gets the verified record a download gets. Only then does the pushed copy go, so a stop before this
            // point leaves it for the next start (PR 206 review).
            if (manifest.models.any { it.id == item.asset.id }) services.addDiscovered(item.asset)
            // A record that couldn't be saved keeps the pushed copy, for the next start to try again (PR 206 review).
            else if (!team.sopa.boar.engine.models.AssetStore(files, services.catalog).adoptVerified(item.asset)) {
                status("failed", item.asset.id, done, total, "couldn't record ${item.asset.filename} as checked")
                throw java.io.IOException("couldn't record ${item.asset.filename} as checked")
            }
            src.delete()
        }
        services.reloadPacks()
        manifest.activeModelId?.takeIf { id -> services.catalog.byId(id)?.let(services::isInstalled) == true }
            ?.let { services.settings.setActiveModelId("llm", it) }
        // The manifest stays until complete(): the index may still have to run.
        onProgress("", total, total)
    }

    /** The language the computer picked, when it isn't the one set: the caller applies it (the activity restarts). */
    fun languageToApply(language: String?): String? = language?.takeIf { it != services.settings.languageId }

    /** `usb-import/status.json`, for the computer: copying, indexing, done or failed, with what was left out. */
    fun status(state: String, file: String? = null, done: Long = 0, total: Long = 0, error: String? = null) {
        val d = dir ?: return
        runCatching {
            d.mkdirs()
            val o = org.json.JSONObject().put("state", state).put("done", done).put("total", total).put("at", System.currentTimeMillis())
            transfer?.let { o.put("transfer", it) }
            if (leftOut.isNotEmpty()) o.put("leftOut", org.json.JSONObject(leftOut))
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
