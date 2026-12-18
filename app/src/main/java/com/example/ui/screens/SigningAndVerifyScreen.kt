package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.ArtifactVerificationResult
import com.example.data.model.KeystoreIdentity
import com.example.data.model.PlayConsoleAuditReport
import com.example.data.model.ProjectRecord
import com.example.data.model.SignVerifySection
import com.example.ui.components.InfoBanner
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.theme.CodeFontFamily
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricBlueBright
import com.example.ui.theme.NavyAbyss
import com.example.ui.theme.NavyOutline
import com.example.ui.theme.NavySurface
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusErrorContainer
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusSuccessContainer

@Composable
fun SigningAndVerifyScreen(
    section: SignVerifySection,
    selectedProject: ProjectRecord?,
    playAuditReport: PlayConsoleAuditReport?,
    activeKeystore: KeystoreIdentity?,
    verificationResult: ArtifactVerificationResult?,
    pendingUploadedKeystoreUri: Uri?,
    pendingUploadedKeystoreName: String?,
    onSectionChange: (SignVerifySection) -> Unit,
    onGenerateKeystore: (
        alias: String,
        storePassword: String,
        keyPassword: String,
        cn: String,
        org: String,
        country: String,
        validityYears: Int
    ) -> Unit,
    onPickExistingKeystore: () -> Unit,
    onUnlockUploadedKeystore: (alias: String, storePassword: String, keyPassword: String) -> Unit,
    onDownloadKeystore: () -> Unit,
    onSignAabBundle: () -> Unit,
    onClearKeystore: () -> Unit,
    onRefreshPlayAudit: () -> Unit,
    onBumpVersion: () -> Unit,
    onInjectSigningConfig: () -> Unit,
    onGenerateProguard: () -> Unit,
    onGenerateKeyProps: () -> Unit,
    onExportReleaseKit: () -> Unit,
    onOpenProjectFile: (path: String, line: Int) -> Unit,
    onPickArtifactToVerify: () -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    fun copyWithToast(label: String, value: String) {
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cb?.setPrimaryClip(ClipData.newPlainText(label, value))
        onCopyText(label, value)
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SignVerifySection.entries.forEachIndexed { idx, s ->
                        SegmentedButton(
                            selected = section == s,
                            onClick = { onSectionChange(s) },
                            shape = SegmentedButtonDefaults.itemShape(idx, SignVerifySection.entries.size),
                            label = { Text(s.label) }
                        )
                    }
                }
            }

            if (section == SignVerifySection.SIGNING) {
                item {
                    InfoBanner(
                        icon = Icons.Rounded.Lock,
                        title = "Zero-Persistence Keystore Security",
                        body = stringResource(R.string.signing_security_guarantee),
                        accent = StatusSuccess,
                        container = StatusSuccessContainer
                    )
                }

                if (activeKeystore != null) {
                    item {
                        ActiveKeystoreCard(
                            identity = activeKeystore,
                            onDownload = onDownloadKeystore,
                            onSignAab = onSignAabBundle,
                            onCopySha256 = { copyWithToast("SHA-256", activeKeystore.sha256Fingerprint) },
                            onClear = onClearKeystore
                        )
                    }
                }

                item {
                    CreateKeystoreCard(onGenerate = onGenerateKeystore)
                }

                item {
                    UploadKeystoreCard(
                        uploadedName = pendingUploadedKeystoreName,
                        hasFile = pendingUploadedKeystoreUri != null,
                        onPickFile = onPickExistingKeystore,
                        onUnlock = onUnlockUploadedKeystore
                    )
                }
            } else if (section == SignVerifySection.PLAY_CONSOLE) {
                item {
                    PlayConsoleReadinessSection(
                        project = selectedProject,
                        report = playAuditReport,
                        onRefreshAudit = onRefreshPlayAudit,
                        onBumpVersion = onBumpVersion,
                        onInjectSigningConfig = onInjectSigningConfig,
                        onGenerateProguard = onGenerateProguard,
                        onGenerateKeyProps = onGenerateKeyProps,
                        onExportReleaseKit = onExportReleaseKit,
                        onOpenFile = onOpenProjectFile
                    )
                }
            } else {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = NavySurface,
                        border = BorderStroke(1.dp, NavyOutline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Verified, contentDescription = null, tint = ElectricBlueBright)
                                Text("Official Artifact Verifier", style = MaterialTheme.typography.titleMedium, color = PureWhite)
                            }
                            Text(
                                "Validates ZIP structure, manifest/DEX presence, SDK metadata, and X.509 signing certificate SHA-256 fingerprints on real .apk and .aab files.",
                                style = MaterialTheme.typography.bodySmall,
                                color = SlateSecondary
                            )
                            Button(
                                onClick = onPickArtifactToVerify,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("pick_artifact_verify_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Select APK or AAB to Verify")
                            }
                        }
                    }
                }

                if (verificationResult != null) {
                    item {
                        VerificationResultCard(
                            result = verificationResult,
                            onCopySha256 = { copyWithToast("SHA-256", verificationResult.sha256Fingerprint) }
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun ActiveKeystoreCard(
    identity: KeystoreIdentity,
    onDownload: () -> Unit,
    onSignAab: () -> Unit,
    onCopySha256: () -> Unit,
    onClear: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NavySurface,
        border = BorderStroke(1.5.dp, StatusSuccess),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = StatusSuccess)
                    Text(identity.displayName, style = MaterialTheme.typography.titleMedium, color = PureWhite)
                }
                StatusPill(identity.format, StatusSuccess)
            }
            Text("Alias: ${identity.alias} • RSA ${identity.keySizeBits}-bit • Valid ${identity.validFrom} → ${identity.validUntil}", style = MaterialTheme.typography.bodySmall, color = SlateSecondary)
            FingerprintBox(label = "SHA-256", value = identity.sha256Fingerprint, onCopy = onCopySha256)
            Text("Subject: ${identity.subjectDn}", style = MaterialTheme.typography.labelSmall, color = SlateSecondary)
            if (identity.canSignArtifacts) {
                Button(
                    onClick = onSignAab,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("sign_aab_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = StatusSuccess),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Sign .aab Bundle On-Device (Play Ready)")
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onDownload,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("download_keystore_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Download .p12")
                }
                TextButton(onClick = onClear, modifier = Modifier.height(48.dp)) {
                    Text("Clear", color = StatusError)
                }
            }
        }
    }
}

