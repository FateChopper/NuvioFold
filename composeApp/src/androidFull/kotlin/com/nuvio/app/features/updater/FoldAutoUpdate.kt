// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.updater

import android.app.ActivityManager
import android.app.PendingIntent
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nuvio.app.features.downloads.AndroidDownloadScheduler
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.player.ExternalPlayback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

private const val TAG = "FoldAutoUpdate"

/**
 * Installs updates without a prompt. Android 12 and later let an app replace itself once the user has allowed it
 * to install apps. Installing ends the process, so it only happens while the app is out of use.
 */
internal object FoldAutoUpdate {
    val isSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private const val PERIODIC_WORK = "fold-update-periodic"
    private const val LEAVING_WORK = "fold-update-leaving"
    private var started = false

    fun start(context: Context) {
        if (!isSupported || started) return
        started = true
        val workManager = WorkManager.getInstance(context)
        val onWifi = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<FoldUpdateWorker>(12, TimeUnit.HOURS).setConstraints(onWifi).build(),
        )
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                workManager.cancelUniqueWork(LEAVING_WORK)
            }

            // The delay keeps a quick trip to another app from ending in a restart.
            override fun onStop(owner: LifecycleOwner) {
                workManager.enqueueUniqueWork(
                    LEAVING_WORK,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<FoldUpdateWorker>()
                        .setInitialDelay(5, TimeUnit.MINUTES)
                        .setConstraints(onWifi)
                        .build(),
                )
            }
        })
    }

    /** On screen (picture-in-picture included), in a watch party, playing in the background or in another app, or saving a download. */
    fun isAppInUse(context: Context): Boolean {
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return true
        if (PartyRepository.state.value.party != null) return true
        if (ExternalPlayback.isOpen) return true
        // Deprecated for looking at other apps. It still lists the caller's own services.
        @Suppress("DEPRECATION")
        val services = context.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
        if (services.any { it.foreground }) return true
        return Build.VERSION.SDK_INT >= 34 && context.getSystemService(JobScheduler::class.java)
            .forNamespace(AndroidDownloadScheduler.JOB_NAMESPACE).allPendingJobs.isNotEmpty()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    internal fun sessionParams(context: Context, size: Long) =
        PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(size)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }

    @RequiresApi(Build.VERSION_CODES.S)
    fun install(context: Context, apk: File, tag: String) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val id = installer.createSession(sessionParams(context, apk.length()))
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                // Copying takes a moment: the user may have come back.
                if (isAppInUse(context)) {
                    session.abandon()
                    return
                }
                val result = Intent(context, FoldInstallResultReceiver::class.java)
                    .putExtra(FoldInstallResultReceiver.RELEASE_TAG, tag)
                // The installer adds the status to this intent, so it has to be mutable.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
            }
        } catch (error: Exception) {
            runCatching { installer.abandonSession(id) }
            throw error
        }
    }
}

class FoldUpdateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = lock.withLock {
        val context = applicationContext
        // Work can start the process without the main activity.
        AndroidAppUpdaterPlatform.initialize(context)
        val update = AppUpdaterRepository.getLatestChannelUpdate(UpdatePreferences.shared.channel.value)
            .getOrElse { return if (it is NoChannelReleaseException) Result.success() else tryLater() }
        if (!update.isNewer()) {
            AndroidAppUpdaterPlatform.updatesDirectory().deleteRecursively()
            return Result.success()
        }
        if (!AndroidAppUpdaterPlatform.installsItself(update)) return Result.success()
        val download = AndroidAppUpdaterPlatform.downloadApk(update) { _, _ -> }.onFailure {
            Log.w(TAG, "Could not download ${update.tag}", it)
            // The same build would only be fetched and refused again.
            if (it is IllegalArgumentException) AndroidAppUpdaterPlatform.requireUserFor(update.tag)
        }
        // The user can turn automatic installs off during the download.
        if (!AndroidAppUpdaterPlatform.installsItself(update)) return Result.success()
        val apk = download.getOrElse { return tryLater() }
        if (FoldAutoUpdate.isAppInUse(context)) return tryLater()
        try {
            withContext(Dispatchers.IO) { FoldAutoUpdate.install(context, File(apk), update.tag) }
            Result.success()
        } catch (error: Exception) {
            Log.w(TAG, "Could not install ${update.tag}", error)
            tryLater()
        }
    }

    private fun tryLater(): Result = if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()

    private companion object {
        const val MAX_RETRIES = 5
        val lock = Mutex()
    }
}

/** Only hears about installs that did not go through: a finished one replaces the app. */
class FoldInstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_SUCCESS) return
        Log.w(TAG, "Unattended install ended with $status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        runCatching { context.packageManager.packageInstaller.abandonSession(session) }
        AndroidAppUpdaterPlatform.initialize(context)
        intent.getStringExtra(RELEASE_TAG)?.let(AndroidAppUpdaterPlatform::requireUserFor)
    }

    companion object {
        const val RELEASE_TAG = "release_tag"
    }
}
