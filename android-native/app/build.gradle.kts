import java.time.LocalDate
import java.util.Properties
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/** A Boar Labs plugin folder: src/labs/plugins/<folder>/plugin.properties (folders starting with _ are templates). */
/** [review]: under review (review=true), so its engine (jniLibs) stays out of the APK, whatever the build. */
/**
 * [unlisted]: not announced (unlisted=true): a build that leaves the lab out leaves its strings and pictures out too, so a
 * release says nothing of it. A teaser's strings stay, for its tile.
 */
/** [engines]: its executables' file names (engines=), which a release signed with the release key must carry. */
class LabPluginDir(val dir: File, val id: String, val obj: String?, val classified: String?, val order: Int, val review: Boolean,
                   val engines: List<String> = emptyList(), val unlisted: Boolean = false)

val labPlugins: List<LabPluginDir> = file("src/labs/plugins").listFiles().orEmpty()
    .filter { it.isDirectory && !it.name.startsWith("_") && it.resolve("plugin.properties").isFile }
    .map { dir ->
        val p = Properties().apply { dir.resolve("plugin.properties").reader(Charsets.UTF_8).use { load(it) } }
        val id = p.getProperty("id")?.trim() ?: error("${dir.name}/plugin.properties: no id")
        // The folder may differ from the id (plugins/designer holds id=image, adam Nov 12: the id is in users' saved
        // prefs, routes and eval requests); ids are unique, checked below.
        val obj = p.getProperty("object")?.trim()
        val classified = p.getProperty("classified")?.trim()
        // Both: a working lab kept as a teaser in normal builds, built as itself with -Pboar.labs.declassify=<id> (Oct 24).
        require(obj != null || classified != null) { "${dir.name}/plugin.properties: set object=, classified=, or both" }
        LabPluginDir(dir, id, obj, classified, p.getProperty("order")?.trim()?.toInt() ?: 100, p.getProperty("review")?.trim()?.toBoolean() ?: false,
            p.getProperty("engines")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            p.getProperty("unlisted")?.trim()?.toBoolean() ?: false)
    }
    .sortedWith(compareBy({ it.order }, { it.id }))
    .also { l -> l.groupBy { it.id }.filterValues { it.size > 1 }.keys.let { d -> require(d.isEmpty()) { "two plugin folders with the same id: $d" } } }

/**
 * The labs a release build includes (src/labs/released.txt, rc3): "id: TestClass…" lines. Every build is a release
 * build here unless all its tasks say Debug or Devtest: `assemble`, `build`, `bundle` and abbreviations like `aR` make
 * a release variant too, and once built all 18 labs into it (validator B-1). -Pboar.labs.released=true or false wins.
 */
val releasedLabs: Set<String> = file("src/labs/released.txt").takeIf { it.isFile }?.readLines().orEmpty()
    .map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.map { it.substringBefore(':').trim() }.toSet()
val releaseLabsOnly: Boolean = providers.gradleProperty("boar.labs.released").orNull?.trim()?.let { v ->
    // Only true or false (validator R-4: "1", "yes" or a typo read as false and kept every lab without a word).
    when (v.lowercase()) { "true" -> true; "false" -> false; else -> error("-Pboar.labs.released must be true or false, not \"$v\"") }
} ?: gradle.startParameter.taskNames.let { tasks ->
    // Release mode when any task builds a release variant: one naming Release (or aR), a bare assemble, build or bundle
    // (validator R-3: "assembleDebug assemble" built a release with every lab), or none naming Debug or Devtest (or aD).
    val name = { t: String -> t.substringAfterLast(':') }
    tasks.any { it.contains("Release", ignoreCase = true) || name(it) in setOf("aR", "assemble", "build", "bundle") } ||
        tasks.none { t -> t.contains("Debug", ignoreCase = true) || t.contains("Devtest", ignoreCase = true) || name(t) == "aD" }
}
/** In this build: every lab, or on a release build the listed ones and the code-free teasers. */
fun LabPluginDir.inBuild(): Boolean = !releaseLabsOnly || id in releasedLabs || obj == null