@Composable
private fun CreateKeystoreCard(
    onGenerate: (String, String, String, String, String, String, Int) -> Unit
) {
    var alias by remember { mutableStateOf("upload") }
    var storePass by remember { mutableStateOf("") }
    var keyPass by remember { mutableStateOf("") }
    var cn by remember { mutableStateOf("My Android App") }
    var org by remember { mutableStateOf("Developer Studio") }
    var cc by remember { mutableStateOf("US") }
    var years by remember { mutableStateOf("25") }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NavySurface,
        border = BorderStroke(1.dp, NavyOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Key, contentDescription = null, tint = ElectricBlueBright, modifier = Modifier.size(18.dp))
                Text("Option A — Create New PKCS12 Keystore", style = MaterialTheme.typography.titleSmall, color = PureWhite)
            }
            OutlinedTextField(alias, { alias = it }, label = { Text("Key Alias") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    storePass, { storePass = it },
                    label = { Text("Store Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    keyPass, { keyPass = it },
                    label = { Text("Key Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(cn, { cn = it }, label = { Text("Common Name") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(org, { org = it }, label = { Text("Organization") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(cc, { cc = it.take(2) }, label = { Text("Country") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(years, { years = it.filter(Char::isDigit).take(2) }, label = { Text("Validity (yrs)") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Button(
                onClick = {
                    onGenerate(
                        alias,
                        storePass,
                        keyPass.ifEmpty { storePass },
                        cn,
                        org,
                        cc,
                        years.toIntOrNull() ?: 25
                    )
                    storePass = ""
                    keyPass = ""
                },
                enabled = alias.isNotBlank() && storePass.length >= 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("generate_keystore_button"),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Generate RSA-2048 Keystore")
            }
        }
    }
}

@Composable
private fun UploadKeystoreCard(
    uploadedName: String?,
    hasFile: Boolean,
    onPickFile: () -> Unit,
    onUnlock: (alias: String, storePassword: String, keyPassword: String) -> Unit
) {
    var alias by remember { mutableStateOf("") }
    var storePass by remember { mutableStateOf("") }
    var keyPass by remember { mutableStateOf("") }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NavySurface,
        border = BorderStroke(1.dp, NavyOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Option B — Inspect Existing Keystore", style = MaterialTheme.typography.titleSmall, color = PureWhite)
            OutlinedButton(
                onClick = onPickFile,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("upload_keystore_button")
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(uploadedName ?: "Choose .p12 / .pfx / .keystore")
            }
            if (hasFile) {
                OutlinedTextField(alias, { alias = it }, label = { Text("Alias (optional auto-detect)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    storePass, { storePass = it },
                    label = { Text("Store Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    keyPass, { keyPass = it },
                    label = { Text("Key Password (blank = same as store)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onUnlock(alias, storePass, keyPass.ifEmpty { storePass })
                        storePass = ""
                        keyPass = ""
                    },
                    enabled = storePass.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("unlock_keystore_button")
                ) {
                    Text("Verify Identity in Memory")
                }
            }
        }
    }
}

@Composable
private fun VerificationResultCard(
    result: ArtifactVerificationResult,
    onCopySha256: () -> Unit
) {
    val accent = if (result.isVerified) StatusSuccess else StatusError
    val container = if (result.isVerified) StatusSuccessContainer else StatusErrorContainer

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NavySurface,
        border = BorderStroke(1.5.dp, accent),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = if (result.isVerified) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = accent
                    )
                    Column {
                        Text(result.fileName, style = MaterialTheme.typography.titleSmall, color = PureWhite)
                        Text("${result.artifactType} • ${formatBytes(result.fileSizeBytes)}", style = MaterialTheme.typography.labelSmall, color = SlateSecondary)
                    }
                }
                StatusPill(if (result.isVerified) "VERIFIED" else "FAILED", accent, container)
            }

            Text(result.summaryMessage, style = MaterialTheme.typography.bodySmall, color = PureWhite)

            Surface(shape = RoundedCornerShape(10.dp), color = NavyAbyss, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Package: ${result.packageName}", style = MaterialTheme.typography.labelSmall, color = PureWhite)
                    Text("Version: ${result.versionName} (${result.versionCode})", style = MaterialTheme.typography.labelSmall, color = SlateSecondary)
                    Text("SDK: min ${result.minSdk} / target ${result.targetSdk}", style = MaterialTheme.typography.labelSmall, color = SlateSecondary)
                    Text("Signature: ${result.signatureScheme} • Valid until ${result.validUntil}", style = MaterialTheme.typography.labelSmall, color = ElectricBlueBright)
                }
            }

            FingerprintBox("SHA-256", result.sha256Fingerprint, onCopySha256)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                result.checks.forEach { check ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = if (check.passed) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (check.passed) StatusSuccess else StatusError,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(check.title, style = MaterialTheme.typography.bodySmall, color = PureWhite)
                        }
                        Text(check.detail, style = MaterialTheme.typography.labelSmall, color = SlateSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun FingerprintBox(label: String, value: String, onCopy: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(NavyAbyss)
            .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = ElectricBlueBright)
                Text(
                    value,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = CodeFontFamily),
                    color = PureWhite
                )
            }
            IconButton(onClick = onCopy) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy $label fingerprint", tint = ElectricBlueBright, modifier = Modifier.size(18.dp))
            }
        }
    }
}
