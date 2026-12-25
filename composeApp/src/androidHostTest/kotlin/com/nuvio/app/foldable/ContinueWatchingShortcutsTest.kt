package com.nuvio.app.foldable

import android.app.Application
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.settings.AppIconOption
import com.nuvio.app.features.settings.AppIconPlatform
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContinueWatchingShortcutsTest {
    private val context = RuntimeEnvironment.getApplication()

    @Before
    fun initialize() = LauncherShortcuts.initialize(context)

    @After
    fun clear() {
        ContinueWatchingShortcuts.clear()
        awaitShortcuts { it.isEmpty() }
    }

    @Test
    fun `the first three titles of the row open their details`() {
        ContinueWatchingShortcuts.update(
            ProfileRepository.activeProfileId,
            listOf(
                item("tt1", "series", "Hinge of Dawn", episode = 4),
                item("tt1", "series", "Hinge of Dawn", episode = 5),
                item("tt2", "movie", "Paper Harbor"),
                item("", "movie", "Local file"),
                item("tt3", "series", "The Quiet Crease"),
                item("tt4", "movie", "Glass Orchard"),
            ),
        )

        val shortcuts = awaitShortcuts { it.size == ContinueWatchingShortcuts.Limit }.sortedBy { it.rank }
        assertEquals(listOf("Hinge of Dawn", "Paper Harbor", "The Quiet Crease"), shortcuts.map { it.shortLabel.toString() })
        val intent = shortcuts[1].intent
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("nuvio://meta?type=movie&id=tt2", intent.dataString)
        assertEquals(context.packageName, intent.component?.packageName)
    }

    @Test
    fun `a change to the row replaces the shortcuts`() {
        ContinueWatchingShortcuts.update(ProfileRepository.activeProfileId, listOf(item("tt1", "series", "Hinge of Dawn")))
        awaitShortcuts { it.size == 1 }

        ContinueWatchingShortcuts.update(ProfileRepository.activeProfileId, listOf(item("tt2", "movie", "Paper Harbor")))

        assertEquals(listOf("Paper Harbor"), awaitShortcuts { it.singleOrNull()?.id == "cw:movie:tt2" }.map { it.shortLabel })
    }

    @Test
    fun `a row computed for another profile is not published`() {
        ContinueWatchingShortcuts.update(ProfileRepository.activeProfileId, listOf(item("tt1", "series", "Hinge of Dawn")))
        awaitShortcuts { it.size == 1 }

        ContinueWatchingShortcuts.update(ProfileRepository.activeProfileId + 1, listOf(item("tt2", "movie", "Paper Harbor")))
        ContinueWatchingShortcuts.update(ProfileRepository.activeProfileId, listOf(item("tt1", "series", "Hinge of Dawn")))

        assertEquals(listOf("cw:series:tt1"), awaitShortcuts { true }.map { it.id })
    }

    @Test
    fun `a title without a name is left out and the rest are published`() {
        ContinueWatchingShortcuts.update(
            ProfileRepository.activeProfileId,
            listOf(item("tt1", "series", ""), item("tt2", "movie", "Paper Harbor")),
        )

        assertEquals(listOf("cw:movie:tt2"), awaitShortcuts { it.isNotEmpty() }.map { it.id })
    }

    @Test
    fun `after an app icon change the shortcuts open through the new launcher activity`() {
        AppIconPlatform.initialize(context)
        ContinueWatchingShortcuts.update(ProfileRepository.activeProfileId, listOf(item("tt1", "series", "Hinge of Dawn")))
        val original = awaitShortcuts { it.size == 1 }.single().activity

        try {
            assertTrue(runBlocking { AppIconPlatform.activateIcon(AppIconOption.COPPER.platformName) })
            val copper = AppIconPlatform.currentLauncherComponent(context)
            assertTrue(copper != original)

            val shortcut = awaitShortcuts { it.singleOrNull()?.activity == copper }.single()
            assertEquals(copper, shortcut.activity)
            assertEquals(copper, shortcut.intent.component)
        } finally {
            runBlocking { AppIconPlatform.activateIcon(AppIconOption.ORIGINAL.platformName) }
        }
    }

    @Test
    fun `clearing removes every shortcut`() {
        ContinueWatchingShortcuts.update(ProfileRepository.activeProfileId, listOf(item("tt1", "series", "Hinge of Dawn")))
        awaitShortcuts { it.size == 1 }

        ContinueWatchingShortcuts.clear()

        assertTrue(awaitShortcuts { it.isEmpty() }.isEmpty())
    }

    /** The published shortcuts once [done] holds, or after 5 s; the system is called off the test thread. */
    private fun awaitShortcuts(done: (List<ShortcutInfoCompat>) -> Boolean): List<ShortcutInfoCompat> {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (true) {
            val shortcuts = ShortcutManagerCompat.getDynamicShortcuts(context)
            if (done(shortcuts) || System.nanoTime() > deadline) return shortcuts
            Thread.sleep(20)
        }
    }

    private fun item(id: String, type: String, title: String, episode: Int? = null) = ContinueWatchingItem(
        parentMetaId = id, parentMetaType = type, videoId = "$id:$episode", title = title, subtitle = "",
        imageUrl = null, episodeNumber = episode, resumePositionMs = 0L, durationMs = 0L, progressFraction = 0f,
    )
}
