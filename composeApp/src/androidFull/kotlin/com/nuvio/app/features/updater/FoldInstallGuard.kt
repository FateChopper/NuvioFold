// SPDX-License-Identifier: GPL-3.0-only
package com.nuvio.app.features.updater

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import java.io.File
import java.security.MessageDigest

@Suppress("DEPRECATION")
internal object FoldInstallGuard {
    /** Each app only ever accepts updates to itself, signed with its own key. */
    private val knownSigners = mapOf(
        "com.nuviomax.mobile" to "f129753d7a2977443360fcb6a76fac868b4339c83ba390926feb89b1248afd1c",
    )

    fun unmetered(context: Context): Boolean = try {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.getNetworkCapabilities(manager.activeNetwork)
        !manager.isActiveNetworkMetered &&
            network?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true &&
            network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    } catch (_: SecurityException) {
        false
    }

    private fun PackageInfo.signer(): String {
        val list = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
        val cert = requireNotNull(list?.singleOrNull()) { "Cannot verify the APK signer." }
        return MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).toHex()
    }

    private fun PackageInfo.code() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    fun verify(context: Context, apk: File, update: AppUpdate, signers: Map<String, String> = knownSigners) {
        require(update.sha256 == null || sha256(apk) == update.sha256) { "Update checksum mismatch." }
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val current = pm.getPackageInfo(context.packageName, flags)
        val incoming = requireNotNull(pm.getPackageArchiveInfo(apk.absolutePath, flags)) { "Invalid APK." }
        val signer = requireNotNull(signers[current.packageName]) { "Wrong app." }
        require(incoming.packageName == current.packageName) { "Wrong app." }
        val newer = update.versionCode?.let { it == incoming.code() }
            ?: VersionUtils.isRemoteNewer(update.tag, current.versionName.orEmpty())
        require(newer && incoming.versionName == update.tag && incoming.code() > current.code()) {
            "Update version mismatch."
        }
        require((requireNotNull(incoming.applicationInfo).flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0)
        require(current.signer() == signer && incoming.signer() == signer) { "Unexpected APK signer." }
    }
}
