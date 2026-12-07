plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "team.sopa.boar.engine"
    compileSdk = 36
    ndkVersion = "27.1.12297006"

    defaultConfig {
        minSdk = 26
        ndk { abiFilters += listOf("arm64-v8a") }
        externalNativeBuild {
            cmake {
                // 16 KB pages (r4to, issue #88): NDK r27 needs the flag, or every library comes out 4 KB-aligned; a
                // 16 KB-page phone can't load them, and Android 15+ warns at launch in its 4 KB compatibility mode.
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
                cppFlags += "-O3"
            }
        }
    }
    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

// The desktop runner (DesktopRunner in src/test, skipped unless BOAR_DESKTOP_QUESTIONS is set; docs/DESKTOP_RUNNER.md):
// the host build of libboar_engine.so (desktop/build.sh) is found through java.library.path. Nothing here changes the
// Android build, and without those variables the unit tests run as before.
tasks.withType<Test>().configureEach {
    System.getenv("BOAR_DESKTOP_LIB_DIR")?.let { systemProperty("java.library.path", it) }
    // RetrievalProbe (BOAR_PROBE_SETS): the search alone, old and new, over a whole-Wikipedia pack's lead vectors.
    if (System.getenv("BOAR_DESKTOP_QUESTIONS") != null || System.getenv("BOAR_PROBE_SETS") != null) {
        maxHeapSize = "6g"
        testLogging { showStandardStreams = true }
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.zstd.jni)
    // LlamaSession's JSON (org.json) is Android's stub in unit tests; the desktop runner needs a real one on the JVM.
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.android)
}
