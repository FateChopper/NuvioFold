package com.nuvio.app.features.collection.builtin

import android.app.Application
import android.content.Context
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionMobileSettingsStorage
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.collection.CollectionStorage
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.HomeCatalogSettingsStorage
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The built-in collections lie over the person's own without ever being saved, until one is changed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BuiltInCollectionLayerTest {
    private val builtIns = buildBuiltInCollections(emptyList(), hasTmdbKey = true, BuiltInLabels("Movies", "Series", { "$it" }) { it.key }, BuiltInMoment("2026-12-24"))
    private val weekend = Collection("c1", "Weekend")

    @BeforeTest
    fun start() {
        val context = RuntimeEnvironment.getApplication()
        listOf("nuvio_collections", "nuvio_collection_mobile_settings", "nuvio_home_catalog_settings").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
        CollectionStorage.initialize(context)
        CollectionMobileSettingsStorage.initialize(context)
        HomeCatalogSettingsStorage.initialize(context)
        reset()
        CollectionRepository.setCollections(listOf(weekend))
        CollectionRepository.setBuiltIns(builtIns)
    }

    @AfterTest
    fun reset() {
        CollectionRepository.setBuiltIns(BuiltInCollections())
        CollectionRepository.clearLocalState()
        HomeCatalogSettingsRepository.clearLocalState()
    }

    private fun shown() = CollectionRepository.collections.value.map { it.id }
    private fun own() = CollectionRepository.ownCollections.value.map { it.id }

    @Test
    fun `built-in collections are shown but never saved or exported`() {
        assertEquals(listOf("c1") + builtIns.collections.map { it.id }, shown())
        assertEquals(listOf("c1"), own())
        assertFalse("nuvio-builtin" in CollectionRepository.exportToJson())
        assertFalse("nuvio-builtin" in CollectionStorage.loadPayload().orEmpty())
    }

    @Test
    fun `the first change makes it the person's own and removing that restores it`() {
        val genres = CollectionRepository.getCollection("nuvio-builtin-genres")!!
        val changed = genres.copy(folders = genres.folders.reversed().drop(1))
        CollectionRepository.updateCollection(changed)

        assertEquals(listOf("c1", genres.id), own())
        assertEquals(1, shown().count { it == genres.id })
        assertEquals(changed.folders.map { it.id }, CollectionRepository.getCollection(genres.id)!!.folders.map { it.id })
        assertTrue(genres.id in CollectionStorage.loadPayload().orEmpty())

        CollectionRepository.removeCollection(genres.id)
        assertEquals(genres, CollectionRepository.getCollection(genres.id))
        assertEquals(listOf("c1"), own())
    }

    @Test
    fun `a hidden built-in collection stays hidden and in place`() {
        val home = HomeCatalogSettingsRepository
        home.syncCollections(CollectionRepository.collections.value)
        val key = "collection_nuvio-builtin-moods"
        val order = home.uiState.value.items.map { it.key }
        home.setEnabled(key, false)
        home.syncCollections(CollectionRepository.collections.value)

        assertEquals(order, home.uiState.value.items.map { it.key })
        assertFalse(home.uiState.value.items.first { it.key == key }.enabled)
    }
}
