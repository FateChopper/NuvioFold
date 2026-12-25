package com.nuvio.app.core.build

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** O4: the baseline profile generator drives Alpha's debug app id, not upstream's com.nuviodebug.com or our old id. */
class BaselineProfileTargetTest {
    private fun repoFile(path: String) = listOf(File("../$path"), File(path)).first { it.isFile }

    @Test
    fun `baseline profile generator targets Alpha's debug package`() {
        val generator = repoFile("baselineprofile/src/main/kotlin/com/nuvio/baselineprofile/BaselineProfileGenerator.kt").readText()
        val app = repoFile("androidApp/build.gradle.kts").readText()

        assertTrue("TARGET_PACKAGE = \"com.nuviomax.mobile.debug\"" in generator)
        assertTrue("variant.applicationId.set(\"com.nuviomax.mobile.debug\")" in app)
    }
}
