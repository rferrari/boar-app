package team.sopa.boar.engine.labs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.labs.DesignerReady.Missing
import team.sopa.boar.engine.labs.PluginModelList.Declared

/**
 * Plugin models in the Model Catalog (adam, Dec 2: "Designer model on catalog, like the embedding one, but user can
 * download/remove, but keep as reference to download it back again"): a plugin declares its model, the catalog lists it
 * in its own section, removal keeps it listed, and Designer and the catalog share one download state. Also 🎨's label says
 * which piece is missing, the engine or the model.
 */
class PluginModelCatalogTest {
    private val app = "../app/src"
    private fun read(path: String) = java.io.File("$app/$path").readText()
    private val designer = "labs/plugins/designer/java/team/sopa/boar/labs/designer"
    private fun designerStrings(d: String) = read("labs/plugins/designer/res/$d/strings_lab_image.xml")
    private fun native(d: String) = read("main/res/$d/strings_native.xml")

    /** The section of [src] from [start] to [end]; fails when either marker is missing. */
    private fun section(src: String, start: String, end: String): String {
        assertTrue("missing marker: $start", src.contains(start))
        val after = src.substringAfter(start)
        assertTrue("missing marker: $end", after.contains(end))
        return after.substringBefore(end)
    }

    private val designerModel = Declared("image", "lab-sdxs-512-q8")

    @Test fun `a removed plugin model stays listed, with Labs on`() {
        // Not on the phone (removed, or never downloaded): still listed, so its Download brings it back.
        assertEquals(listOf(designerModel), PluginModelList.listed(listOf(designerModel), labsOn = true, onPhone = emptySet()))
        assertEquals(listOf(designerModel), PluginModelList.listed(listOf(designerModel), labsOn = true, onPhone = setOf("lab-sdxs-512-q8")))
    }

    @Test fun `with Labs off only a plugin model still on the phone is listed, for its space`() {
        assertEquals(emptyList<Declared>(), PluginModelList.listed(listOf(designerModel), labsOn = false, onPhone = emptySet()))
        assertEquals(listOf(designerModel), PluginModelList.listed(listOf(designerModel), labsOn = false, onPhone = setOf("lab-sdxs-512-q8")))
    }

    @Test fun `a model two plugins declare is listed once`() {
        val twice = listOf(designerModel, Declared("other", "lab-sdxs-512-q8"), Declared("other", "lab-x"))
        assertEquals(listOf("lab-sdxs-512-q8", "lab-x"), PluginModelList.listed(twice, labsOn = true, onPhone = emptySet()).map { it.assetId })
    }

    @Test fun `the space a download still needs, counting a partial file`() {
        assertEquals(0L, PluginModelList.shortBy(sizeBytes = 683, partialBytes = 0, freeBytes = 1000))
        assertEquals(183L, PluginModelList.shortBy(sizeBytes = 683, partialBytes = 0, freeBytes = 500))
        // Half already downloaded: only the rest has to fit.
        assertEquals(0L, PluginModelList.shortBy(sizeBytes = 683, partialBytes = 300, freeBytes = 400))
        // Free space unknown: nothing said up front, the download's own check decides.
        assertEquals(0L, PluginModelList.shortBy(sizeBytes = 683, partialBytes = 0, freeBytes = 0))
    }

    @Test fun `the engine missing is said before the model missing`() {
        assertEquals(Missing.ENGINE, DesignerReady.missing(engineFound = false, modelPresent = false))
        assertEquals(Missing.ENGINE, DesignerReady.missing(engineFound = false, modelPresent = true))
        assertEquals(Missing.MODEL, DesignerReady.missing(engineFound = true, modelPresent = false))
        assertEquals(Missing.NONE, DesignerReady.missing(engineFound = true, modelPresent = true))
    }

    @Test fun `Illustrate's label names the missing piece, else what it does`() {
        assertEquals("native.labs.image.illustrateGetModel", DesignerReady.illustrateKey(Missing.MODEL, running = false, done = false))
        assertEquals("native.labs.image.illustrate", DesignerReady.illustrateKey(Missing.NONE, running = false, done = false))
        assertEquals("native.labs.image.illustrateRunning", DesignerReady.illustrateKey(Missing.NONE, running = true, done = false))
        assertEquals("native.labs.image.illustrateAgain", DesignerReady.illustrateKey(Missing.NONE, running = false, done = true))
        assertEquals("native.labs.image.illustrateNoEngine", DesignerReady.notReadyKey(Missing.ENGINE))
        assertEquals("native.labs.image.illustrateNotReady", DesignerReady.notReadyKey(Missing.MODEL))
    }

