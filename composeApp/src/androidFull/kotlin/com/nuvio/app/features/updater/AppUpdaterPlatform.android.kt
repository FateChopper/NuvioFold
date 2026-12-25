package com.nuvio.app.features.updater

actual object AppUpdaterPlatform {
    actual val isSupported: Boolean = true
    actual val isDebugBuild: Boolean
        get() = AndroidAppUpdaterPlatform.isDebugBuild()
    actual val appId: String
        get() = AndroidAppUpdaterPlatform.appId()
    actual val canInstallUnattended: Boolean = FoldAutoUpdate.isSupported

    actual fun getSupportedAbis(): List<String> = AndroidAppUpdaterPlatform.getSupportedAbis()

    actual fun getIgnoredTag(): String? = AndroidAppUpdaterPlatform.getIgnoredTag()

    actual fun setIgnoredTag(tag: String?) {
        AndroidAppUpdaterPlatform.setIgnoredTag(tag)
    }

    actual fun getUpdateChannel(): String? = AndroidAppUpdaterPlatform.getUpdateChannel()

    actual fun setUpdateChannel(channel: String) {
        AndroidAppUpdaterPlatform.setUpdateChannel(channel)
    }

    actual fun getAutoInstall(): Boolean = AndroidAppUpdaterPlatform.getAutoInstall()

    actual fun setAutoInstall(enabled: Boolean) {
        AndroidAppUpdaterPlatform.setAutoInstall(enabled)
    }

    actual fun installsItself(update: AppUpdate): Boolean = AndroidAppUpdaterPlatform.installsItself(update)

    actual fun deleteDownloadedApk(path: String) {
        AndroidAppUpdaterPlatform.deleteDownloadedApk(path)
    }

    actual suspend fun downloadApk(
        update: AppUpdate,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): Result<String> = AndroidAppUpdaterPlatform.downloadApk(update, onProgress)

    actual fun canRequestPackageInstalls(): Boolean = AndroidAppUpdaterPlatform.canRequestPackageInstalls()

    actual fun openUnknownSourcesSettings() {
        AndroidAppUpdaterPlatform.openUnknownSourcesSettings()
    }

    actual fun installDownloadedApk(path: String): Result<Unit> = AndroidAppUpdaterPlatform.installDownloadedApk(path)
}
