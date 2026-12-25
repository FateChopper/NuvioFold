package com.nuvio.app.core.storage

/**
 * The account's keys in a key-by-key store (iOS NSUserDefaults), removed one by one at sign-out. Android wipes whole
 * preference files instead. Kept in common code so a host test can check that every per-profile key the app writes
 * is on this list.
 */
internal object AccountDefaultsWipeKeys {
    val plainKeys = listOf(
        "fold_skin_asked",
        "profile_payload",
        "avatar_catalog_payload",
        "anonymous_user_id",
        "member_access_payload",
    )
    val profilePinCachePrefixes = listOf(
        "profile_pin_cache_",
        "profile_biometric_unlock_",
    )
    val profileIndexedPrefixes = listOf(
        "installed_manifest_urls_",
        "plugins_state_",
        "library_payload_",
        "watched_payload_",
        "watch_progress_payload_",
    )
    val profileScopedBaseKeys = listOf(
        "episode_shuffle",
        "fold_moments",
        "catalog_settings_payload",
        "discover_catalog_key",
        "continue_watching_preferences_payload",
        "poster_card_style_payload",
        "episode_release_notifications_payload",
        "episode_release_notification_scheduled_ids",
        "calendar_payload",
        "calendar_view_mode",
        "selected_theme",
        "amoled_enabled",
        "show_loading_overlay",
        "preferred_audio_language",
        "secondary_preferred_audio_language",
        "preferred_subtitle_language",
        "secondary_preferred_subtitle_language",
        "subtitle_text_color",
        "subtitle_outline_enabled",
        "subtitle_font_size_sp",
        "subtitle_bottom_offset",
        "stream_reuse_last_link_enabled",
        "stream_reuse_last_link_cache_hours",
        "stream_badge_rules",
        "show_file_size_badges",
        "stream_badge_placement",
        "debrid_stream_badge_rules",
        "p2p_enabled",
        "enable_upload",
        "hide_torrent_stats",
        "mdblist_enabled",
        "mdblist_api_key",
        "mdblist_use_imdb",
        "mdblist_use_tmdb",
        "mdblist_use_tomatoes",
        "mdblist_use_metacritic",
        "mdblist_use_trakt",
        "mdblist_use_letterboxd",
        "mdblist_use_audience",
        "mdblist_use_mal",
        "trakt_auth_payload",
        "simkl_auth_metadata",
        "simkl_sync_snapshot",
        "trakt_library_payload",
        "trakt_settings_payload",
        "library_display_settings_payload",
        "pending_watch_progress_source",
        "collection_mobile_settings_payload",
        "collections_payload",
        "folder_snapshot",
        "night_mode_schedule",
        "fold_up_next_hides",
        "fold_addon_timeouts",
        "fold_live_tv",
        "fold_friends_token",
        "fold_discord_webhook",
        "fold_skin",
    )

    /** Every key the sign-out wipe removes, for profiles 1..[maxProfiles]. */
    fun keys(maxProfiles: Int): List<String> = buildList {
        addAll(plainKeys)
        (1..maxProfiles).forEach { profileId ->
            profileIndexedPrefixes.forEach { prefix -> add("$prefix$profileId") }
            profilePinCachePrefixes.forEach { prefix -> add("$prefix$profileId") }
            profileScopedBaseKeys.forEach { baseKey -> add("${baseKey}_$profileId") }
        }
    }
}