    @Test fun `without the engine Illustrate is not in the sheet, without the model it opens Designer`() {
        // adam, Dec 21: a greyed "Illustrate (this version has no drawing engine)" doesn't fit; hide it. Without the model,
        // show Designer and open its page, where the download is.
        assertFalse(DesignerReady.inSheet(Missing.ENGINE))
        assertTrue(DesignerReady.inSheet(Missing.MODEL))
        assertTrue(DesignerReady.inSheet(Missing.NONE))
        assertTrue(DesignerReady.opensPage(Missing.MODEL))
        assertFalse(DesignerReady.opensPage(Missing.NONE))
        assertFalse(DesignerReady.opensPage(Missing.ENGINE))
    }

    @Test fun `the answer sheet can open a plugin's page, and Designer's settings can download its model`() {
        val lab = read("labs/java/team/sopa/boar/labs/LabPlugin.kt")
        assertTrue(lab.contains("val opensPage: Boolean = false"))
        val hooks = read("labs/java/team/sopa/boar/labs/LabHooks.kt")
        val sheet = section(hooks, "fun AnswerActions(", "fun AnswerExtras(")
        assertTrue(sheet.contains("onOpenPlugin: (String) -> Unit") && sheet.contains("if (act.opensPage) onOpenPlugin(labId) else act.onClick()"))
        val chat = read("main/java/team/sopa/boar/ui/chat/ChatScreen.kt")
        assertTrue(chat.contains("LabHooks.AnswerActions(ref, onOpenPlugin)"))
        val screen = read("$designer/ImageLabScreen.kt")
        val settings = section(screen, "private fun SettingsSheet(", "private const val STRIP")
        assertTrue(settings.contains("vm.download()") && settings.contains("native.labs.image.download"))
    }

    @Test fun `the chat's Illustrate and draw me use the missing piece, not ready() alone`() {
        val screen = read("$designer/ImageLabScreen.kt")
        val actions = section(screen, "override fun answerActions(", "override fun answerNotes(")
        assertTrue(actions.contains("DesignerReady.missing(") && actions.contains("DesignerReady.illustrateKey(") && actions.contains("DesignerReady.notReadyKey("))
        assertTrue(actions.contains("DesignerReady.inSheet(missing)") && actions.contains("DesignerReady.opensPage(missing)"))
        val tool = section(screen, "override val answerTool", "override val emoji")
        assertTrue(tool.contains("DrawRequest.noEngine(ask.lang)") && tool.contains("DrawRequest.TOOL_NO_ENGINE"))
        for (lang in DrawRequest.Lang.entries) assertTrue(DrawRequest.noEngine(lang).isNotBlank() && DrawRequest.noEngine(lang) != DrawRequest.noModel(lang))
        assertTrue(DrawRequest.TOOL_NO_ENGINE.startsWith("designer-"))
    }

    @Test fun `the engine and model labels are in English and Portuguese`() {
        for (d in listOf("values", "values-pt")) {
            val s = designerStrings(d)
            for (k in listOf("illustrateGetModel", "illustrateNoEngine", "illustrateNotReady", "askDownloadTitle", "askDownload",
                "notNow", "noRoom", "cancelDownload")) assertTrue("$d $k", s.contains("name=\"native_labs_image_$k\""))
            val n = native(d)
            for (k in listOf("typeImage", "pluginModelUsedBy", "pluginModelOff", "pluginModelNoRoom"))
                assertTrue("$d $k", n.contains("name=\"native_models_$k\""))
        }
        // The label without the model names Designer, where the download is.
        val en = designerStrings("values")
        assertTrue(en.contains("name=\"native_labs_image_illustrateGetModel\""))
        assertTrue(en.substringAfter("name=\"native_labs_image_illustrateGetModel\"").substringBefore("</string>").contains("Designer"))
    }

