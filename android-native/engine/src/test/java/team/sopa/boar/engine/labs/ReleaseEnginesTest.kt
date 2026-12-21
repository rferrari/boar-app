package team.sopa.boar.engine.labs

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.3.0 shipped without Designer's drawing engine: the engines are gitignored and a build without them leaves them out
 * without a word (adam, Dec 21: "make sure the image engine is always published with the release APK"). A release signed
 * with the release key now stops when a released lab's engine (engines= in its plugin.properties) isn't in the checkout.
 */
class ReleaseEnginesTest {
    private val gradle = java.io.File("../app/build.gradle.kts").readText()

    @Test fun `a plugin folder's engines are read from plugin properties`() {
        assertTrue(gradle.contains("p.getProperty(\"engines\")"))
        val designer = java.io.File("../app/src/labs/plugins/designer/plugin.properties").readText()
        assertTrue(designer.contains("engines=libsdcli.so,libsdcli_i8mm.so"))
    }

    @Test fun `a release signed with the release key stops without a released lab's engine`() {
        assertTrue(gradle.contains("name == \"preReleaseBuild\""))
        val check = gradle.substringAfter("name == \"preReleaseBuild\"").substringBefore("\n    }\n")
        assertTrue(gradle.contains("storeFile != null && labsExecutables && !allowMissingEngines") && gradle.contains("plugin.id in releasedLabs") && gradle.contains("plugin.engines.filter"))
        assertTrue(check.contains("if (missingEngines.isNotEmpty()) throw GradleException("))
        // The way out is named, for a release that leaves the engines out on purpose.
        assertTrue(gradle.contains("boar.labs.allowMissingEngines"))
    }
}
