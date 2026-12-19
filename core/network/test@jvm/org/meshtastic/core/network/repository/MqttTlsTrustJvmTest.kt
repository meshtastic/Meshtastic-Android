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

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.TrustManagerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class MqttTlsTrustJvmTest {

    private class Issued(val cert: X509Certificate, val keys: KeyPair)

    private fun issue(subject: String, issuer: Issued?, ca: Boolean): Issued {
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val signer = issuer?.keys ?: keys
        val issuerName = X500Name(issuer?.cert?.subjectX500Principal?.name ?: "CN=$subject")
        val now = System.currentTimeMillis()
        val builder =
            JcaX509v3CertificateBuilder(
                issuerName,
                BigInteger.valueOf(now),
                Date(now - 60_000),
                Date(now + 3_600_000),
                X500Name("CN=$subject"),
                keys.public,
            )
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(ca))
        val holder = builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(signer.private))
        return Issued(JcaX509CertificateConverter().getCertificate(holder), keys)
    }

    private fun storeOf(vararg certs: X509Certificate): KeyStore = KeyStore.getInstance("PKCS12").apply {
        load(null)
        certs.forEachIndexed { i, c -> setCertificateEntry("c$i", c) }
    }

    private val systemCa = issue("system-ca", null, ca = true)
    private val osCa = issue("os-private-ca", null, ca = true)
    private val unknownCa = issue("unknown-ca", null, ca = true)

    private fun leaf(ca: Issued) = issue("broker.example", ca, ca = false).cert

    private fun accepts(manager: javax.net.ssl.X509TrustManager, cert: X509Certificate): Boolean = runCatching {
        manager.checkServerTrusted(arrayOf(cert), "ECDHE_ECDSA")
    }
        .isSuccess

    @Test
    fun `cert from a CA only in the OS set is accepted`() {
        val manager = mqttTrustManager({ listOf(osCa.cert) }, base = storeOf(systemCa.cert))
        assertNotNull(manager)
        assertEquals(true, accepts(manager, leaf(osCa)))
    }

    @Test
    fun `cert from a CA in cacerts is still accepted alongside OS roots`() {
        val manager = mqttTrustManager({ listOf(osCa.cert) }, base = storeOf(systemCa.cert))
        assertNotNull(manager)
        assertEquals(true, accepts(manager, leaf(systemCa)))
    }

    @Test
    fun `cert from an unknown CA is rejected`() {
        val manager = mqttTrustManager({ listOf(osCa.cert) }, base = storeOf(systemCa.cert))
        assertNotNull(manager)
        assertFailsWith<CertificateException> { manager.checkServerTrusted(arrayOf(leaf(unknownCa)), "ECDHE_ECDSA") }
    }

    @Test
    fun `OS load failure falls back to cacerts only`() {
        val manager = mqttTrustManager({ error("keychain locked") }, base = storeOf(systemCa.cert))
        assertNotNull(manager)
        assertEquals(true, accepts(manager, leaf(systemCa)))
        assertEquals(false, accepts(manager, leaf(osCa)))
    }

    @Test
    fun `PEM bundle yields every cert from the first existing path`() {
        fun pem(c: X509Certificate) = "-----BEGIN CERTIFICATE-----\n" +
            java.util.Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(c.encoded) +
            "\n-----END CERTIFICATE-----\n"
        val bundle = java.io.File.createTempFile("bundle", ".pem").apply { deleteOnExit() }
        bundle.writeText(pem(systemCa.cert) + pem(osCa.cert))
        val certs = pemBundleCerts(listOf("/nonexistent/ca.pem", bundle.path))
        assertEquals(listOf(systemCa.cert, osCa.cert), certs)
        assertEquals(emptyList(), pemBundleCerts(listOf("/nonexistent/ca.pem")))
    }

    @Test
    fun `key entries in an OS store are not trust anchors`() {
        val identity = issue("user-identity", null, ca = true)
        val store =
            KeyStore.getInstance("PKCS12").apply {
                load(null)
                setKeyEntry("identity", identity.keys.private, charArrayOf(), arrayOf(identity.cert))
                setCertificateEntry("root", osCa.cert)
            }
        val collected = trustedCerts(store)
        assertEquals(listOf(osCa.cert), collected)
        val manager = mqttTrustManager({ collected }, base = storeOf(systemCa.cert))
        assertNotNull(manager)
        assertEquals(false, accepts(manager, leaf(identity)))
        assertEquals(true, accepts(manager, leaf(osCa)))
    }

    @Test
    fun `merged trust keeps every JVM default issuer`() {
        val default =
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                .apply { init(null as KeyStore?) }
                .trustManagers
                .filterIsInstance<javax.net.ssl.X509TrustManager>()
                .first()
        val manager = mqttTrustManager({ listOf(osCa.cert) })
        assertNotNull(manager)
        val merged = manager.acceptedIssuers.toSet()
        assertEquals(true, merged.containsAll(default.acceptedIssuers.toList()))
        assertEquals(true, osCa.cert in merged)
    }

    @Test
    fun `the default base is the JVM cacerts`() {
        val manager = mqttTrustManager({ listOf(osCa.cert) })
        assertNotNull(manager)
        assertEquals(true, accepts(manager, leaf(osCa)))
        assertEquals(false, accepts(manager, leaf(unknownCa)))
    }
}