    @Test fun `a plugin declares its models, Boar Labs hands them to the catalog`() {
        val lab = read("labs/java/team/sopa/boar/labs/LabPlugin.kt")
        assertTrue(lab.contains("val catalogModels: List<team.sopa.boar.plugins.PluginModel> get() = emptyList()"))
        val hooks = read("labs/java/team/sopa/boar/labs/LabHooks.kt")
        assertTrue(hooks.contains("team.sopa.boar.plugins.PluginModels.declared = {"))
        val wiring = section(hooks, "team.sopa.boar.plugins.PluginModels.declared = {", "}\n")
        // Every plugin in the build, open (not a locked teaser), switched on or off.
        assertTrue(wiring.contains("LabRegistry.visible") && wiring.contains("catalogModels") && !wiring.contains("LabRegistry.active"))
        val screen = read("$designer/ImageLabScreen.kt")
        assertTrue(screen.contains("override val catalogModels = listOf(team.sopa.boar.plugins.PluginModel(ImageLab.MODEL"))
        // Same id and file as before: a model already downloaded counts.
        val model = read("$designer/ImageLab.kt")
        assertTrue(model.contains("id = \"lab-sdxs-512-q8\"") && model.contains("filename = \"labs/sdxs-512-tinySDdistilled_Q8_0.gguf\""))
        assertTrue(model.contains("sha256 = \"409ab23582ee074c6b9d5395784fc0741b0599fb9d138686c69087c71678eb6a\""))
    }

    @Test fun `the Model Catalog lists plugin models in their own section, removed ones too`() {
        val screen = read("main/java/team/sopa/boar/ui/models/ModelsScreen.kt")
        val plugin = section(screen, "// Plugin models", "item { HfCta(onBrowse) }")
        assertTrue(plugin.contains("state.pluginModels") && plugin.contains("groupBy { it.model.type }") && plugin.contains("t(type.titleKey)"))
        // A heading per type, no note under it (adam, Dec 3).
        assertTrue(!plugin.contains("pluginModelsNote"))
        // Listed whether on the phone or not: no filter on present here.
        assertTrue(!plugin.contains("present") && !plugin.contains("filter"))
        assertTrue(plugin.contains("state.pluginRows[") && plugin.contains("plugin = p"))
        val vm = read("main/java/team/sopa/boar/models/ModelsViewModel.kt")
        assertTrue(vm.contains("PluginModels.listed(") && vm.contains("PluginModels.states"))
        // A plugin model is never one of the answer models (not in the catalog the chat and Evaluation read).
        assertTrue(!read("main/java/team/sopa/boar/app/BoarServices.kt").contains("PluginModels"))
    }

    @Test fun `download and remove go through one store, from the catalog and from Designer`() {
        val vm = read("main/java/team/sopa/boar/models/ModelsViewModel.kt")
        for (f in listOf("fun download(", "fun cancelDownload(", "fun remove(")) {
            val body = section(vm, f, "\n    }\n")
            assertTrue("$f routes plugin models", body.contains("PluginModels."))
        }
        val lab = read("$designer/ImageLab.kt")
        assertTrue(lab.contains("PluginModels.download(") && lab.contains("PluginModels.remove(") && lab.contains("PluginModels.cancel(") && lab.contains("PluginModels.states"))
        // Designer no longer downloads or deletes the file by itself.
        assertTrue(!lab.contains("store.download(") && !lab.contains("AssetStore(") && !lab.contains("f.delete()"))
        val store = read("main/java/team/sopa/boar/plugins/PluginModels.kt")
        // The same checked download as every catalog model: AssetStore (sha256, storage check, resume).
        assertTrue(store.contains("AssetStore(") && store.contains(".download(asset)") && store.contains("UserErrors.downloadKey("))
        // Not tied to one screen: leaving the catalog or Designer doesn't stop it.
        assertTrue(store.contains("SupervisorJob()"))
    }

    @Test fun `Designer asks before downloading, with size, licence and progress`() {
        val screen = read("$designer/ImageLabScreen.kt")
        assertTrue(screen.contains("native.labs.image.askDownloadTitle") && screen.contains("native.labs.image.askDownload"))
        assertTrue(screen.contains("native.labs.image.notNow") && screen.contains("native.labs.image.cancelDownload") && screen.contains("native.labs.image.noRoom"))
        for (d in listOf("values", "values-pt")) {
            val ask = designerStrings(d).substringAfter("name=\"native_labs_image_askDownload\"").substringBefore("</string>")
            assertTrue("$d size", ask.contains("683 MB"))
            assertTrue("$d licence", ask.contains("RAIL++-M"))
        }
    }

