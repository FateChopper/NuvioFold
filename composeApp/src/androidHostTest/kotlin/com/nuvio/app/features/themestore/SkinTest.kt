package com.nuvio.app.features.themestore

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.nuvio.app.core.storage.AccountDefaultsWipeKeys
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.foldable.FoldProfileStorage
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkinContrastTest {
    @Test
    fun `text and buttons can be read in every version of every theme`() {
        val weak = Skins.all.flatMap { skin ->
            skin.palettes.flatMap { palette ->
                val pages = listOf("background" to palette.background, "far background" to palette.backgroundEnd, "surface" to palette.surface, "card" to palette.card)
                val inks = listOf("ink" to palette.ink, "soft ink" to palette.inkSoft)
                val pairs = pages.flatMap { page -> inks.map { ink -> "${ink.first} on ${page.first}" to contrast(ink.second, page.second) } } +
                    ("button text" to contrast(palette.onAccent, palette.accent))
                pairs.filter { it.second < 4.5f }.map { "${skin.name} ${palette.name}: ${it.first} is ${it.second}:1" }
            }
        }
        assertEquals(emptyList(), weak)
    }

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }
}

class SkinsTest {
    @Test
    fun `every choice is read back as it was stored`() = Skins.all.forEach { skin ->
        (skin.palettes.ifEmpty { listOf(null) }).forEach { palette ->
            val choice = SkinChoice(skin, palette)
            assertEquals(choice, Skins.decode(Skins.encode(choice)))
        }
    }

    @Test
    fun `an unknown theme is Nuvio and an unknown version is the first`() {
        assertEquals(Skins.Nuvio, Skins.decode(null).skin)
        assertEquals(Skins.Nuvio, Skins.decode("gone/Blue").skin)
        assertEquals(Skins.Plaza.palettes.first(), Skins.decode("plaza/Gone").palette)
        assertEquals(Skins.Plaza.palettes.first(), Skins.decode("plaza").palette)
    }

    @Test
    fun `no two themes share an id, a Home or a way to navigate`() {
        listOf<(Skin) -> Any>(Skin::id, Skin::name, Skin::home, Skin::navigation).forEach { part ->
            assertEquals(Skins.all.size, Skins.all.map(part).toSet().size)
        }
    }

    @Test
    fun `a light theme has a dark version for title pages`() = Skins.all.flatMap { skin -> skin.palettes.map { SkinChoice(skin, it) } }.forEach {
        assertEquals(false, assertNotNull(it.dark().palette).light)
        assertEquals(it.skin, it.dark().skin)
    }
}

class SkinTileGroupsTest {
    private val film = MetaPreview(id = "a", type = "movie", name = "A", releaseInfo = "2024", genres = listOf("Drama", "Crime", "War"))
    private val section = HomeCatalogSection("k", "Films", "", "Addon", CatalogTarget.Addon("url", "movie", "c"), listOf(film))
    private val started = ContinueWatchingItem(
        parentMetaId = "s", parentMetaType = "series", videoId = "s:1:2", title = "S", subtitle = "S1 E2", imageUrl = "still", poster = "poster",
        resumePositionMs = 1, durationMs = 2, progressFraction = 0.5f,
    )

    @Test
    fun `what to resume comes first, and empty rows are left out`() {
        val state = SkinHomeState(
            resume = listOf(started),
            shelves = listOf(SkinFolders("empty", Collection("c", "Empty")), SkinTitles("k", section, listOf(film), opensAll = true)),
            onShelf = {},
        )
        val groups = state.tileGroups("Resume", "Next", "All")
        assertEquals(listOf("Resume", "Films"), groups.map { it.title })
        assertEquals("poster", groups[0].tiles.single().art, "the show's art, not a still that can give the episode away")
        assertEquals(0.5f, groups[0].tiles.single().progress)
        assertEquals(listOf("A", "All"), groups[1].tiles.map { it.title })
        assertEquals("2024  ·  Drama, Crime", groups[1].tiles.first().detail)
        assertTrue(groups[1].tiles.last().opensAll)
    }

    @Test
    fun `a catalog shown whole has no tile for the rest`() {
        val state = SkinHomeState(shelves = listOf(SkinTitles("k", section, listOf(film), opensAll = false)), onShelf = {})
        assertEquals(listOf("A"), state.tileGroups("", "", "All").single().tiles.map { it.title })
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SkinRepositoryTest {
    private val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("nuvio_fold_profile", 0)

    @BeforeTest
    fun initialize() = FoldProfileStorage.initialize(RuntimeEnvironment.getApplication())

    @AfterTest
    fun clear() {
        preferences.edit().clear().commit()
        SkinRepository.clearLocalState()
    }

    @Test
    fun `each profile wears its own theme`() {
        val mine = ProfileRepository.activeProfileId
        val black = SkinChoice(Skins.Handheld, Skins.Handheld.palettes.last())
        SkinRepository.apply(black)
        SkinRepository.load(mine + 1)
        assertEquals(Skins.Nuvio, SkinRepository.choice.value.skin)
        SkinRepository.load(mine)
        assertEquals(black, SkinRepository.choice.value)
    }

    @Test
    fun `the first launch asks once on a device, whoever answers`() {
        SkinRepository.load()
        assertTrue(SkinRepository.asksFirst.value)
        SkinRepository.pickFirst(Skins.decode(null))
        SkinRepository.load(ProfileRepository.activeProfileId + 1)
        assertEquals(false, SkinRepository.asksFirst.value)
        assertTrue(preferences.all.keys.all { it in AccountDefaultsWipeKeys.keys(1) })
    }

    @Test
    fun `Nuvio stores nothing, and signing out wipes the rest`() {
        SkinRepository.apply(Skins.decode("plaza"))
        val key = preferences.all.keys.single()
        assertTrue(key in AccountDefaultsWipeKeys.keys(ProfileRepository.activeProfileId), "$key is not wiped on iOS")
        SkinRepository.apply(Skins.decode(null))
        assertNull(preferences.all[key])
    }
}
