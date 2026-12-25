package com.nuvio.app.foldable.glass

import kotlin.test.Test
import kotlin.test.assertEquals

/** One test per cap clause of [resolveFoldGlassTier] (standing brief 8). */
class FoldGlassTierTest {
    private fun resolve(
        requested: FoldGlassTier = FoldGlassTier.Liquid,
        preference: FoldGlassPreference = FoldGlassPreference.Liquid,
        sdkInt: Int = 34,
        hasBackdrop: Boolean = true,
        reducedTransparency: Boolean = false,
        powerSave: Boolean = false,
        liveSlotFree: Boolean = true,
    ) = resolveFoldGlassTier(requested, preference, sdkInt, hasBackdrop, reducedTransparency, powerSave, liveSlotFree)

    @Test
    fun `sdk 30 is Tinted`() = assertEquals(FoldGlassTier.Tinted, resolve(sdkInt = 30))

    @Test
    fun `sdk 31 is at most Frosted`() = assertEquals(FoldGlassTier.Frosted, resolve(sdkInt = 31))

    @Test
    fun `sdk 32 is at most Frosted`() = assertEquals(FoldGlassTier.Frosted, resolve(sdkInt = 32))

    @Test
    fun `sdk 33 is Liquid`() = assertEquals(FoldGlassTier.Liquid, resolve(sdkInt = 33))

    @Test
    fun `preference Solid is Solid`() = assertEquals(FoldGlassTier.Solid, resolve(preference = FoldGlassPreference.Solid))

    @Test
    fun `preference Frosted caps Liquid`() = assertEquals(FoldGlassTier.Frosted, resolve(preference = FoldGlassPreference.Frosted))

    @Test
    fun `reduced transparency is Solid`() = assertEquals(FoldGlassTier.Solid, resolve(reducedTransparency = true))

    @Test
    fun `power save is Tinted`() = assertEquals(FoldGlassTier.Tinted, resolve(powerSave = true))

    @Test
    fun `no backdrop is Tinted`() = assertEquals(FoldGlassTier.Tinted, resolve(hasBackdrop = false))

    @Test
    fun `no live slot is Tinted`() = assertEquals(FoldGlassTier.Tinted, resolve(liveSlotFree = false))

    @Test
    fun `a request below the caps is kept`() {
        assertEquals(FoldGlassTier.Tinted, resolve(requested = FoldGlassTier.Tinted, sdkInt = 32))
        assertEquals(FoldGlassTier.Frosted, resolve(requested = FoldGlassTier.Frosted))
        assertEquals(FoldGlassTier.Solid, resolve(requested = FoldGlassTier.Solid, powerSave = true))
    }

    @Test
    fun `the lowest cap wins when several apply`() {
        assertEquals(FoldGlassTier.Solid, resolve(sdkInt = 30, reducedTransparency = true))
        assertEquals(FoldGlassTier.Tinted, resolve(preference = FoldGlassPreference.Frosted, powerSave = true))
    }

    @Test
    fun `unknown or garbled preference keys read as Liquid`() {
        assertEquals(FoldGlassPreference.Liquid, decodeFoldGlassPreference(null))
        assertEquals(FoldGlassPreference.Liquid, decodeFoldGlassPreference("{\"glass\":\"chrome\"}"))
        assertEquals(FoldGlassPreference.Liquid, decodeFoldGlassPreference("not json{"))
        assertEquals(FoldGlassPreference.Frosted, decodeFoldGlassPreference("{\"glass\":\"frosted\"}"))
    }
}