    @Test fun `PluginModels downloads through PluginModelJobs, with the store's error and its cause in logcat`() {
        val store = read("main/java/team/sopa/boar/plugins/PluginModels.kt")
        val body = section(store, "fun download(context: Context, asset: CatalogAsset) {", "    /** Stops [asset]'s download")
        // The order, the second-tap guard and cancel-before-start live in PluginModelJobs (PluginModelJobsTest runs them).
        assertTrue(body.contains("jobs(app).download(") && !body.contains("CoroutineStart"))
        val failed = section(body, "onFailed = { e ->", "onCancelled = {")
        assertTrue(failed.contains("Log.w(\"BOAR\", ") && failed.contains("e.javaClass.simpleName"))
        assertTrue(failed.contains("UserErrors.downloadKey(e)") && failed.contains("UserErrors.downloadArgs(e)"))
        // Everything that can throw (the store, its catalog) runs inside the job, so a failure always ends the row.
        assertTrue(body.contains("onCancelled = {"))
        val work = body.substringAfter("onCancelled = {")
        assertTrue(work.contains("store()") && work.contains("s.download(asset)"))
    }

    @Test fun `the catalog's no-room line reads the space again when a model is removed or downloaded`() {
        val screen = read("main/java/team/sopa/boar/ui/models/ModelsScreen.kt")
        val line = section(screen, "// A plugin model that wouldn't fit", "val calculating")
        assertTrue(line.contains("remember(present, spaceKey)"))
        val plugin = section(screen, "// Plugin models", "item { HfCta(onBrowse) }")
        assertTrue(plugin.contains("spaceKey = state.onPhone"))
        val vm = read("main/java/team/sopa/boar/models/ModelsViewModel.kt")
        assertTrue(vm.contains("val onPhone: Set<String> get() = (rows + pluginRows).filterValues { it.present }.keys"))
    }

    @Test fun `a removal and a download of one model run one after the other`() {
        val store = read("main/java/team/sopa/boar/plugins/PluginModels.kt")
        val remove = section(store, "fun remove(context: Context, asset: CatalogAsset", "\n    }\n")
        assertTrue(remove.contains("jobs(app).remove(asset.id)"))
        val jobs = java.io.File("src/main/java/team/sopa/boar/engine/labs/PluginModelJobs.kt").readText()
        val r = section(jobs, "fun remove(id: String", "\n    }\n")
        assertTrue(r.contains("synchronized(jobs)") && r.contains("val previous = tails[id]") && r.contains("tails[id] = it"))
        assertTrue(r.contains("withContext(NonCancellable) { previous?.join() }"))
    }

    @Test fun `Designer shows the store's own error, never a download line of its own`() {
        val lab = read("$designer/ImageLab.kt")
        assertTrue(!lab.contains("image.downloadFailed"))
        val collector = section(lab, "PluginModels.states.collect { rows ->", "lastError = r.error")
        assertTrue(collector.contains("r.error"))
    }

    @Test fun `a retried state update starts from the same owned error line`() {
        // MutableStateFlow.update may run its transform again: the attempt must not see an earlier attempt's ownership (CodeRabbit, PR 153).
        val lab = read("$designer/ImageLab.kt")
        val collector = section(lab, "PluginModels.states.collect { rows ->", "lastError = r.error")
        val transform = section(collector, "_state.update { s ->", "owned = ownedAfter")
        assertTrue(collector.contains("val ownedBefore = owned"))
        assertTrue(transform.contains("ownedAfter = ownedBefore"))
        assertTrue(!transform.contains("owned = "))
        assertTrue(transform.contains("s.error == ownedBefore"))
    }

    @Test fun `Designer reads the download's last row when it ends, even one equal to the row before`() {
        val lab = read("$designer/ImageLab.kt")
        val download = section(lab, "    fun download() {", "\n    }\n")
        // A retry that fails the same way at once publishes a row equal to the last one, which the collector never sees.
        assertTrue(download.contains("PluginModels.awaitIdle(ImageLab.MODEL.id)") && download.contains("PluginModels.states.value[ImageLab.MODEL.id]"))
        assertTrue(download.contains("downloadPct = null") && download.contains("error = r.error"))
        assertTrue(read("main/java/team/sopa/boar/plugins/PluginModels.kt").contains("suspend fun awaitIdle(id: String)"))
    }
}
