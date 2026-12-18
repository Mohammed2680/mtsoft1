package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.BuildConfigState
import com.example.data.model.BuildHistoryRecord
import com.example.data.model.BuildLogEntry
import com.example.data.model.BuildLogLevel
import com.example.data.model.BuildTarget
import com.example.data.model.KeystoreIdentity
import com.example.data.model.ProjectRecord
import com.example.data.model.RemoteArtifactInfo
import com.example.data.model.WorkerHealthStatus
import com.example.ui.components.EmptyWorkspaceCard
import com.example.ui.components.InfoBanner
import com.example.ui.components.StatusPill
import com.example.ui.theme.CodeFontFamily
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricBlueBright
import com.example.ui.theme.NavyAbyss
import com.example.ui.theme.NavyOutline
import com.example.ui.theme.NavySurface
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.StatusWarningContainer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BuildScreen(
    project: ProjectRecord?,
    buildConfig: BuildConfigState,
    activeKeystore: KeystoreIdentity?,
    buildLogs: List<BuildLogEntry>,
    buildHistory: List<BuildHistoryRecord>,
    workerHealth: WorkerHealthStatus,
    remoteArtifacts: List<RemoteArtifactInfo>,
    isBuildRunning: Boolean,
    onTargetChange: (BuildTarget) -> Unit,
    onModuleChange: (String) -> Unit,
    onFlagsChange: (minify: Boolean, shrink: Boolean, lint: Boolean, clean: Boolean) -> Unit,
    onWorkerUrlChange: (String) -> Unit,
    onCheckWorkerHealth: () -> Unit,
    onExportWorkerServer: () -> Unit,
    onExportCiBundle: () -> Unit,
    onDispatchWorkerBuild: () -> Unit,
    onDownloadArtifact: (RemoteArtifactInfo) -> Unit,
    onCopiedNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val historyFmt = SimpleDateFormat("MMM d, HH:mm", Locale.US)

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("APK & AAB Build Studio", style = MaterialTheme.typography.headlineSmall, color = PureWhite)
                    Text(
                        if (project != null) "${project.name} • ${project.projectType.displayName}"
                        else "Virtual Build Server ready to export & connect",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateSecondary
                    )
                }
            }

            // Always accessible: Virtual Build Server (Isolated Docker Worker)
            item {
                VirtualBuildServerCard(
                    workerUrl = buildConfig.remoteWorkerUrl,
                    health = workerHealth,
                    isBuildRunning = isBuildRunning,
                    onUrlChange = onWorkerUrlChange,
                    onCheckHealth = onCheckWorkerHealth,
                    onExportServerZip = onExportWorkerServer,
                    onCopyStartCmd = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cb?.setPrimaryClip(ClipData.newPlainText("Docker Start", "docker compose up -d --build"))
                        onCopiedNotice("Copied docker compose command")
                    }
                )
            }

            if (project == null) {
                item {
                    EmptyWorkspaceCard(
                        icon = Icons.Rounded.FolderOpen,
                        title = "No project selected",
                        subtitle = "Import an Android or Flutter ZIP in Workspace to configure APK/AAB targets and dispatch real builds to your virtual server."
                    )
                }
                item { Spacer(Modifier.height(16.dp)) }
                return@LazyColumn
            }

            item {
                InfoBanner(
                    icon = Icons.Rounded.Build,
                    title = "Isolated Compilation Architecture",
                    body = stringResource(R.string.build_worker_notice),
                    accent = StatusWarning,
                    container = StatusWarningContainer
                )
            }

            // Target & Module Selector
            item {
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
                        Text("Build Target", style = MaterialTheme.typography.titleSmall, color = PureWhite)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BuildTarget.entries.forEach { target ->
                                FilterChip(
                                    selected = buildConfig.target == target,
                                    onClick = { onTargetChange(target) },
                                    label = { Text(target.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ElectricBlue,
                                        selectedLabelColor = PureWhite
                                    )
                                )
                            }
                        }

                        Text("Module", style = MaterialTheme.typography.titleSmall, color = PureWhite)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            project.modules.forEach { mod ->
                                FilterChip(
                                    selected = buildConfig.selectedModule == mod,
                                    onClick = { onModuleChange(mod) },
                                    label = { Text(":$mod") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ElectricBlueBright.copy(alpha = 0.25f),
                                        selectedLabelColor = ElectricBlueBright
                                    )
                                )
                            }
                        }

                        BuildSwitchRow("Minify / R8 shrinking", buildConfig.minifyEnabled) {
                            onFlagsChange(it, buildConfig.shrinkResources, buildConfig.runLintCheck, buildConfig.cleanBuild)
                        }
                        BuildSwitchRow("Shrink unused resources", buildConfig.shrinkResources) {
                            onFlagsChange(buildConfig.minifyEnabled, it, buildConfig.runLintCheck, buildConfig.cleanBuild)
                        }
                        BuildSwitchRow("Run Gradle clean first", buildConfig.cleanBuild) {
                            onFlagsChange(buildConfig.minifyEnabled, buildConfig.shrinkResources, buildConfig.runLintCheck, it)
                        }
                    }
                }
            }

            // Real Pre-Flight Release Gate
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = NavySurface,
                    border = BorderStroke(1.dp, NavyOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Pre-Flight Release Gate", style = MaterialTheme.typography.titleSmall, color = PureWhite)
                        GateRow("Static compile/syntax errors = 0", project.errorCount == 0, "${project.errorCount} found")
                        GateRow("Security findings = 0", project.securityCount == 0, "${project.securityCount} found")
                        GateRow("Release signing identity loaded", activeKeystore != null, activeKeystore?.alias ?: "No keystore loaded")
                        GateRow("Gradle project metadata valid", project.packageName != "Not specified", project.packageName)
                    }
                }
            }

            // Build Execution Buttons
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onDispatchWorkerBuild,
                        enabled = !isBuildRunning,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("run_remote_build_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (isBuildRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = PureWhite)
                            Spacer(Modifier.width(8.dp))
                            Text("Building…", maxLines = 1)
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Run Build", maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = onExportCiBundle,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("export_ci_bundle_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("CI Bundle ZIP", maxLines = 1)
                    }
                }
            }

            // Discovered compiled artifacts ready to download & verify
            if (remoteArtifacts.isNotEmpty()) {
                item {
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
                            Text("Compiled Artifacts Ready", style = MaterialTheme.typography.titleSmall, color = StatusSuccess)
                            remoteArtifacts.forEach { art ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(art.fileName, style = MaterialTheme.typography.bodySmall, color = PureWhite)
                                        if (!art.sha256.isNullOrBlank()) {
                                            Text(
                                                "SHA-256: ${art.sha256.take(18)}…",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SlateSecondary
                                            )
                                        }
                                    }
                                    Button(
                                        onClick = { onDownloadArtifact(art) },
                                        colors = ButtonDefaults.buttonColors(containerColor = StatusSuccess),
                                        modifier = Modifier.height(48.dp)
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Save & Verify")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Build Log Console
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NavyAbyss,
                    border = BorderStroke(1.dp, NavyOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Terminal, contentDescription = null, tint = ElectricBlueBright, modifier = Modifier.size(16.dp))
                            Text("Build Console", style = MaterialTheme.typography.titleSmall, color = PureWhite)
                        }
                        if (buildLogs.isEmpty()) {
                            Text(
                                text = "Ready. Command: ./gradlew :${buildConfig.selectedModule}:${buildConfig.target.gradleTask}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodeFontFamily),
                                color = SlateSecondary
                            )
                        } else {
                            buildLogs.forEach { entry ->
                                val col = when (entry.level) {
                                    BuildLogLevel.ERROR -> StatusError
                                    BuildLogLevel.WARN -> StatusWarning
                                    BuildLogLevel.SUCCESS -> StatusSuccess
                                    BuildLogLevel.CMD -> ElectricBlueBright
                                    BuildLogLevel.INFO -> SlateSecondary
                                }
                                Text(
                                    text = "[${entry.timestamp}] ${entry.message}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = col
                                )
                            }
                        }
                    }
                }
            }

            if (buildHistory.isNotEmpty()) {
                item {
                    Text("Recent Activity", style = MaterialTheme.typography.titleSmall, color = PureWhite)
                }
                items(buildHistory, key = { it.id }) { rec ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = NavySurface,
                        border = BorderStroke(1.dp, NavyOutline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${rec.targetLabel} (:${rec.moduleName})", style = MaterialTheme.typography.titleSmall, color = PureWhite)
                                Text("${historyFmt.format(Date(rec.createdAtMillis))} • ${rec.detail}", style = MaterialTheme.typography.bodySmall, color = SlateSecondary)
                            }
                            StatusPill(
                                text = rec.status,
                                accent = if (rec.status.contains("FAIL")) StatusError else StatusInfo
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun VirtualBuildServerCard(
    workerUrl: String,
    health: WorkerHealthStatus,
    isBuildRunning: Boolean,
    onUrlChange: (String) -> Unit,
    onCheckHealth: () -> Unit,
    onExportServerZip: () -> Unit,
    onCopyStartCmd: () -> Unit
) {
    val borderColor = when (health) {
        is WorkerHealthStatus.Online -> StatusSuccess
        is WorkerHealthStatus.Offline -> StatusError.copy(alpha = 0.7f)
        else -> NavyOutline
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NavySurface,
        border = BorderStroke(1.2.dp, borderColor),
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
                    Icon(Icons.Rounded.Dns, contentDescription = null, tint = ElectricBlueBright, modifier = Modifier.size(20.dp))
                    Text("Virtual Build Server (Docker)", style = MaterialTheme.typography.titleMedium, color = PureWhite)
                }
                when (health) {
                    WorkerHealthStatus.Idle -> StatusPill("NOT TESTED", SlateSecondary)
                    WorkerHealthStatus.Checking -> StatusPill("CHECKING…", ElectricBlueBright)
                    is WorkerHealthStatus.Online -> StatusPill("ONLINE • ${health.latencyMs}ms", StatusSuccess)
                    is WorkerHealthStatus.Offline -> StatusPill("OFFLINE", StatusError)
                }
            }

            Text(
                "Export the isolated Docker worker (JDK 17 + Android SDK 35 + non-root container + CPU/RAM limits + live log streaming) and launch it on your PC, VPS, or Cloud Run.",
                style = MaterialTheme.typography.bodySmall,
                color = SlateSecondary
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(NavyAbyss)
                    .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "docker compose up -d --build",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = CodeFontFamily),
                        color = ElectricBlueBright
                    )
                    IconButton(onClick = onCopyStartCmd) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy start command", tint = SlateSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }

            OutlinedButton(
                onClick = onExportServerZip,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("export_worker_server_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Export Virtual Server Package ZIP")
            }

            OutlinedTextField(
                value = workerUrl,
                onValueChange = onUrlChange,
                label = { Text("Server Endpoint URL") },
                placeholder = { Text("https://builder.yourdomain.com or http://192.168.1.10:8080") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("remote_worker_url_input")
            )

            OutlinedButton(
                onClick = onCheckHealth,
                enabled = workerUrl.isNotBlank() && health !is WorkerHealthStatus.Checking && !isBuildRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("test_worker_health_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                when (health) {
                    WorkerHealthStatus.Checking -> {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Testing /health…")
                    }
                    is WorkerHealthStatus.Online -> {
                        Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = StatusSuccess, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Re-test Server")
                    }
                    is WorkerHealthStatus.Offline -> {
                        Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = StatusError, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Retry Connection")
                    }
                    else -> {
                        Icon(Icons.Rounded.Dns, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Test Server Connection (/health)")
                    }
                }
            }

            when (health) {
                is WorkerHealthStatus.Online -> {
                    Text(
                        "JDK: ${health.jdkVersion} • SDK: ${health.androidSdk} • Flutter: ${if (health.flutterAvailable) "Yes" else "No"} • Active jobs: ${health.activeJobs}",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusSuccess
                    )
                }
                is WorkerHealthStatus.Offline -> {
                    Text(health.reason, style = MaterialTheme.typography.labelSmall, color = StatusError)
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun BuildSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = PureWhite)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun GateRow(label: String, ok: Boolean, detail: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = if (ok) StatusSuccess else StatusWarning,
                modifier = Modifier.size(16.dp)
            )
            Text(label, style = MaterialTheme.typography.bodySmall, color = PureWhite)
        }
        Text(
            detail,
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) StatusSuccess else StatusWarning
        )
    }
}
