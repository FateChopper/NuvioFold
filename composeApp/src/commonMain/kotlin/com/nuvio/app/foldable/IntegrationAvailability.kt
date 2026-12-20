package com.nuvio.app.foldable

import com.nuvio.app.features.mdblist.MdbListTracker
import com.nuvio.app.features.simkl.SimklAuthRepository
import com.nuvio.app.features.tmdb.TmdbConfig
import com.nuvio.app.features.trakt.TraktAuthRepository

/** Integrations that rely on an app key built into official builds (blank in open-source builds). */
internal enum class BuiltInIntegration { Trakt, Simkl, MdbListAccount, TmdbKey }

/** Whether this build ships the integration's app key. */
internal fun BuiltInIntegration.isConfigured(): Boolean = when (this) {
    BuiltInIntegration.Trakt -> TraktAuthRepository.hasRequiredCredentials()
    BuiltInIntegration.Simkl -> SimklAuthRepository.hasRequiredCredentials()
    BuiltInIntegration.MdbListAccount -> MdbListTracker.auth.hasRequiredCredentials()
    BuiltInIntegration.TmdbKey -> TmdbConfig.API_KEY.isNotBlank()
}
