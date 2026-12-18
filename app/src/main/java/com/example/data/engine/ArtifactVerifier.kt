package com.example.data.engine

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.data.model.ArtifactVerificationResult
import com.example.data.model.VerificationCheckItem
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.jar.JarFile
import java.util.zip.ZipFile

class ArtifactVerifier(private val context: Context) {

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun verifyFromUri(uri: Uri): ArtifactVerificationResult {
        val name = queryName(uri) ?: "artifact.apk"
        val lower = name.lowercase(Locale.ROOT)
        val ext = if (lower.endsWith(".aab")) "aab" else "apk"
        val tempFile = File(context.cacheDir, "verify_${System.currentTimeMillis()}.$ext")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Unable to open the selected artifact.")
            input.use { src ->
                FileOutputStream(tempFile).use { dst -> src.copyTo(dst) }
            }
            return if (ext == "aab") {
                verifyAab(tempFile, name)
            } else {
                verifyApk(tempFile, name)
            }
        } finally {
            tempFile.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyApk(file: File, displayName: String): ArtifactVerificationResult {
        val checks = mutableListOf<VerificationCheckItem>()
        var hasManifest = false
        var hasDex = false
        var hasResources = false
        var hasV1Sig = false
        var zipOk = false

        try {
            ZipFile(file).use { zip ->
                val entries = zip.entries().toList()
                hasManifest = entries.any { it.name == "AndroidManifest.xml" }
                hasDex = entries.any { it.name.endsWith(".dex") }
                hasResources = entries.any { it.name == "resources.arsc" }
                hasV1Sig = entries.any {
                    it.name.startsWith("META-INF/") &&
                        (it.name.endsWith(".RSA") || it.name.endsWith(".DSA") || it.name.endsWith(".EC"))
                }
                zipOk = entries.isNotEmpty()
                checks.add(VerificationCheckItem("ZIP archive integrity", zipOk, "${entries.size} entries readable"))
            }
        } catch (e: Exception) {
            checks.add(VerificationCheckItem("ZIP archive integrity", false, e.localizedMessage ?: "Corrupt archive"))
        }

        checks.add(VerificationCheckItem("AndroidManifest.xml present", hasManifest, if (hasManifest) "Found" else "Missing"))
        checks.add(VerificationCheckItem("DEX bytecode present", hasDex, if (hasDex) "Compiled DEX detected" else "No classes.dex"))
        checks.add(VerificationCheckItem("Compiled resources table", hasResources, if (hasResources) "resources.arsc found" else "Missing"))

        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageArchiveInfo(file.absolutePath, flags)
            }
        }.getOrNull()

        var packageName = "Unavailable"
        var versionName = "—"
        var versionCode = "—"
        var minSdk = "—"
        var targetSdk = "—"
        var sha256 = "Not available"
        var sha1 = "Not available"
        var subject = "Unsigned or unreadable"
        var validUntil = "—"
        var sigScheme = if (hasV1Sig) "JAR (v1)" else "None detected"
        var signedOk = false