// The registry the app reads (LabRegistry.ALL), written from the plugin folders: no shared list to edit.
val labsRegistryDir = layout.buildDirectory.dir("generated/labsRegistry")
val generateLabsRegistry by tasks.registering {
    // Labs a builder brings out of classified: -Pboar.labs.declassify=dailyQuiz (comma-separated ids).
    val declassified = (providers.gradleProperty("boar.labs.declassify").orNull ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    val entries = labPlugins.mapNotNull { p ->
        // A release build: a classified lab with code that isn't listed ships as a teaser only, without its code.
        val code = p.obj?.takeIf { !releaseLabsOnly || p.id in releasedLabs }
        when {
            // A classified lab with code keeps it behind the teaser: a leak (the Labs easter egg) unlocks it (ClassifiedLab.inner).
            p.classified != null && (code == null || p.id !in declassified) -> "ClassifiedLab(\"${p.id}\", \"${p.classified}\"${if (code != null) ", $code" else ""})"
            p.inBuild() -> p.obj!!
            else -> null
        }
    }
    inputs.property("entries", entries)
    outputs.dir(labsRegistryDir)
    doLast {
        val out = labsRegistryDir.get().asFile.resolve("team/sopa/boar/labs/GeneratedLabs.kt")
        out.parentFile.mkdirs()
        out.writeText("package team.sopa.boar.labs\n\n// Generated by app/build.gradle.kts from src/labs/plugins/*/plugin.properties. Don't edit.\n" +
            "internal val GENERATED_LABS: List<LabPlugin> = listOf(\n" + entries.joinToString("") { "    $it,\n" } + ")\n")
    }
}
tasks.named("preBuild") { dependsOn(generateLabsRegistry) }

android {
    namespace = "team.sopa.boar"
    compileSdk = 36
    // The NDK's strip tool for the engine's libraries: without it they ship with their debug symbols (77 MB libllama-common).
    ndkVersion = "27.1.12297006"

    // The Supabase URL and publishable key the Expo app reads (EXPO_PUBLIC_* in the repo's .env, never committed).
    // Without them the build has no Share button, as the Expo app.
    val env = rootProject.file("../.env").takeIf { it.isFile }?.readLines().orEmpty()
        .mapNotNull { l -> l.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim().trim('"') } }.toMap()

    // FLAG: the Truffle Vault's boars as the launcher icon (src/launcherIcons: activity aliases and icons). Off by default:
    // the boars stay inside the app. On with boar.truffleLauncherIcons=true (gradle.properties or -P) or
    // BOAR_TRUFFLE_LAUNCHER_ICONS=true (the repo's .env or the environment).
    val truffleLauncherIcons = (providers.gradleProperty("boar.truffleLauncherIcons").orNull
        ?: env["BOAR_TRUFFLE_LAUNCHER_ICONS"] ?: System.getenv("BOAR_TRUFFLE_LAUNCHER_ICONS"))?.trim()?.toBoolean() ?: false
    // You read the build file: there's an EXPERIMENTAL block at the bottom of Advanced tweaks (Boar Labs, Boar Avatars),
    // shown only in builds with EXPERIMENTAL_FEATURES=true in the repo's .env (or the environment, or -Pboar.experimentalFeatures=true).
    // Without it the switches never show and both stay off. The labs' executables (each plugin's jniLibs: the image lab's
    // sd-cli from scripts/build-sd-cli.sh, about 31 MB; the bmoe and colibri engines from scripts/build-lab-engines.sh,
    // about 8 MB) ship only with it, unless boar.labs.executables=false (boar.labs.imageEngine=false, its old name).
    val experimental = (providers.gradleProperty("boar.experimentalFeatures").orNull ?: env["EXPERIMENTAL_FEATURES"] ?: System.getenv("EXPERIMENTAL_FEATURES"))?.trim()?.toBoolean() ?: false
    // A plugin's own AndroidManifest.xml (BOAR Remote: the camera, its pairing screen) is merged only where the plugin is
    // built in and Labs exist, so no other build asks for what it needs.
    for (plugin in labPlugins) if (experimental && plugin.inBuild() && plugin.dir.resolve("AndroidManifest.xml").isFile)
        androidComponents.onVariants { it.sources.manifests.addStaticManifestFile("src/labs/plugins/${plugin.dir.name}/AndroidManifest.xml") }
    val labsExecutables = experimental && ((providers.gradleProperty("boar.labs.executables").orNull ?: providers.gradleProperty("boar.labs.imageEngine").orNull)?.trim()?.toBoolean() ?: true)
    // Uncensored and adult models (HfQuery.uncensored) are hidden from Discover GGUF models unless ALLOW_UNCENSORED_MODELS=true
    // (.env, the environment, or -Pboar.allowUncensoredModels=true).
    val allowUncensored = (providers.gradleProperty("boar.allowUncensoredModels").orNull ?: env["ALLOW_UNCENSORED_MODELS"] ?: System.getenv("ALLOW_UNCENSORED_MODELS"))?.trim()?.toBoolean() ?: false
    // Settings → Advanced tweaks → Debug log only exists in builds with ALLOW_DEBUG_LOG=true in the repo's .env (or the
    // environment, or -Pboar.allowDebugLog=true). Without it there is no switch and nothing is ever logged.
    val allowDebugLog = (providers.gradleProperty("boar.allowDebugLog").orNull ?: env["ALLOW_DEBUG_LOG"] ?: System.getenv("ALLOW_DEBUG_LOG"))?.trim()?.toBoolean() ?: false
    // The menu's memory and storage bars (Settings → Advanced tweaks, off by default) exist unless ALLOW_DRAWER_STATS=false
    // in the repo's .env (or the environment, or -Pboar.allowDrawerStats=false); then they never show.
    val allowDrawerStats = (providers.gradleProperty("boar.allowDrawerStats").orNull ?: env["ALLOW_DRAWER_STATS"] ?: System.getenv("ALLOW_DRAWER_STATS"))?.trim()?.toBoolean() ?: true
    // Evaluation in the menu: for builders who run and submit evaluations. SHOW_EVAL_IN_MENU in the repo's .env (or the
    // environment, or -Pboar.showEvalInMenu); off by default, Labs builds included (Oct 15: it's a builder's tool, not a
    // menu entry). Either way the screen stays reachable from Settings → Advanced tweaks, and the USB runner (eval:device)
    // never needs it.
    val showEvalInMenu = (providers.gradleProperty("boar.showEvalInMenu").orNull ?: env["SHOW_EVAL_IN_MENU"] ?: System.getenv("SHOW_EVAL_IN_MENU"))?.trim()?.toBoolean() ?: false
    // Sharing evaluation results with BOAR's server is off unless EVAL_SHARING=true (.env, the environment, or
    // -Pboar.evalSharing=true). Off, the server's address and key aren't built in at all: no Share button, and runs and
    // their files stay on the phone. In two weeks after launch only the team shared a run (Oct 19).
    val evalSharing = (providers.gradleProperty("boar.evalSharing").orNull ?: env["EVAL_SHARING"] ?: System.getenv("EVAL_SHARING"))?.trim()?.toBoolean() ?: false
    defaultConfig {
        buildConfigField("boolean", "SHOW_EVAL_IN_MENU", "$showEvalInMenu")
        buildConfigField("boolean", "ALLOW_DEBUG_LOG", "$allowDebugLog")
        buildConfigField("boolean", "ALLOW_DRAWER_STATS", "$allowDrawerStats")
        buildConfigField("boolean", "ALLOW_UNCENSORED_MODELS", "$allowUncensored")
        // Test builds only: BOAR's release files from a local mirror over adb reverse (DownloadMirror); http, so cleartext is
        // allowed in that build alone.
        val downloadMirror = providers.gradleProperty("boar.downloadMirror").orNull?.trim().orEmpty()
        require(downloadMirror.isEmpty() || Regex("^http://(127\\.0\\.0\\.1|localhost):\\d+/?$").matches(downloadMirror)) { "boar.downloadMirror must be http://127.0.0.1:<port>" }
        buildConfigField("String", "DOWNLOAD_MIRROR", "\"$downloadMirror\"")
        manifestPlaceholders["cleartext"] = downloadMirror.isNotEmpty().toString()
        buildConfigField("boolean", "TRUFFLE_LAUNCHER_ICONS", "$truffleLauncherIcons")
        buildConfigField("boolean", "EXPERIMENTAL_FEATURES", "$experimental")
        // Lab ids to leave out of the grid (labs/LabPlugin.kt), e.g. boar.labs.hide=bigBrain,signboard.
        val labsHide = providers.gradleProperty("boar.labs.hide").orNull ?: ""
        buildConfigField("String", "LABS_HIDE", "\"${labsHide.replace("\"", "")}\"")
        buildConfigField("String", "SUPABASE_URL", "\"${if (evalSharing) env["EXPO_PUBLIC_SUPABASE_URL"] ?: "" else ""}\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"${if (evalSharing) env["EXPO_PUBLIC_SUPABASE_PUBLISHABLE_KEY"] ?: "" else ""}\"")
        // Since 2.2 the id is team.sopa.boar (the code's namespace). Up to 2.1 it was team.sopa.aoair, kept from the Expo
        // app; a 2.2 build doesn't install over those, users uninstall the old app first. The key is the same.
        applicationId = "team.sopa.boar"
        // A second install beside BOAR (its own data): -Pboar.appIdSuffix=.labs gives team.sopa.boar.labs, labelled
        // "BOAR Labs", from the same release build.
        val appIdSuffix = (findProperty("boar.appIdSuffix") as String?)?.takeIf { it.isNotBlank() }
        appIdSuffix?.let { applicationIdSuffix = it }
        // .custom: a BOAR built by the USB offline setup (scripts/usb-setup.mjs) beside an installed BOAR, labelled "BOAR" like it
        // (adam, Dec 21): its own id keeps it apart.
        manifestPlaceholders["appLabel"] = when (appIdSuffix) { null -> "@string/app_name"; ".custom" -> "@string/app_name"; else -> "BOAR Labs" }
        minSdk = 26
        targetSdk = 36
        // 2.0.0-rc2 was 5; the X6's Mesh test build used 6. rc3 is 7, 2.0.0 is 8, 2.1.0 is 9. 2.2.0, the .boar cutover
        // (team.sopa.boar, installed beside 2.1), is 10. 2.3.0 is 11, 2.3.1 is 12, 2.3.2 is 13.
        versionCode = 13
        // The release name comes from the build (-Pboar.versionName=2.2.0 for a release), the commit and date from git, so
        // About always says exactly which code this APK is. Without it, git names the build from the last release tag:
        // 2.2.0 exactly at v2.2.0, 2.2.0-14-ga85125c 14 commits after it, so a build from source never claims to be a
        // release it isn't (adam, Dec 10); 2.3.0-dev with no git or no tags (a source zip, a shallow clone). A pre-release tag counts too (v2.3.0-rc1 gives
        // 2.3.0-rc1-5-g1a2b3c4).
        val describe = runCatching {
            providers.exec { commandLine("git", "describe", "--tags", "--match", "v[0-9]*", "--abbrev=7"); isIgnoreExitValue = true }
                .standardOutput.asText.get().trim()
        }.getOrNull().orEmpty()
        versionName = (findProperty("boar.versionName") as String?)?.takeIf { it.isNotBlank() }
            ?: describe.removePrefix("v").takeIf { Regex("\\d+\\.\\d+\\.\\d+(-[A-Za-z][0-9A-Za-z.]*)?(-\\d+-g[0-9a-f]+)?").matches(it) }
            ?: "2.3.0-dev"
        val gitSha = runCatching { providers.exec { commandLine("git", "rev-parse", "--short=8", "HEAD"); isIgnoreExitValue = true }.standardOutput.asText.get().trim() }.getOrNull().orEmpty()
        val gitDirty = runCatching { providers.exec { commandLine("git", "status", "--porcelain", "--untracked-files=no", "--ignore-submodules=all"); isIgnoreExitValue = true }.standardOutput.asText.get().isNotBlank() }.getOrDefault(false)
        buildConfigField("String", "GIT_SHA", "\"${gitSha}${if (gitDirty) "+" else ""}\"")
        buildConfigField("String", "BUILD_DATE", "\"${LocalDate.now()}\"")
        ndk { abiFilters += listOf("arm64-v8a") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // The Expo app's upload key, named in ~/.gradle/gradle.properties (never in the repo), as plugins/withReleaseSigning.js
    // reads it. Without it the release is debug-signed, which can't install over a store or release build of BOAR.
    val storeFile = providers.gradleProperty("BOAR_UPLOAD_STORE_FILE").orNull
    signingConfigs {
        if (storeFile != null) create("release") {
            this.storeFile = file(storeFile)
            storePassword = providers.gradleProperty("BOAR_UPLOAD_STORE_PASSWORD").get()
            keyAlias = providers.gradleProperty("BOAR_UPLOAD_KEY_ALIAS").get()
            keyPassword = providers.gradleProperty("BOAR_UPLOAD_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        debug {
            // Development builds install beside the current BOAR, never over it.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // Its own name on the phone, so it isn't a second "BOAR" beside the app (adam, Dec 8).
            manifestPlaceholders["appLabel"] = "BOAR Debug"
        }
        // A throwaway install for the on-device tests that wipe data (first-run setup, Purge All Data), so they never
        // touch the debug app someone is using.
        create("devtest") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".devtest"
            versionNameSuffix = "-devtest"
            manifestPlaceholders["appLabel"] = "BOAR Devtest"
            matchingFallbacks += listOf("debug")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    // Instrumented tests run against the throwaway devtest install (./gradlew :app:assembleDevtestAndroidTest).
    testBuildType = "devtest"
    // The release APK is named after its version: boar-2.0.0.apk (t9 1725); a test build's name carries its own
    // -Pboar.versionName (boar-2.0.0-rc3-dev-allNN.apk).
    @Suppress("DEPRECATION")
    applicationVariants.all {
        val variant = this
        if (variant.buildType.name == "release") outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName = "boar-${variant.versionName}.apk"
        }
    }
    packaging { jniLibs { useLegacyPackaging = true } }
    if (truffleLauncherIcons) {
        // Merged over main for every build type: the launcher entry moves to the aliases.
        for (type in listOf("debug", "release", "devtest")) sourceSets[type].manifest.srcFile("src/launcherIcons/AndroidManifest.xml")
        sourceSets["main"].res.srcDir("src/launcherIcons/res")
    }
    // Boar Labs: the framework (src/labs/java, res) and every plugin folder under src/labs/plugins, found here, so a
    // plugin is one folder and nothing else (docs/PLUGINS.md). A plugin's jniLibs (gitignored executables named lib*.so,
    // e.g. sd-cli or bmoe-cli, installed runnable in nativeLibraryDir) ship only in experimental builds, and never for a
    // lab under review (Oct 24): Play Protect blocks an APK whose executables it doesn't trust, so only the ones in use go.
    sourceSets["main"].java.srcDir("src/labs/java")
    sourceSets["main"].res.srcDir("src/labs/res")
    sourceSets["main"].java.srcDir(labsRegistryDir)
    for (plugin in labPlugins) {
        // A lab left out of this build leaves its code out too (validator B-3); its strings stay for a teaser's tile.
        if (plugin.inBuild()) sourceSets["main"].java.srcDir(plugin.dir.resolve("java"))
        if (plugin.inBuild() || !plugin.unlisted) sourceSets["main"].res.srcDir(plugin.dir.resolve("res"))
        // A release build packs only the listed labs' executables (released.txt).
        if (labsExecutables && !plugin.review && plugin.inBuild()) sourceSets["main"].jniLibs.srcDir(plugin.dir.resolve("jniLibs"))
    }
    // A release signed with the release key carries every released lab's engine (adam, Dec 21): 2.3.0 shipped without
    // Designer's, because the engines are gitignored and a checkout without them builds without a word. A build from
    // source without the key still builds without them (AGENTS.md, "Boar Labs engines"); scripts/check-release-apk.sh
    // checks the APK too. -Pboar.labs.allowMissingEngines=true builds a signed one without them on purpose.
    val allowMissingEngines = providers.gradleProperty("boar.labs.allowMissingEngines").orNull?.trim()?.toBoolean() ?: false
    val missingEngines = if (storeFile != null && labsExecutables && !allowMissingEngines)
        labPlugins.filter { plugin -> plugin.id in releasedLabs && !plugin.review && plugin.inBuild() }
            .flatMap { plugin -> plugin.engines.filter { !plugin.dir.resolve("jniLibs/arm64-v8a/$it").isFile }.map { "${plugin.id} (${plugin.dir.name}): $it" } }
    else emptyList()
    tasks.matching { it.name == "preReleaseBuild" }.configureEach {
        doFirst {
            if (missingEngines.isNotEmpty()) throw GradleException("This release is signed with the release key but a released lab's " +
                "engine isn't in the checkout: ${missingEngines.joinToString()}. Copy or build it (AGENTS.md, \"Boar Labs engines\"), " +
                "or pass -Pboar.labs.allowMissingEngines=true to build without it on purpose.")
        }
    }
}

kotlin { jvmToolchain(17) }

// Data the Expo app ships in the repo's assets/, copied at build time so it stays in one place: the Portuguese name
// lexicon (assets/lexicon/pt-en.json) and the 300 built-in articles (assets/corpus/corpus.json), searchable before any
// download. Not corpus-standard.json or corpus-full.json: the Essential package is a knowledge pack setup downloads
// (wiki-essential-en-5500c-r2 in the catalog), and those two files stay in the repo only for the engine's tests. Sync, not Copy:
// a file dropped from the list also leaves a build folder that copied it before.
val sharedAssets = layout.buildDirectory.dir("generated/sharedAssets")
val copySharedAssets by tasks.registering(Sync::class) {
    from(rootProject.file("../assets")) {
        include("lexicon/pt-en.json", "corpus/corpus.json")
    }
    into(sharedAssets)
}
android.sourceSets["main"].assets.srcDir(sharedAssets)
tasks.named("preBuild") { dependsOn(copySharedAssets) }

dependencies {
    implementation(project(":engine"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // PDF text for document import (Apache-2.0).
    implementation(libs.pdfbox.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    // BOAR Remote's QR scanner, only where that plugin is built in.
    if (labPlugins.any { it.id == "remote" && it.inBuild() }) {
        implementation(libs.camera.camera2)
        implementation(libs.camera.lifecycle)
        implementation(libs.camera.view)
        implementation(libs.zxing.core)
    }
    // On-device checks (the PIN, its Keystore key, the sealed database, the PIN screens), run with adb am instrument.
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    "devtestImplementation"(libs.compose.ui.test.manifest)
}
