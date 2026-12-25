package com.nuvio.app.foldable

import com.nuvio.app.features.mdblist.MdbListTracker
import com.nuvio.app.features.simkl.SimklAuthRepository
import com.nuvio.app.features.tmdb.TmdbConfig
import com.nuvio.app.features.tracking.TrackingProviderId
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

/** Whether a tracking provider can connect in this build at all (MDBList also takes the user's own key). */
internal fun TrackingProviderId.canConnectInThisBuild(): Boolean = when (this) {
    TrackingProviderId.TRAKT -> BuiltInIntegration.Trakt.isConfigured()
    TrackingProviderId.SIMKL -> BuiltInIntegration.Simkl.isConfigured()
    TrackingProviderId.MDBLIST -> true
}
