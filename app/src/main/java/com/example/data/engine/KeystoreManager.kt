package com.example.data.engine

import com.example.data.model.KeystoreIdentity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Generates and inspects real PKCS12 release keystores entirely in memory.
 * Passwords are accepted as CharArray and wiped immediately after keystore operations.
 */
class KeystoreManager {

    private val displayDateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun generatePkcs12Keystore(
        alias: String,
        storePassword: CharArray,
        keyPassword: CharArray,
        commonName: String,
        organization: String,
        countryCode: String,
        validityYears: Int
    ): KeystoreIdentity {
        val cleanAlias = alias.trim().ifEmpty { throw IllegalArgumentException("Key alias is required.") }
        if (storePassword.size < 6) throw IllegalArgumentException("Store password must be at least 6 characters.")
        if (keyPassword.size < 6) throw IllegalArgumentException("Key password must be at least 6 characters.")
        val cc = countryCode.trim().uppercase(Locale.ROOT).take(2).ifEmpty { "US" }
        val cn = commonName.trim().ifEmpty { "Release Studio App" }
        val org = organization.trim().ifEmpty { "Independent Developer" }
        val years = validityYears.coerceIn(1, 50)

        try {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048, SecureRandom())
            val keyPair = kpg.generateKeyPair()

            val notBefore = Date(System.currentTimeMillis() - 60_000L)
            val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                time = notBefore
                add(Calendar.YEAR, years)
            }
            val notAfter = cal.time

            val certDer = buildSelfSignedX509Der(
                keyPair = keyPair,
                cn = cn,
                org = org,
                country = cc,
                notBefore = notBefore,
                notAfter = notAfter
            )
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate

            val ks = KeyStore.getInstance("PKCS12")
            ks.load(null, null)
            ks.setKeyEntry(cleanAlias, keyPair.private, keyPassword, arrayOf(cert))

            val baos = ByteArrayOutputStream()
            ks.store(baos, storePassword)
            val rawBytes = baos.toByteArray()

