package com.nuvio.app.core.build

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * O2: a display-size (density) change must not recreate the player. MainActivity and every launcher-icon activity keep
 * Alpha's configChanges and add `density`.
 */
class ReleaseManifestTest {
    private fun repoFile(path: String) = listOf(File("../$path"), File(path)).first { it.isFile }

    @Test
    fun `MainActivity and all icon activities handle density with Alpha's other flags kept`() {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = factory.newDocumentBuilder().parse(repoFile("androidApp/src/main/AndroidManifest.xml"))
        val activities = doc.getElementsByTagName("activity").let { list -> (0 until list.length).map { list.item(it) as Element } } +
            doc.getElementsByTagName("activity-alias").let { list -> (0 until list.length).map { list.item(it) as Element } }
        fun Element.attr(name: String) = getAttributeNS(ANDROID_NS, name)
        val handling = activities.filter {
            it.attr("name") == "com.nuvio.app.MainActivity" || it.attr("name").startsWith("com.nuvio.app.launcher.AppIcon")
        }

        assertEquals(8, handling.size, "MainActivity + 7 icon activities")
        handling.forEach { activity ->
            val flags = activity.attr("configChanges").split('|').toSet()
            assertTrue(flags.containsAll(AlphaFlags + "density"), "${activity.attr("name")}: $flags")
        }
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        val AlphaFlags = setOf("screenSize", "smallestScreenSize", "screenLayout", "orientation")
    }
}
