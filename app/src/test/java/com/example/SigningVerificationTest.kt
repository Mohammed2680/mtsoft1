package com.example

import com.example.data.engine.AabJarSigner
import com.example.data.engine.KeystoreManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.cert.X509Certificate
import java.util.jar.JarFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SigningVerificationTest {

    @Test
    fun `generated pkcs12 keystore signs aab verified by JarFile`() {
        val ksManager = KeystoreManager()
        val identity = ksManager.generatePkcs12Keystore(
            alias = "upload",
            storePassword = "ChangeMe123".toCharArray(),
            keyPassword = "ChangeMe123".toCharArray(),
            commonName = "Test App",
            organization = "Test Org",
            countryCode = "US",
            validityYears = 25
        )
        assertTrue(identity.canSignArtifacts)
        assertNotNull(identity.rawBytes)

        // Create minimal unsigned AAB archive
        val unsignedBaos = ByteArrayOutputStream()
        ZipOutputStream(unsignedBaos).use { zos ->
            zos.putNextEntry(ZipEntry("BundleConfig.pb"))
            zos.write("bundle-config-data".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("base/manifest/AndroidManifest.xml"))
            zos.write("<manifest/>".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("base/dex/classes.dex"))
            zos.write(byteArrayOf(0x64, 0x65, 0x78, 0x0A))
            zos.closeEntry()
        }

        val signedFile = File.createTempFile("signed_test_", ".aab")
        try {
            val signer = AabJarSigner()
            signedFile.outputStream().use { out ->
                val count = signer.signArchive(ByteArrayInputStream(unsignedBaos.toByteArray()), out, identity)
                assertEquals(3, count)
            }

            JarFile(signedFile, true).use { jar ->
                val entry = jar.getJarEntry("BundleConfig.pb")
                assertNotNull(entry)
                jar.getInputStream(entry).use { it.readBytes() }
                val certs = entry.certificates
                assertNotNull("Expected JarFile to verify PKCS#7 certificate chain", certs)
                assertTrue(certs!!.isNotEmpty())
                val cert = certs[0] as X509Certificate
                assertEquals(identity.certificate!!.serialNumber, cert.serialNumber)
            }
        } finally {
            signedFile.delete()
        }
    }
}
