package com.nuvio.app.features.themestore

import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.foldable.FoldProfileStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The theme each profile has picked in the theme store, on this device. */
internal object SkinRepository {
    private const val BaseKey = "fold_skin"

    /** Not per profile: the first-launch page shows once on a device. */
    private const val AskedKey = "fold_skin_asked"

    private val _asksFirst = MutableStateFlow(false)

    /** Whether the first-launch page is still to be answered. */
    val asksFirst: StateFlow<Boolean> = _asksFirst.asStateFlow()

    private val _choice = MutableStateFlow(Skins.decode(null))
    val choice: StateFlow<SkinChoice> = _choice.asStateFlow()

    fun load(profileId: Int = ProfileRepository.activeProfileId) {
        _choice.value = Skins.decode(FoldProfileStorage.load(ProfileScopedKey.of(BaseKey, profileId)))
        _asksFirst.value = _choice.value.skin == Skins.Nuvio && FoldProfileStorage.load(AskedKey) == null
    }

    fun apply(choice: SkinChoice) {
        _choice.value = choice
        FoldProfileStorage.save(ProfileScopedKey.of(BaseKey), Skins.encode(choice).takeIf { choice.skin != Skins.Nuvio })
    }

    fun pickFirst(choice: SkinChoice) {
        apply(choice)
        FoldProfileStorage.save(AskedKey, "1")
        _asksFirst.value = false
    }

    fun clearLocalState() {
        _choice.value = Skins.decode(null)
    }
}
