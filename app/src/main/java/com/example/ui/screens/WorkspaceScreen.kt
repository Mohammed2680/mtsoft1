package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.ProjectRecord
import com.example.data.model.SessionInfo
import com.example.ui.components.ConfirmWipeDialog
import com.example.ui.components.EmptyWorkspaceCard
import com.example.ui.components.GitImportDialog
import com.example.ui.components.InfoBanner
import com.example.ui.components.MetricChip
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.components.projectTypeColor
import com.example.ui.theme.CodeFontFamily
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricBlueBright
import com.example.ui.theme.NavyAbyss
import com.example.ui.theme.NavyBackground
import com.example.ui.theme.NavyOutline
import com.example.ui.theme.NavySurface
import com.example.ui.theme.NavySurfaceHigh
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusPurple
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.util.concurrent.TimeUnit

@Composable
fun WorkspaceScreen(
    sessionInfo: SessionInfo,
    projects: List<ProjectRecord>,
    selectedProjectId: String?,
    onUploadZip: () -> Unit,
    onImportGit: (url: String, branch: String) -> Unit,
    onSelectProject: (ProjectRecord) -> Unit,
    onReanalyzeProject: () -> Unit,
    onBackupProject: (ProjectRecord) -> Unit,
    onDeleteProject: (ProjectRecord) -> Unit,
    onWipeSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showGitDialog by remember { mutableStateOf(false) }
    var showWipeConfirm by remember { mutableStateOf(false) }
    var projectPendingDelete by remember { mutableStateOf<ProjectRecord?>(null) }

    val daysRemaining = remember(sessionInfo) {
        val diff = (sessionInfo.expiresAtMillis - System.currentTimeMillis()).coerceAtLeast(0L)
        TimeUnit.MILLISECONDS.toDays(diff).coerceAtLeast(1L)
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                HeroWorkspaceCard(
                    sessionInfo = sessionInfo,
                    daysRemaining = daysRemaining,
                    onUploadZip = onUploadZip,
                    onOpenGitDialog = { showGitDialog = true },
                    onRequestWipe = { showWipeConfirm = true }
                )
            }

            item {
                InfoBanner(
                    icon = Icons.Rounded.VerifiedUser,
                    title = "No account, login, or registration",
                    body = "Your projects stay inside an isolated anonymous workspace on device. Auto-retention deletes abandoned projects after ${sessionInfo.retentionDays} days.",
                    accent = StatusSuccess,
                    container = Color(0xFF0A2418)
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Workspace Projects (${projects.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite
                    )
                    if (projects.isNotEmpty() && selectedProjectId != null) {
                        TextButton(
                            onClick = onReanalyzeProject,
                            modifier = Modifier.testTag("reanalyze_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Re-analyze",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Re-scan")
                        }
                    }
                }
            }

            if (projects.isEmpty()) {
                item {
                    EmptyWorkspaceCard(
                        icon = Icons.Rounded.FolderZip,
                        title = "Upload an Android or Flutter project ZIP",
                        subtitle = "Supports Native Kotlin, Native Java, Flutter Android, Android WebView, and Gradle projects. Detects errors with exact line & column locations."
                    )
                }
                item {
                    SupportedTypesStrip()
                }
            } else {
                items(projects, key = { it.id }) { project ->
                    ProjectCard(
                        project = project,
                        isSelected = project.id == selectedProjectId,
                        onOpen = { onSelectProject(project) },
                        onBackup = { onBackupProject(project) },
                        onDelete = { projectPendingDelete = project }
                    )
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showGitDialog) {
        GitImportDialog(
            onDismiss = { showGitDialog = false },
            onImport = { url, branch ->
                showGitDialog = false
                onImportGit(url, branch)
            }
        )
    }

    if (showWipeConfirm) {
        ConfirmWipeDialog(
            title = "Start fresh anonymous session?",
            body = "This permanently deletes all workspace projects, diagnostics, snapshots, and rotates your anonymous session ID.",
            confirmLabel = "Wipe Session",
            onDismiss = { showWipeConfirm = false },
            onConfirm = {
                showWipeConfirm = false
                onWipeSession()
            }
        )
    }

    projectPendingDelete?.let { target ->
        ConfirmWipeDialog(
            title = "Delete ${target.name}?",
            body = "All extracted files, diagnostics, and edit snapshots for this project will be removed permanently.",
            confirmLabel = "Delete",
            onDismiss = { projectPendingDelete = null },
            onConfirm = {
                projectPendingDelete = null
                onDeleteProject(target)
            }
        )
    }
}

@Composable
private fun HeroWorkspaceCard(
    sessionInfo: SessionInfo,
    daysRemaining: Long,
    onUploadZip: () -> Unit,
    onOpenGitDialog: () -> Unit,
    onRequestWipe: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = NavySurface,
        border = BorderStroke(1.dp, NavyOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(id = R.drawable.img_workspace_hero_1797633914262),
                contentDescription = "Release Studio blueprint hero art",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(20.dp))
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                NavyAbyss.copy(alpha = 0.96f),
                                NavyBackground.copy(alpha = 0.86f),
                                NavyBackground.copy(alpha = 0.42f)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill(
                        text = "SESSION ${sessionInfo.shortId} • ${daysRemaining}D TTL",
                        accent = ElectricBlueBright,
                        container = NavyAbyss.copy(alpha = 0.72f)
                    )
                    IconButton(
                        onClick = onRequestWipe,
                        modifier = Modifier.testTag("wipe_session_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Wipe anonymous session",
                            tint = SlateSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Android Release Studio",
                        style = MaterialTheme.typography.headlineMedium,
                        color = PureWhite
                    )
                    Text(
                        text = "Import source code, detect real issues, edit with diff history, sign keystores, and verify APKs & AABs.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateSecondary
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onUploadZip,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("upload_zip_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.UploadFile,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Upload ZIP", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onOpenGitDialog,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("import_git_button"),
                        border = BorderStroke(1.dp, ElectricBlueBright.copy(alpha = 0.6f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = NavyAbyss.copy(alpha = 0.65f),
                            contentColor = PureWhite
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Git Import", maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectCard(
    project: ProjectRecord,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onBackup: () -> Unit,
    onDelete: () -> Unit
) {
    val borderColor = if (isSelected) ElectricBlue else NavyOutline
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .testTag("project_card_${project.name}"),
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) NavySurfaceHigh else NavySurface,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = project.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = PureWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        StatusPill(
                            text = project.projectType.shortBadge,
                            accent = projectTypeColor(project.projectType)
                        )
                    }
                    Text(
                        text = project.packageName,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodeFontFamily),
                        color = SlateSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row {
                    IconButton(onClick = onBackup) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = "Download project backup ZIP",
                            tint = ElectricBlueBright,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete project",
                            tint = SlateSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricChip("Errors", project.errorCount.toString(), StatusError, Modifier.weight(1f))
                MetricChip("Security", project.securityCount.toString(), StatusPurple, Modifier.weight(1f))
                MetricChip("Warn", project.warningCount.toString(), StatusWarning, Modifier.weight(1f))
                MetricChip("Files", project.fileCount.toString(), StatusInfo, Modifier.weight(1f))
            }

            HorizontalDivider(color = NavyOutline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "SDK ${project.minSdk}/${project.targetSdk}/${project.compileSdk} • ${formatBytes(project.totalSizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = SlateSecondary
                )
                Text(
                    text = "Gradle ${project.gradleVersion}",
                    style = MaterialTheme.typography.labelSmall,
                    color = ElectricBlueBright,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun SupportedTypesStrip() {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = NavySurface,
        border = BorderStroke(1.dp, NavyOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Archive, contentDescription = null, tint = ElectricBlueBright, modifier = Modifier.size(18.dp))
                Text("Auto-Detected Project Engines", style = MaterialTheme.typography.titleSmall, color = PureWhite)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusPill("KOTLIN", StatusPurple)
                StatusPill("JAVA", StatusWarning)
                StatusPill("FLUTTER", StatusInfo)
                StatusPill("WEBVIEW", StatusSuccess)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.Shield, contentDescription = null, tint = StatusSuccess, modifier = Modifier.size(15.dp))
                Text(
                    text = "Zip-slip protection • Size limits • Secrets excluded from backups",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateSecondary
                )
            }
        }
    }
}
