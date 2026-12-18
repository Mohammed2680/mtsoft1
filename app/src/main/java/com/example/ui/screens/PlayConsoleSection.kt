package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.PlayAuditItem
import com.example.data.model.PlayAuditStatus
import com.example.data.model.PlayConsoleAuditReport
import com.example.data.model.ProjectRecord
import com.example.ui.components.EmptyWorkspaceCard
import com.example.ui.components.MetricChip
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
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun PlayConsoleReadinessSection(
    project: ProjectRecord?,
    report: PlayConsoleAuditReport?,
    onRefreshAudit: () -> Unit,
    onBumpVersion: () -> Unit,
    onInjectSigningConfig: () -> Unit,
    onGenerateProguard: () -> Unit,
    onGenerateKeyProps: () -> Unit,
    onExportReleaseKit: () -> Unit,
    onOpenFile: (path: String, line: Int) -> Unit
) {
    if (project == null) {
        EmptyWorkspaceCard(
            icon = Icons.Rounded.FolderOpen,
            title = "Import a project to audit Play readiness",
            subtitle = "Checks targetSdk 35+, unique applicationId, app title policy (≤ 30 chars), restricted permissions, DCL, FGS types, and release signing."
        )
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Readiness Score Card
        if (report != null) {
            val scoreColor = when {
                report.failCount > 0 -> StatusError
                report.warnCount > 0 -> StatusWarning
                else -> StatusSuccess
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = NavySurface,
                border = BorderStroke(1.5.dp, scoreColor.copy(alpha = 0.7f)),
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Google Play Readiness",
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite
                            )
                            Text(
                                "${project.packageName} • v${project.versionName} (${project.versionCode})",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateSecondary
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${report.scorePercent}%",
                                style = MaterialTheme.typography.headlineMedium.copy(fontFamily = CodeFontFamily),
                                color = scoreColor,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(onClick = onRefreshAudit, modifier = Modifier.testTag("play_audit_refresh_button")) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Play audit", tint = ElectricBlueBright)
                            }
                        }
                    }

                    LinearProgressIndicator(
                        progress = { report.scorePercent / 100f },
                        color = scoreColor,
                        trackColor = NavyAbyss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        MetricChip("Pass", report.passCount.toString(), StatusSuccess, Modifier.weight(1f))
                        MetricChip("Warn", report.warnCount.toString(), StatusWarning, Modifier.weight(1f))
                        MetricChip("Fail", report.failCount.toString(), StatusError, Modifier.weight(1f))
                    }

                    StatusPill(
                        text = if (report.readyForRelease) {
                            "READY FOR PLAY INTERNAL TEST UPLOAD"
                        } else {
                            "RESOLVE ${report.failCount} BLOCKER(S) BEFORE RELEASE"
                        },
                        accent = if (report.readyForRelease) StatusSuccess else StatusError
                    )
                }
            }
        }

        // One-Tap Release Preparation Tools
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
                Text("One-Tap Play Release Prep", style = MaterialTheme.typography.titleSmall, color = PureWhite)
                Text(
                    "Safely patches project files with automatic snapshot history so you can review diffs or restore anytime. Zero hardcoded passwords.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onBumpVersion,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("bump_version_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.TrendingUp, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Bump Version", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onInjectSigningConfig,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("inject_signing_config_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Signing Block", maxLines = 1)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onGenerateProguard,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("generate_proguard_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("ProGuard Rules", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onGenerateKeyProps,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("generate_keyprops_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("key.properties", maxLines = 1)
                    }
                }
                Button(
                    onClick = onExportReleaseKit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("export_play_release_kit_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Export Play Console Release Kit ZIP")
                }
            }
        }

        // Audit Checklist Items
        report?.items?.forEach { item ->
            PlayAuditItemCard(item = item, onOpenFile = onOpenFile)
        }
    }
}

@Composable
private fun PlayAuditItemCard(
    item: PlayAuditItem,
    onOpenFile: (path: String, line: Int) -> Unit
) {
    val (accent, icon) = when (item.status) {
        PlayAuditStatus.PASS -> StatusSuccess to Icons.Rounded.CheckCircle
        PlayAuditStatus.WARN -> StatusWarning to Icons.Rounded.WarningAmber
        PlayAuditStatus.FAIL -> StatusError to Icons.Rounded.ErrorOutline
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = NavySurface,
        border = BorderStroke(1.dp, NavyOutline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = item.filePath != null) {
                item.filePath?.let { onOpenFile(it, item.line) }
            }
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = item.status.name,
                tint = accent,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(18.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, color = PureWhite, modifier = Modifier.weight(1f))
                    StatusPill(item.category.uppercase(), accent)
                }
                Text(item.detail, style = MaterialTheme.typography.labelSmall, color = ElectricBlueBright)
                Text(item.recommendation, style = MaterialTheme.typography.bodySmall, color = SlateSecondary)
            }
        }
    }
}