            return toIdentity(
                displayName = "${cleanAlias.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.p12",
                format = "PKCS12",
                alias = cleanAlias,
                cert = cert,
                rawBytes = rawBytes,
                isGenerated = true,
                privateKey = keyPair.private
            )
        } finally {
            storePassword.fill('\u0000')
            keyPassword.fill('\u0000')
        }
    }

    fun inspectExistingKeystore(
        bytes: ByteArray,
        displayName: String,
        alias: String,
        storePassword: CharArray,
        keyPassword: CharArray
    ): KeystoreIdentity {
        if (bytes.isEmpty()) throw IllegalArgumentException("Keystore file is empty.")
        try {
            val ks = KeyStore.getInstance("PKCS12")
            try {
                ks.load(ByteArrayInputStream(bytes), storePassword)
            } catch (e: Exception) {
                val msg = e.message.orEmpty().lowercase(Locale.ROOT)
                if (msg.contains("der") || msg.contains("integrity") || msg.contains("jks")) {
                    throw IllegalArgumentException(
                        "Failed to unlock keystore. Check the password, or convert legacy JKS files to PKCS12 using: " +
                            "keytool -importkeystore -srckeystore old.jks -destkeystore new.p12 -deststoretype pkcs12"
                    )
                }
                throw IllegalArgumentException("Could not open keystore: ${e.localizedMessage ?: "Invalid password or format."}")
            }

            val resolvedAlias = alias.trim().ifEmpty {
                val aliases = ks.aliases().toList()
                aliases.firstOrNull() ?: throw IllegalArgumentException("No key entries found in this keystore.")
            }
            if (!ks.containsAlias(resolvedAlias)) {
                val available = ks.aliases().toList().joinToString(", ")
                throw IllegalArgumentException("Alias '$resolvedAlias' not found. Available aliases: $available")
            }

            // Validate private key access in memory
            val privateKey = runCatching { ks.getKey(resolvedAlias, keyPassword) as? java.security.PrivateKey }
                .getOrElse {
                    throw IllegalArgumentException("Key password rejected for alias '$resolvedAlias'.")
                } ?: throw IllegalArgumentException("Entry '$resolvedAlias' does not contain a private signing key.")

            val cert = ks.getCertificate(resolvedAlias) as? X509Certificate
                ?: throw IllegalArgumentException("No X.509 certificate attached to alias '$resolvedAlias'.")

            return toIdentity(
                displayName = displayName,
                format = "PKCS12",
                alias = resolvedAlias,
                cert = cert,
                rawBytes = bytes,
                isGenerated = false,
                privateKey = privateKey
            )
        } finally {
            storePassword.fill('\u0000')
            keyPassword.fill('\u0000')
        }
    }

    private fun toIdentity(
        displayName: String,
        format: String,
        alias: String,
        cert: X509Certificate,
        rawBytes: ByteArray,
        isGenerated: Boolean,
        privateKey: java.security.PrivateKey
    ): KeystoreIdentity {
        val encoded = cert.encoded
        val rsaBits = (cert.publicKey as? RSAPublicKey)?.modulus?.bitLength() ?: 2048
        return KeystoreIdentity(
            displayName = displayName,
            format = format,
            alias = alias,
            subjectDn = cert.subjectX500Principal.name,
            issuerDn = cert.issuerX500Principal.name,
            sha256Fingerprint = digestHex(encoded, "SHA-256"),
            sha1Fingerprint = digestHex(encoded, "SHA-1"),
            algorithm = cert.sigAlgName,
            keySizeBits = rsaBits,
            validFrom = displayDateFmt.format(cert.notBefore),
            validUntil = displayDateFmt.format(cert.notAfter),
            rawBytes = rawBytes,
            isGenerated = isGenerated,
            privateKey = privateKey,
            certificate = cert
        )
    }

    private fun digestHex(data: ByteArray, alg: String): String {
        val digest = MessageDigest.getInstance(alg).digest(data)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    // --- Minimal Pure Kotlin DER X.509 v3 Certificate Builder (SHA256withRSA) ---

    private fun buildSelfSignedX509Der(
        keyPair: java.security.KeyPair,
        cn: String,
        org: String,
        country: String,
        notBefore: Date,
        notAfter: Date
    ): ByteArray {
        val version = derTlv(0xA0, derInteger(BigInteger.valueOf(2))) // v3
        val serialBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        serialBytes[0] = (serialBytes[0].toInt() and 0x7F).toByte()
        if (serialBytes[0].toInt() == 0) serialBytes[0] = 1
        val serial = derInteger(BigInteger(1, serialBytes))

        // sha256WithRSAEncryption OID 1.2.840.113549.1.1.11
        val sha256RsaAlgId = derSequence(
            derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11)),
            derNull()
        )

        val name = derSequence(
            derRdn(intArrayOf(2, 5, 4, 6), country, printable = true),
            derRdn(intArrayOf(2, 5, 4, 10), org, printable = false),
            derRdn(intArrayOf(2, 5, 4, 3), cn, printable = false)
        )

        val validity = derSequence(
            derUtcTime(notBefore),
            derUtcTime(notAfter)
        )

        val spki = keyPair.public.encoded // Already valid SubjectPublicKeyInfo DER

        val tbsCert = derSequence(version, serial, sha256RsaAlgId, name, validity, name, spki)

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keyPair.private)
        signer.update(tbsCert)
        val sigBytes = signer.sign()
        val sigBitString = derBitString(sigBytes)

        return derSequence(tbsCert, sha256RsaAlgId, sigBitString)
    }

    private fun derRdn(oid: IntArray, value: String, printable: Boolean): ByteArray {
        val strTag = if (printable) 0x13 else 0x0C
        val attr = derSequence(derOid(oid), derTlv(strTag, value.toByteArray(Charsets.UTF_8)))
        return derTlv(0x31, attr) // SET
    }

    private fun derSequence(vararg items: ByteArray): ByteArray = derTlv(0x30, concat(*items))

    private fun derInteger(value: BigInteger): ByteArray = derTlv(0x02, value.toByteArray())

    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

    private fun derBitString(bytes: ByteArray): ByteArray = derTlv(0x03, byteArrayOf(0x00) + bytes)

    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTlv(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun derOid(parts: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(parts[0] * 40 + parts[1])
        for (i in 2 until parts.size) {
            var v = parts[i]
            val stack = mutableListOf<Int>()
            stack.add(v and 0x7F)
            v = v ushr 7
            while (v > 0) {
                stack.add((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            for (j in stack.indices.reversed()) {
                out.write(stack[j])
            }
        }
        return derTlv(0x06, out.toByteArray())
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val lenBytes = when {
            len < 128 -> byteArrayOf(len.toByte())
            len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
            len < 65536 -> byteArrayOf(0x82.toByte(), (len shr 8).toByte(), len.toByte())
            else -> byteArrayOf(
                0x83.toByte(),
                (len shr 16).toByte(),
                (len shr 8).toByte(),
                len.toByte()
            )
        }
        return byteArrayOf(tag.toByte()) + lenBytes + content
    }

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        arrays.forEach { out.write(it) }
        return out.toByteArray()
    }
}
