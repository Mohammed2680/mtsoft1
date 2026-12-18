package com.example.data.engine

import android.util.Base64
import com.example.data.model.KeystoreIdentity
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure-Kotlin cryptographic JAR (v1) signer producing RFC 5652 PKCS#7 SignedData blocks
 * with SHA-256 digests (`META-INF/MANIFEST.MF`, `META-INF/<ALIAS>.SF`, `META-INF/<ALIAS>.RSA`).
 *
 * Google Play Console accepts v1-signed Android App Bundles (`.aab`) directly.
 */
class AabJarSigner {

    fun signArchive(
        inputStream: InputStream,
        outputStream: OutputStream,
        identity: KeystoreIdentity
    ): Int {
        val privateKey: PrivateKey = identity.privateKey
            ?: throw IllegalStateException("Signing private key is not loaded in memory. Generate or unlock a keystore first.")
        val cert: X509Certificate = identity.certificate
            ?: throw IllegalStateException("X.509 certificate is missing from the active keystore session.")

        val safeAlias = identity.alias
            .uppercase(Locale.ROOT)
            .replace(Regex("[^A-Z0-9_-]"), "_")
            .take(8)
            .ifEmpty { "UPLOAD" }

        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(inputStream).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (!entry.isDirectory && !isOldSignatureEntry(name)) {
                    entries[name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        if (entries.isEmpty()) {
            throw IllegalArgumentException("The selected archive contains no signable files.")
        }

        // 1. Build MANIFEST.MF
        val manifestSections = linkedMapOf<String, String>()
        val manifestBuilder = StringBuilder()
        manifestBuilder.append("Manifest-Version: 1.0\r\n")
        manifestBuilder.append("Created-By: Android Release Studio\r\n")
        manifestBuilder.append("\r\n")

        for ((name, data) in entries) {
            val digestB64 = sha256Base64(data)
            val section = buildString {
                append(wrapManifestLine("Name: $name"))
                append("\r\n")
                append(wrapManifestLine("SHA-256-Digest: $digestB64"))
                append("\r\n\r\n")
            }
            manifestSections[name] = section
            manifestBuilder.append(section)
        }
        val manifestBytes = manifestBuilder.toString().toByteArray(Charsets.UTF_8)

        // 2. Build <ALIAS>.SF
        val sfBuilder = StringBuilder()
        sfBuilder.append("Signature-Version: 1.0\r\n")
        sfBuilder.append("Created-By: Android Release Studio\r\n")
        sfBuilder.append(wrapManifestLine("SHA-256-Digest-Manifest: ${sha256Base64(manifestBytes)}"))
        sfBuilder.append("\r\n\r\n")

        for ((name, section) in manifestSections) {
            val secDigest = sha256Base64(section.toByteArray(Charsets.UTF_8))
            sfBuilder.append(wrapManifestLine("Name: $name"))
            sfBuilder.append("\r\n")
            sfBuilder.append(wrapManifestLine("SHA-256-Digest: $secDigest"))
            sfBuilder.append("\r\n\r\n")
        }
        val sfBytes = sfBuilder.toString().toByteArray(Charsets.UTF_8)

        // 3. Build PKCS#7 SignedData signature block (<ALIAS>.RSA)
        val pkcs7Bytes = buildPkcs7SignedData(sfBytes, privateKey, cert)

        // 4. Write signed ZIP/AAB
        ZipOutputStream(outputStream).use { zos ->
            zos.putNextEntry(ZipEntry("META-INF/MANIFEST.MF"))
            zos.write(manifestBytes)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("META-INF/$safeAlias.SF"))
            zos.write(sfBytes)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("META-INF/$safeAlias.RSA"))
            zos.write(pkcs7Bytes)
            zos.closeEntry()

            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }

        return entries.size
    }

    private fun isOldSignatureEntry(name: String): Boolean {
        val upper = name.uppercase(Locale.ROOT)
        if (!upper.startsWith("META-INF/")) return false
        return upper == "META-INF/MANIFEST.MF" ||
            upper.endsWith(".SF") ||
            upper.endsWith(".RSA") ||
            upper.endsWith(".DSA") ||
            upper.endsWith(".EC")
    }

    private fun sha256Base64(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    private fun wrapManifestLine(line: String): String {
        val bytes = line.toByteArray(Charsets.UTF_8)
        if (bytes.size <= 70) return line
        val sb = StringBuilder()
        var pos = 0
        var first = true
        while (pos < line.length) {
            val maxChars = if (first) 68 else 66
            val end = (pos + maxChars).coerceAtMost(line.length)
            if (!first) sb.append("\r\n ")
            sb.append(line.substring(pos, end))
            pos = end
            first = false
        }
        return sb.toString()
    }

    private fun buildPkcs7SignedData(
        sfBytes: ByteArray,
        privateKey: PrivateKey,
        cert: X509Certificate
    ): ByteArray {
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(privateKey)
        sig.update(sfBytes)
        val rawSig = sig.sign()

        // OIDs
        val oidSignedData = derOid(intArrayOf(1, 2, 840, 113549, 1, 7, 2))
        val oidData = derOid(intArrayOf(1, 2, 840, 113549, 1, 7, 1))
        val oidSha256 = derOid(intArrayOf(2, 16, 840, 1, 101, 3, 4, 2, 1))
        val oidSha256WithRsa = derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11))

        val sha256AlgId = derSequence(oidSha256, derNull())
        val sha256RsaAlgId = derSequence(oidSha256WithRsa, derNull())

        val issuerAndSerial = derSequence(
            cert.issuerX500Principal.encoded,
            derInteger(cert.serialNumber)
        )

        val signerInfo = derSequence(
            derInteger(BigInteger.ONE), // version 1
            issuerAndSerial,
            sha256AlgId,
            sha256RsaAlgId,
            derTlv(0x04, rawSig) // OCTET STRING signature
        )

        val signedData = derSequence(
            derInteger(BigInteger.ONE), // version 1
            derTlv(0x31, sha256AlgId), // digestAlgorithms SET
            derSequence(oidData), // detached contentInfo
            derTlv(0xA0, cert.encoded), // certificates [0] IMPLICIT
            derTlv(0x31, signerInfo) // signerInfos SET
        )

        return derSequence(
            oidSignedData,
            derTlv(0xA0, signedData)
        )
    }

    private fun derSequence(vararg items: ByteArray): ByteArray = derTlv(0x30, concat(*items))
    private fun derInteger(value: BigInteger): ByteArray = derTlv(0x02, value.toByteArray())
    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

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
