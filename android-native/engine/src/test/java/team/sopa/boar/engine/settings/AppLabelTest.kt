package team.sopa.boar.engine.settings

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A second BOAR on the phone says which one it is (adam, Dec 8): the debug build installs beside the BOAR app, and two
 * icons both named "BOAR" left nobody sure which to open. Debug is "BOAR Debug", devtest "BOAR Devtest", a Labs build
 * "BOAR Labs"; the release keeps the app's name.
 */
class AppLabelTest {
    private val gradle = java.io.File("../app/build.gradle.kts").readText()

    private fun block(name: String): String {
        val marker = "        $name {\n"
        assertTrue("no $name block in app/build.gradle.kts", gradle.contains(marker))
        return gradle.substringAfter(marker).substringBefore("\n        }\n")
    }

    @Test fun `the debug build is named BOAR Debug`() {
        assertTrue(block("debug").contains("manifestPlaceholders[\"appLabel\"] = \"BOAR Debug\""))
    }

    @Test fun `the devtest build is named BOAR Devtest`() {
        assertTrue(block("create(\"devtest\")").contains("manifestPlaceholders[\"appLabel\"] = \"BOAR Devtest\""))
    }

    @Test fun `the release keeps the app name, a Labs build is BOAR Labs`() {
        assertTrue(gradle.contains("manifestPlaceholders[\"appLabel\"] = if (appIdSuffix != null) \"BOAR Labs\" else \"@string/app_name\""))
        assertTrue(!block("release").contains("appLabel"))
        val manifest = java.io.File("../app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:label=\"\${appLabel}\""))
    }
}
