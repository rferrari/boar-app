package team.sopa.boar.engine.desktop

import team.sopa.boar.engine.models.AssetKind
import team.sopa.boar.engine.models.AssetStore.DownloadException
import team.sopa.boar.engine.models.CatalogAsset
import team.sopa.boar.engine.models.PackEdition
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * Copies a knowledge pack from a paired computer over the Wi-Fi (GET /v1/packs/{id}/file), instead of downloading it
 * again. The bytes go to a .part file named after the pack's hash, so a copy resumes only into the same version, and
 * become the pack only when the whole file matches that hash.
 */
object PackCopy {
    /** The part of [pack] beside [dest]. Its name doesn't end in .sqlite, so the app never opens it as a pack. */
    fun part(pack: DesktopClient.Pack, dest: File) = File(dest.path + ".${pack.sha256?.take(12)}.part")

    /** A pack that isn't BOAR's own: listed and removed by its file, like one the user imported. */
    fun asset(pack: DesktopClient.Pack) = CatalogAsset(pack.id, AssetKind.CORPUS, pack.name, filename = "corpus/${pack.file}", sizeBytes = pack.sizeBytes,
        sha256 = pack.sha256.orEmpty(), sourceUrl = "", license = "", description = "", required = false, format = "sqlite-pack", language = pack.language)

    /**
     * What [pack] is on this phone: the catalog's pack when it's that very file, else the user's own. Null when it has a
     * catalog pack's name with other bytes (another edition): BOAR wouldn't open it, so it isn't offered.
     */
    fun target(pack: DesktopClient.Pack, catalog: List<CatalogAsset>): CatalogAsset? {
        val named = catalog.firstOrNull { it.id == pack.catalogId || PackEdition.sameEdition(it.id, pack.file) } ?: return asset(pack)
        return named.takeIf { it.filename == "corpus/${pack.file}" && it.sha256.equals(pack.sha256, ignoreCase = true) }
    }

    /**
     * Blocking (network). On a lost connection the part stays and the next call goes on from it; on a wrong hash it's
     * deleted. [dest] is replaced only by a whole, checked file. [stopped] is read between chunks.
     */
    fun copy(client: DesktopClient, url: String, token: String, pack: DesktopClient.Pack, asset: CatalogAsset, dest: File, stopped: () -> Boolean, onProgress: (Long) -> Unit) {
        val sha = requireNotNull(pack.sha256) { "no hash yet" }
        val part = part(pack, dest)
        dest.parentFile?.mkdirs()
        // Parts of versions the computer no longer has.
        dest.parentFile?.listFiles { f -> f.name.startsWith("${dest.name}.") && f.name.endsWith(".part") && f != part }?.forEach { it.delete() }
        if (part.length() > pack.sizeBytes) part.delete()
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 18)
        var done = 0L
        if (part.isFile) part.inputStream().use { i -> while (true) { check(stopped); val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n); done += n } }
        if (done < pack.sizeBytes) {
            check(stopped)
            val c = client.openPack(url, token, pack.id, done, sha)
            try {
                if (done > 0 && c.responseCode != 206) { md.reset(); done = 0 }
                val total = if (done > 0) c.getHeaderField("Content-Range")?.takeIf { it.startsWith("bytes $done-") }?.substringAfterLast('/')?.toLongOrNull() else c.contentLengthLong
                if (total != pack.sizeBytes) throw DownloadException.SizeChanged(asset, total ?: -1)
                FileOutputStream(part, done > 0).use { out ->
                    c.inputStream.use { i ->
                        while (true) {
                            check(stopped)
                            val n = i.read(buf)
                            if (n < 0) break
                            if (done + n > pack.sizeBytes) throw DownloadException.SizeChanged(asset, done + n)
                            out.write(buf, 0, n); md.update(buf, 0, n); done += n
                            onProgress(done)
                        }
                    }
                }
            } finally {
                c.disconnect()
            }
            if (done != pack.sizeBytes) throw IOException("The copy was cut off.")
        }
        if (!md.digest().joinToString("") { "%02x".format(it) }.equals(sha, ignoreCase = true)) { part.delete(); throw DownloadException.Checksum(asset) }
        if (!part.renameTo(dest)) throw IOException("Couldn't move ${dest.name} in place.")
    }

    private fun check(stopped: () -> Boolean) { if (stopped()) throw IOException("Stopped.") }
}
