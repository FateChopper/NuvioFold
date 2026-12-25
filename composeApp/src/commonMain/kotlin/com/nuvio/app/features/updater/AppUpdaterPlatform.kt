package com.nuvio.app.features.updater

expect object AppUpdaterPlatform {
    val isSupported: Boolean
    val isDebugBuild: Boolean
    val appId: String

    /** Whether this system lets the app replace itself without asking each time. */
    val canInstallUnattended: Boolean

    fun getSupportedAbis(): List<String>

    fun getIgnoredTag(): String?

    fun setIgnoredTag(tag: String?)

    fun getUpdateChannel(): String?

    fun setUpdateChannel(channel: String)

    fun getAutoInstall(): Boolean

    fun setAutoInstall(enabled: Boolean)

    /** True when [update] will be installed in the background, with nothing for the user to do. */
    fun installsItself(update: AppUpdate): Boolean

    fun deleteDownloadedApk(path: String)

    suspend fun downloadApk(
        update: AppUpdate,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): Result<String>

    fun canRequestPackageInstalls(): Boolean

    fun openUnknownSourcesSettings()

    fun installDownloadedApk(path: String): Result<Unit>
}