        if (pkgInfo != null) {
            packageName = pkgInfo.packageName ?: "Unknown"
            versionName = pkgInfo.versionName ?: "—"
            versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode.toString()
            } else {
                pkgInfo.versionCode.toString()
            }
            pkgInfo.applicationInfo?.let { ai ->
                minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) ai.minSdkVersion.toString() else "—"
                targetSdk = ai.targetSdkVersion.toString()
            }

            val rawSigBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = pkgInfo.signingInfo
                if (signingInfo != null) {
                    sigScheme = if (hasV1Sig) "APK v1 / v2+" else "APK Signature Scheme v2+"
                    val signers = if (signingInfo.hasMultipleSigners()) {
                        signingInfo.apkContentsSigners
                    } else {
                        signingInfo.signingCertificateHistory
                    }
                    signers?.firstOrNull()?.toByteArray()
                } else null
            } else {
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            }

            if (rawSigBytes != null) {
                signedOk = true
                val cert = runCatching {
                    CertificateFactory.getInstance("X.509")
                        .generateCertificate(ByteArrayInputStream(rawSigBytes)) as X509Certificate
                }.getOrNull()
                if (cert != null) {
                    sha256 = digestHex(cert.encoded, "SHA-256")
                    sha1 = digestHex(cert.encoded, "SHA-1")
                    subject = cert.subjectX500Principal.name
                    validUntil = dateFmt.format(cert.notAfter)
                } else {
                    sha256 = digestHex(rawSigBytes, "SHA-256")
                    sha1 = digestHex(rawSigBytes, "SHA-1")
                }
            }
        }

        checks.add(
            VerificationCheckItem(
                "Package metadata readable",
                pkgInfo != null,
                if (pkgInfo != null) "$packageName ($versionName)" else "PackageManager could not parse APK"
            )
        )
        checks.add(
            VerificationCheckItem(
                "Signing certificate verified",
                signedOk,
                if (signedOk) "$sigScheme" else "No valid APK signature found"
            )
        )

        val verified = zipOk && hasManifest && hasDex && signedOk && pkgInfo != null
        return ArtifactVerificationResult(
            fileName = displayName,
            artifactType = "APK",
            fileSizeBytes = file.length(),
            isVerified = verified,
            packageName = packageName,
            versionName = versionName,
            versionCode = versionCode,
            minSdk = minSdk,
            targetSdk = targetSdk,
            signatureScheme = sigScheme,
            signerSubject = subject,
            sha256Fingerprint = sha256,
            sha1Fingerprint = sha1,
            validUntil = validUntil,
            checks = checks,
            verifiedAtMillis = System.currentTimeMillis(),
            summaryMessage = if (verified) {
                "APK passed integrity and signing certificate verification."
            } else {
                "APK failed one or more required release verification checks."
            }
        )
    }

    private fun verifyAab(file: File, displayName: String): ArtifactVerificationResult {
        val checks = mutableListOf<VerificationCheckItem>()
        var zipOk = false
        var hasBundleConfig = false
        var hasBaseManifest = false
        var hasBaseDex = false
        var hasSigEntry = false

        try {
            ZipFile(file).use { zip ->
                val entries = zip.entries().toList()
                hasBundleConfig = entries.any { it.name == "BundleConfig.pb" }
                hasBaseManifest = entries.any { it.name == "base/manifest/AndroidManifest.xml" }
                hasBaseDex = entries.any { it.name.startsWith("base/dex/") && it.name.endsWith(".dex") }
                hasSigEntry = entries.any {
                    it.name.startsWith("META-INF/") &&
                        (it.name.endsWith(".RSA") || it.name.endsWith(".DSA") || it.name.endsWith(".EC"))
                }
                zipOk = entries.isNotEmpty()
                checks.add(VerificationCheckItem("ZIP archive integrity", zipOk, "${entries.size} bundle entries readable"))
            }
        } catch (e: Exception) {
            checks.add(VerificationCheckItem("ZIP archive integrity", false, e.localizedMessage ?: "Corrupt AAB"))
        }

        checks.add(VerificationCheckItem("BundleConfig.pb present", hasBundleConfig, if (hasBundleConfig) "Found" else "Missing"))
        checks.add(VerificationCheckItem("Base module manifest", hasBaseManifest, if (hasBaseManifest) "Found" else "Missing"))
        checks.add(VerificationCheckItem("Base module DEX", hasBaseDex, if (hasBaseDex) "Compiled DEX found" else "Missing"))

        var sha256 = "Not available"
        var sha1 = "Not available"
        var subject = "Unsigned"
        var validUntil = "—"
        var certFound = false

        if (zipOk && hasSigEntry) {
            runCatching {
                JarFile(file, true).use { jar ->
                    val targetEntry = jar.entries().toList().firstOrNull {
                        !it.isDirectory && !it.name.startsWith("META-INF/")
                    }
                    if (targetEntry != null) {
                        jar.getInputStream(targetEntry).use { it.readBytes() }
                        val cert = targetEntry.certificates?.firstOrNull() as? X509Certificate
                        if (cert != null) {
                            certFound = true
                            sha256 = digestHex(cert.encoded, "SHA-256")
                            sha1 = digestHex(cert.encoded, "SHA-1")
                            subject = cert.subjectX500Principal.name
                            validUntil = dateFmt.format(cert.notAfter)
                        }
                    }
                }
            }
        }

        checks.add(
            VerificationCheckItem(
                "AAB JAR signature verified",
                hasSigEntry && certFound,
                if (certFound) "X.509 certificate extracted & verified" else if (hasSigEntry) "Signature block present but unreadable" else "No META-INF signature block"
            )
        )

        val verified = zipOk && hasBundleConfig && hasBaseManifest && hasBaseDex && certFound
        return ArtifactVerificationResult(
            fileName = displayName,
            artifactType = "AAB",
            fileSizeBytes = file.length(),
            isVerified = verified,
            packageName = "Encoded in protobuf manifest",
            versionName = "—",
            versionCode = "—",
            minSdk = "—",
            targetSdk = "—",
            signatureScheme = if (certFound) "JAR Signature (jarsigner)" else "None detected",
            signerSubject = subject,
            sha256Fingerprint = sha256,
            sha1Fingerprint = sha1,
            validUntil = validUntil,
            checks = checks,
            verifiedAtMillis = System.currentTimeMillis(),
            summaryMessage = if (verified) {
                "AAB passed bundle structure and signing certificate verification."
            } else {
                "AAB failed one or more required release verification checks."
            }
        )
    }

    private fun digestHex(data: ByteArray, alg: String): String {
        val digest = MessageDigest.getInstance(alg).digest(data)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    private fun queryName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && idx >= 0) cursor.getString(idx) else null
            }
        }.getOrNull()
    }
}
