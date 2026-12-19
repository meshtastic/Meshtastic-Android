/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.meshtastic.core.network.repository

import co.touchlab.kermit.Logger
import io.ktor.network.tls.TLSConfigBuilder
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

private val linuxBundles =
    listOf(
        "/etc/ssl/certs/ca-certificates.crt",
        "/etc/pki/tls/certs/ca-bundle.crt",
        "/etc/ssl/ca-bundle.pem",
        "/etc/pki/ca-trust/extracted/pem/tls-ca-bundle.pem",
        "/etc/ssl/cert.pem",
    )

private val trustManager: X509TrustManager? by lazy {
    mqttTrustManager(osRoots = { osRootCertificates(System.getProperty("os.name").orEmpty()) })
}

/** Desktop MQTT trusts the JVM `cacerts` plus the operating system's root store, as Android does for MQTT alone. */
actual fun mqttTlsConfig(): (TLSConfigBuilder.() -> Unit)? {
    val manager = trustManager ?: return null
    return { this.trustManager = manager }
}

/**
 * `cacerts` plus [osRoots] in one trust manager. If [osRoots] throws, the result trusts `cacerts` only; it never widens
 * to accept-all. [base] defaults to the JVM `cacerts`. [mqttTlsConfig] computes this once per process.
 */
internal fun mqttTrustManager(osRoots: () -> Collection<X509Certificate>, base: KeyStore? = null): X509TrustManager? =
    runCatching {
        val baseManager = managerFor(base)
        val extra = runCatching {
            osRoots()
        }
            .onFailure { Logger.w(throwable = it) { "Could not load OS root certificates; MQTT trusts cacerts only" } }
            .getOrDefault(emptyList())
        if (extra.isEmpty()) {
            baseManager
        } else {
            val merged = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
            (baseManager.acceptedIssuers.asList() + extra).forEachIndexed { i, cert ->
                merged.setCertificateEntry("mqtt-$i", cert)
            }
            managerFor(merged)
        }
    }
        .onFailure { Logger.w(throwable = it) { "Could not build the MQTT trust manager; using platform trust" } }
        .getOrNull()

private fun managerFor(store: KeyStore?): X509TrustManager =
    TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(store) }
        .trustManagers
        .filterIsInstance<X509TrustManager>()
        .first()

private fun osRootCertificates(osName: String): List<X509Certificate> = when {
    osName.startsWith("Mac", ignoreCase = true) ->
        keystoreCerts("KeychainStore-ROOT") + keystoreCerts("KeychainStore")

    osName.startsWith("Windows", ignoreCase = true) -> keystoreCerts("Windows-ROOT")

    else -> pemBundleCerts(linuxBundles)
}

internal fun keystoreCerts(type: String): List<X509Certificate> = runCatching {
    val store = KeyStore.getInstance(type).apply { load(null, null) }
    trustedCerts(store)
}
    .onFailure { Logger.w(throwable = it) { "OS trust store $type unavailable" } }
    .getOrDefault(emptyList())

/** Only trusted-cert entries: a key entry's certificate is the user's own identity, not a trust anchor. */
internal fun trustedCerts(store: KeyStore): List<X509Certificate> = store
    .aliases()
    .toList()
    .filter { store.isCertificateEntry(it) }
    .mapNotNull { store.getCertificate(it) as? X509Certificate }

internal fun pemBundleCerts(paths: List<String>): List<X509Certificate> {
    val file = paths.map(::File).firstOrNull { it.isFile } ?: return emptyList()
    return file
        .inputStream()
        .use { CertificateFactory.getInstance("X.509").generateCertificates(it) }
        .filterIsInstance<X509Certificate>()
}
