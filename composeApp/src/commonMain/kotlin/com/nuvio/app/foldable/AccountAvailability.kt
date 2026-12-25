package com.nuvio.app.foldable

import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.auth.isAnonymous
import com.nuvio.app.core.network.ServerConfiguration
import com.nuvio.app.core.network.SupabaseConfig

/** Whether this build ships the official Nuvio account backend (blank in open-source builds). */
internal val officialAccountsConfigured: Boolean
    get() = SupabaseConfig.URL.isNotBlank() && SupabaseConfig.ANON_KEY.isNotBlank()

/** Whether this server can take an email sign-in: a self-hosted server, or the official one when configured. */
internal fun ServerConfiguration.supportsAccountSignIn(): Boolean =
    backendUrl.isNotBlank() && publishableKey.isNotBlank()

/**
 * Whether a guest with no profiles skips "Who's watching?" and gets a default local profile. Only when [server] cannot
 * take a sign-in (open-source builds); with an account server, such as Alpha's public config, the profile gate is unchanged.
 */
internal fun guestSkipsProfileGate(authState: AuthState, server: ServerConfiguration): Boolean =
    authState.isAnonymous && !server.supportsAccountSignIn()
