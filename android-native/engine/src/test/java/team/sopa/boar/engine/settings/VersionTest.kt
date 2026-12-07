package team.sopa.boar.engine.settings

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.2.0, the .boar cutover (adam, Dec 7): versionCode 10, next after 2.1.0's 9. The new app id (team.sopa.boar) installs
 * beside 2.1, but a code above every published release keeps a stray old APK from installing over it.
 */
class VersionTest {
    @Test fun `the build is 2_2_0, versionCode 10`() {
        val gradle = java.io.File("../app/build.gradle.kts").readText()
        assertTrue(gradle.contains("        versionCode = 10\n"))
        assertTrue(gradle.contains("?.takeIf { it.isNotBlank() } ?: \"2.2.0\""))
        val agents = java.io.File("../../AGENTS.md").readText()
        assertTrue(agents.contains("Without `-Pboar.versionName` the version is `2.2.0`") && agents.contains("2.2.0 has 10"))
        assertTrue(agents.contains("boar-2.2.0.apk") && !agents.contains("boar-2.1.0.apk"))
        val releasing = java.io.File("../../docs/RELEASING.md").readText()
        assertTrue(releasing.contains("2.2.0 is 10") && releasing.contains("(`boar-2.2.0.apk`)"))
    }
}
