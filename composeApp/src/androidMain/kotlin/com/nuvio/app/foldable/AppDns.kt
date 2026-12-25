package com.nuvio.app.foldable

import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** How long a lookup over HTTPS may take to connect, and in all, before the system is asked instead. */
internal val DohConnectTimeout = 2.seconds
internal val DohCallTimeout = 3.seconds

/** How long the resolver is skipped after it could not be reached: a blocked one costs one wait, not one per host. */
internal val DohBackOff = 60.seconds

/**
 * Looks up with the [SecureDns] resolver [choice] names, or with [system] while it is [SecureDns.Off]. A name the
 * resolver cannot answer (it is down, blocked, or the name is only known on the local network) falls back to [system].
 * After the resolver could not be reached, names go straight to [system] for [DohBackOff]. Nothing is logged.
 */
internal class SecureDnsLookup(
    private val choice: () -> SecureDns,
    private val resolverFor: (SecureDns) -> Dns,
    private val system: Dns = Dns.SYSTEM,
    private val time: TimeSource = TimeSource.Monotonic,
) : Dns {
    @Volatile
    private var resolverBackAt: TimeMark? = null

    override fun lookup(hostname: String): List<InetAddress> {
        val secure = choice()
        if (secure == SecureDns.Off || resolverBackAt?.hasPassedNow() == false) return system.lookup(hostname)
        return try {
            resolverFor(secure).lookup(hostname)
        } catch (e: UnknownHostException) {
            if (e.cause is IOException) resolverBackAt = time.markNow() + DohBackOff
            system.lookup(hostname)
        }
    }
}

/** [SecureDnsLookup] following the choice in Settings › Advanced › Network. */
internal fun appDns(resolverFor: (SecureDns) -> Dns = DohResolvers::get, system: Dns = Dns.SYSTEM): Dns =
    SecureDnsLookup(choice = { SecureDnsSettings.state.value }, resolverFor = resolverFor, system = system)

/** The DNS of the app's own OkHttp clients: the system's, or the resolver chosen in Settings › Advanced › Network. */
internal val AppDns: Dns = appDns()

/** The client resolvers use, with short timeouts so a provider that drops packets is given up on quickly. */
internal fun dohClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(DohConnectTimeout)
    .readTimeout(DohCallTimeout)
    .callTimeout(DohCallTimeout)
    .build()

/** One DNS-over-HTTPS resolver per provider, made on first use. Each reaches its endpoint through fixed addresses. */
internal object DohResolvers {
    private val client by lazy { dohClient() }
    private val resolvers = SecureDns.entries.filter { it != SecureDns.Off }.associateWith { lazy { build(it) } }

    fun get(choice: SecureDns): Dns = resolvers.getValue(choice).value

    private fun build(choice: SecureDns): Dns {
        val (url, bootstrap) = when (choice) {
            SecureDns.Cloudflare -> "https://cloudflare-dns.com/dns-query" to
                listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001")
            SecureDns.Google -> "https://dns.google/dns-query" to
                listOf("8.8.8.8", "8.8.4.4", "2001:4860:4860::8888", "2001:4860:4860::8844")
            SecureDns.Quad9 -> "https://dns.quad9.net/dns-query" to
                listOf("9.9.9.9", "149.112.112.112", "2620:fe::fe", "2620:fe::9")
            SecureDns.Off -> error("Off has no resolver")
        }
        return dnsOverHttps(client, url.toHttpUrl(), bootstrap.map(InetAddress::getByName))
    }
}

/**
 * A resolver at [url], reached through [bootstrap] addresses when given. Every name is sent to it: a name that only
 * the local network knows comes back unknown, so [SecureDnsLookup] asks the system. (Sorting names out first would
 * need OkHttp's public suffix list, which is not always loaded.)
 */
internal fun dnsOverHttps(client: OkHttpClient, url: HttpUrl, bootstrap: List<InetAddress>? = null): Dns =
    DnsOverHttps.Builder()
        .client(client)
        .url(url)
        .bootstrapDnsHosts(bootstrap)
        .resolvePrivateAddresses(true)
        .build()
