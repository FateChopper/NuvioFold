package com.nuvio.app.foldable

import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.SupabaseConfig

/** Whether this build ships the official Nuvio account backend (blank in open-source builds). */
internal val officialAccountsConfigured: Boolean
    get() = SupabaseConfig.URL.isNotBlank() && SupabaseConfig.ANON_KEY.isNotBlank()

/** Whether this server can take an email sign-in: a self-hosted server, or the official one when configured. */
internal fun ServerConfiguration.supportsAccountSignIn(): Boolean =
    backendUrl.isNotBlank() && publishableKey.isNotBlank()
