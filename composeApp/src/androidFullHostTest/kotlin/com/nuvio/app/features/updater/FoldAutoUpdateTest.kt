// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.updater

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.features.player.ExternalPlayback
import io.mockk.coEvery
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FoldAutoUpdateTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val update = AppUpdate(
        tag = "1.2.0-alpha.8.r26",
        title = "Round 26",
        notes = "",
        releaseUrl = null,
        assetName = "NuvioMax-round-26.apk",
        assetUrl = "https://github.com/FateChopper/NuvioMax/releases/download/1.2.0-alpha.8.r26/NuvioMax-round-26.apk",
        assetSizeBytes = 3,
        versionCode = AppVersionConfig.VERSION_CODE + 1L,
        sha256 = "0".repeat(64),
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @BeforeTest
    fun initialize() {
        context.getSharedPreferences("nuvio_updater", Context.MODE_PRIVATE).edit().clear().commit()
        context.applicationInfo.flags = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
        AndroidAppUpdaterPlatform.initialize(context)
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
        scope.cancel()
    }

    @Test
    fun automaticUpdatesNeedTheSwitchAndPermission() {
        assertTrue(AppUpdaterPlatform.installsItself(update))

        AppUpdaterPlatform.setAutoInstall(false)
        assertFalse(AppUpdaterPlatform.installsItself(update))

        AppUpdaterPlatform.setAutoInstall(true)
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
        assertFalse(AppUpdaterPlatform.installsItself(update))
    }

    @Test
    @Config(sdk = [30])
    fun olderAndroidAlwaysAsks() = assertFalse(AppUpdaterPlatform.installsItself(update))

    @Test
    fun bannerOnlyAppearsWhenTheUserHasSomethingToDo() {
        val controller = controller { Result.success(update) }
        controller.checkForUpdates(force = false, showNoUpdateFeedback = false)
        assertFalse(controller.uiState.value.showDialog)

        controller.checkForUpdates(force = true, showNoUpdateFeedback = false)
        assertTrue(controller.uiState.value.showDialog)

        controller.dismissDialog()
        AppUpdaterPlatform.setAutoInstall(false)
        controller.checkForUpdates(force = false, showNoUpdateFeedback = false)
        assertTrue(controller.uiState.value.showDialog)
    }

    @Test
    fun websiteBuildsCompareByCodeNotName() {
        assertTrue(update.copy(tag = "0.0.1").isNewer())
        assertFalse(update.copy(tag = "999.0.0", versionCode = AppVersionConfig.VERSION_CODE.toLong()).isNewer())
    }

    @Test
    fun refusedInstallFallsBackToTheBannerForThatVersionOnly() {
        val refused = Intent()
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(FoldInstallResultReceiver.RELEASE_TAG, update.tag)
        FoldInstallResultReceiver().onReceive(context, refused)

        assertFalse(AppUpdaterPlatform.installsItself(update))
        assertTrue(AppUpdaterPlatform.installsItself(update.copy(tag = "1.2.0-alpha.8.r27")))
    }

    @Test
    fun installsWithoutAskingWhileOutOfUse() {
        val apk = File(context.cacheDir, "update.apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val installer = context.packageManager.packageInstaller
        assertFalse(FoldAutoUpdate.isAppInUse(context))

        FoldAutoUpdate.install(context, apk, update.tag)

        assertEquals(context.packageName, installer.allSessions.single().appPackageName)
        assertEquals(
            PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED,
            ReflectionHelpers.getField<Int>(FoldAutoUpdate.sessionParams(context, 3), "requireUserAction"),
        )
    }

    @Test
    fun backgroundPlaybackHoldsTheInstallBack() {
        val apk = File(context.cacheDir, "update.apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val playing = ActivityManager.RunningServiceInfo().apply { foreground = true }
        shadowOf(context.getSystemService(ActivityManager::class.java)).setServices(listOf(playing))
        assertTrue(FoldAutoUpdate.isAppInUse(context))

        FoldAutoUpdate.install(context, apk, update.tag)

        assertTrue(context.packageManager.packageInstaller.allSessions.isEmpty())
    }

    @Test
    fun aFilmInAnotherPlayerHoldsTheInstallBack() {
        ExternalPlayback.begin()
        assertTrue(FoldAutoUpdate.isAppInUse(context))
        ExternalPlayback.end()
        assertFalse(FoldAutoUpdate.isAppInUse(context))
    }

    @Test
    fun aRefusedBuildIsDownloadedOnce() {
        work(download = { Result.failure(IOException("Offline")) })
        assertTrue(AppUpdaterPlatform.installsItself(update), "a lost connection is tried again")

        var downloads = 0
        repeat(2) {
            val result = work(download = { downloads++; Result.failure(IllegalArgumentException("Update checksum mismatch.")) })
            assertEquals(ListenableWorker.Result.success(), result)
        }
        assertEquals(1, downloads)
        assertFalse(AppUpdaterPlatform.installsItself(update))
    }

    @Test
    fun turningAutomaticInstallsOffDuringTheDownloadCounts() {
        val apk = File(context.cacheDir, "update.apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        fun installs() = context.packageManager.packageInstaller.allSessions.size

        work(download = { AppUpdaterPlatform.setAutoInstall(false); Result.success(apk.path) })
        assertEquals(0, installs())

        AppUpdaterPlatform.setAutoInstall(true)
        work(download = { Result.success(apk.path) })
        assertEquals(1, installs())
    }

    /** One run of the worker, with [update] on offer. */
    private fun work(download: () -> Result<String>): ListenableWorker.Result = runBlocking {
        mockkObject(AppUpdaterRepository, AndroidAppUpdaterPlatform)
        coEvery { AppUpdaterRepository.getLatestChannelUpdate(any()) } returns Result.success(update)
        coEvery { AndroidAppUpdaterPlatform.downloadApk(any(), any()) } answers { download() }
        TestListenableWorkerBuilder<FoldUpdateWorker>(context).build().doWork()
    }

    @Test
    fun guardChecksChecksumAppVersionAndSigner() {
        val apk = File(context.cacheDir, "NuvioMax-round-26.apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val own = byteArrayOf(1)
        val good = update.copy(sha256 = sha256(apk.readBytes()))
        val signers = mapOf(context.packageName to sha256(own))
        fun packageInfo(code: Long, signer: ByteArray, app: String = context.packageName) = PackageInfo().apply {
            packageName = app
            versionName = good.tag
            longVersionCode = code
            applicationInfo = ApplicationInfo().apply { packageName = app }
            signingInfo = Shadow.newInstanceOf(SigningInfo::class.java).also {
                Shadow.extract<ShadowSigningInfo>(it).setSignatures(arrayOf(Signature(signer)))
            }
        }
        fun check(candidate: AppUpdate, incoming: PackageInfo): String? {
            shadowOf(context.packageManager).setPackageArchiveInfo(apk.absolutePath, incoming)
            return runCatching { FoldInstallGuard.verify(context, apk, candidate, signers) }.exceptionOrNull()?.message
        }
        val code = requireNotNull(good.versionCode)
        shadowOf(context.packageManager).installPackage(packageInfo(code - 1, own))

        assertNull(check(good, packageInfo(code, own)))
        assertEquals("Update checksum mismatch.", check(update, packageInfo(code, own)))
        assertEquals("Wrong app.", check(good, packageInfo(code, own, app = "com.nuviomax.tv")))
        assertEquals("Update version mismatch.", check(good, packageInfo(code + 1, own)))
        assertEquals("Update version mismatch.", check(good.copy(versionCode = code - 1), packageInfo(code - 1, own)))
        assertEquals("Unexpected APK signer.", check(good, packageInfo(code, byteArrayOf(2))))
    }

    /** The website drops a build when it publishes the next, so a stale link has to lead to the new one. */
    @Test
    fun failedDownloadLooksForANewerBuild() {
        AppUpdaterPlatform.setAutoInstall(false)
        val next = update.copy(tag = "1.2.0-alpha.8.r27", assetUrl = "https://example.com/r27.apk")
        val results = ArrayDeque(listOf(update.copy(assetUrl = "https://example.com/r26.apk"), next))
        val controller = controller { Result.success(results.removeFirst()) }
        controller.checkForUpdates(force = true, showNoUpdateFeedback = false)

        controller.downloadUpdate()

        // Both links are refused before any request, which stands in for a failed download.
        val deadline = System.currentTimeMillis() + 5_000
        while (controller.uiState.value.isDownloading && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals("1.2.0-alpha.8.r27", controller.uiState.value.update?.tag)
        assertNotNull(controller.uiState.value.errorMessage)
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun controller(fetch: suspend (UpdateChannel) -> Result<AppUpdate>) =
        AppUpdaterController(scope, UpdatePreferences("1.2.0-alpha.8.r25"), fetch, isEnabled = true)
}
