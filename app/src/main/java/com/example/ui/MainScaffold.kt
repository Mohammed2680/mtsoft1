package com.example.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.AsyncOperationState
import com.example.data.model.ProjectRecord
import com.example.data.model.RemoteArtifactInfo
import com.example.data.model.StudioTab
import com.example.ui.screens.AiAssistantSheet
import com.example.ui.screens.BuildScreen
import com.example.ui.screens.DiagnosticsScreen
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.SigningAndVerifyScreen
import com.example.ui.screens.WorkspaceScreen
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricBlueBright
import com.example.ui.theme.NavyAbyss
import com.example.ui.theme.NavyBackground
import com.example.ui.theme.NavySurface
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateSecondary

@Composable
fun StudioApp(viewModel: StudioViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val buildHistory by viewModel.buildHistory.collectAsStateWithLifecycle()
    val snapshots by viewModel.fileSnapshots.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var pendingBackupProject by remember { mutableStateOf<ProjectRecord?>(null) }
    var uploadedKeystoreUri by remember { mutableStateOf<Uri?>(null) }
    var uploadedKeystoreName by remember { mutableStateOf<String?>(null) }
    var pendingUnsignedAabUri by remember { mutableStateOf<Uri?>(null) }
    var pendingRemoteArtifact by remember { mutableStateOf<RemoteArtifactInfo?>(null) }

    val selectedProject = projects.firstOrNull { it.id == state.selectedProjectId }

    LaunchedEffect(Unit) {
        viewModel.toastMessage.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Return to Workspace on system back when viewing a secondary tab
    BackHandler(enabled = state.activeTab != StudioTab.WORKSPACE) {
        viewModel.setTab(StudioTab.WORKSPACE)
    }

    // Zero-permission Storage Access Framework launchers
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importZip(uri)
    }

    val backupCreator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val project = pendingBackupProject
        if (uri != null && project != null) {
            viewModel.exportProjectBackup(project, uri)
        }
        pendingBackupProject = null
    }

    val ciBundleCreator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.exportCiBuildBundle(uri)
    }

    val keystoreCreator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-pkcs12")) { uri ->
        if (uri != null) viewModel.saveActiveKeystoreToUri(uri)
    }

    val keystorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            uploadedKeystoreUri = uri
            uploadedKeystoreName = runCatching {
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (c.moveToFirst() && idx >= 0) c.getString(idx) else null
                }
            }.getOrNull() ?: "selected.p12"
        }
    }

    val artifactPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.verifyArtifactFromUri(uri)
    }

    val signedAabCreator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { destUri ->
        val srcUri = pendingUnsignedAabUri
        if (destUri != null && srcUri != null) {
            viewModel.signArchiveAndVerify(srcUri, destUri)
        }
        pendingUnsignedAabUri = null
    }

    val unsignedAabPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pendingUnsignedAabUri = uri
            val projectSlug = selectedProject?.name?.replace(Regex("[^a-zA-Z0-9_-]"), "-") ?: "app"
            signedAabCreator.launch("$projectSlug-release-signed.aab")
        }
    }

    val workerServerCreator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.exportWorkerServerZip(uri)
    }

    val remoteArtifactCreator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { destUri ->
        val art = pendingRemoteArtifact
        if (destUri != null && art != null) {
            viewModel.downloadAndVerifyRemoteArtifact(art, destUri)
        }
        pendingRemoteArtifact = null
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(NavyBackground)) {
        val useRail = maxWidth >= 680.dp

        Scaffold(
            containerColor = NavyBackground,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = NavySurface) {
                        StudioTab.entries.forEach { tab ->
                            val selected = state.activeTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.setTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label, maxLines = 1) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = PureWhite,
                                    selectedTextColor = ElectricBlueBright,
                                    indicatorColor = ElectricBlue.copy(alpha = 0.28f),
                                    unselectedIconColor = SlateSecondary,
                                    unselectedTextColor = SlateSecondary
                                ),
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = NavySurface) {
                        StudioTab.entries.forEach { tab ->
                            val selected = state.activeTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.setTab(tab) },
                                icon = { Icon(tabIcon(tab, selected), contentDescription = tab.label) },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("rail_${tab.name.lowercase()}")
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    when (state.activeTab) {
                        StudioTab.WORKSPACE -> WorkspaceScreen(
                            sessionInfo = state.sessionInfo,
                            projects = projects,
                            selectedProjectId = state.selectedProjectId,
                            onUploadZip = {
                                zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                            },
                            onImportGit = { url, branch -> viewModel.importGitRepository(url, branch) },
                            onSelectProject = { viewModel.selectProject(it, switchToIssues = true) },
                            onReanalyzeProject = { viewModel.reanalyzeSelectedProject() },
                            onBackupProject = { project ->
                                pendingBackupProject = project
                                backupCreator.launch("${project.name}-backup.zip")
                            },
                            onDeleteProject = { viewModel.deleteProject(it) },
                            onWipeSession = { viewModel.wipeAnonymousSession() }
                        )

                        StudioTab.DIAGNOSTICS -> DiagnosticsScreen(
                            project = selectedProject,
                            diagnostics = diagnostics,
                            filter = state.diagnosticFilter,
                            searchQuery = state.diagnosticSearch,
                            onFilterChange = viewModel::setDiagnosticFilter,
                            onSearchChange = viewModel::setDiagnosticSearch,
                            onRescan = viewModel::reanalyzeSelectedProject,
                            onOpenInEditor = { diag -> viewModel.openFile(diag.filePath, diag.line, switchToEditor = true) },
                            onAskAi = viewModel::openAiAssistant
                        )

                        StudioTab.EDITOR -> EditorScreen(
                            project = selectedProject,
                            editor = state.editor,
                            snapshots = snapshots,
                            onOpenFile = { path, line -> viewModel.openFile(path, line, switchToEditor = true) },
                            onContentChange = viewModel::updateEditorContent,
                            onSave = viewModel::saveOpenFile,
                            onToggleDiff = viewModel::toggleDiffMode,
                            onSearchChange = viewModel::searchInProject,
                            onRestoreSnapshot = viewModel::restoreSnapshot
                        )

                        StudioTab.BUILD -> BuildScreen(
                            project = selectedProject,
                            buildConfig = state.buildConfig,
                            activeKeystore = state.activeKeystore,
                            buildLogs = state.buildLogs,
                            buildHistory = buildHistory,
                            workerHealth = state.workerHealth,
                            remoteArtifacts = state.remoteArtifacts,
                            isBuildRunning = state.isBuildRunning,
                            onTargetChange = viewModel::updateBuildTarget,
                            onModuleChange = viewModel::updateBuildModule,
                            onFlagsChange = viewModel::updateBuildFlags,
                            onWorkerUrlChange = viewModel::updateRemoteWorkerUrl,
                            onCheckWorkerHealth = viewModel::checkWorkerHealth,
                            onExportWorkerServer = {
                                workerServerCreator.launch("release-studio-worker.zip")
                            },
                            onExportCiBundle = {
                                val name = selectedProject?.name ?: "android-project"
                                ciBundleCreator.launch("$name-release-bundle.zip")
                            },
                            onDispatchWorkerBuild = viewModel::runRemoteWorkerBuild,
                            onDownloadArtifact = { art ->
                                pendingRemoteArtifact = art
                                remoteArtifactCreator.launch(art.fileName)
                            },
                            onCopiedNotice = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )

                        StudioTab.SIGN_VERIFY -> SigningAndVerifyScreen(
                            section = state.signVerifySection,
                            selectedProject = selectedProject,
                            playAuditReport = state.playAuditReport,
                            activeKeystore = state.activeKeystore,
                            verificationResult = state.verificationResult,
                            pendingUploadedKeystoreUri = uploadedKeystoreUri,
                            pendingUploadedKeystoreName = uploadedKeystoreName,
                            onSectionChange = viewModel::setSignVerifySection,
                            onGenerateKeystore = viewModel::generateKeystore,
                            onPickExistingKeystore = {
                                keystorePicker.launch(arrayOf("*/*"))
                            },
                            onUnlockUploadedKeystore = { alias, storePass, keyPass ->
                                uploadedKeystoreUri?.let { uri ->
                                    viewModel.inspectExistingKeystore(uri, alias, storePass, keyPass)
                                }
                            },
                            onDownloadKeystore = {
                                val fileName = state.activeKeystore?.displayName ?: "release-upload.p12"
                                keystoreCreator.launch(fileName)
                            },
                            onSignAabBundle = {
                                unsignedAabPicker.launch(arrayOf("*/*"))
                            },
                            onClearKeystore = {
                                uploadedKeystoreUri = null
                                uploadedKeystoreName = null
                                viewModel.clearActiveKeystore()
                            },
                            onRefreshPlayAudit = { viewModel.refreshPlayAudit() },
                            onBumpVersion = viewModel::bumpProjectVersion,
                            onInjectSigningConfig = viewModel::injectSigningConfig,
                            onGenerateProguard = viewModel::generateProguardTemplate,
                            onGenerateKeyProps = viewModel::generateKeyPropertiesExample,
                            onExportReleaseKit = {
                                val name = selectedProject?.name ?: "android-project"
                                ciBundleCreator.launch("$name-play-release-kit.zip")
                            },
                            onOpenProjectFile = { path, line ->
                                viewModel.openFile(path, line, switchToEditor = true)
                            },
                            onPickArtifactToVerify = {
                                artifactPicker.launch(arrayOf("*/*"))
                            },
                            onCopyText = { label, _ ->
                                scope.launch {
                                    snackbarHostState.showSnackbar("Copied $label fingerprint")
                                }
                            }
                        )
                    }
                }
            }
        }

        // Busy overlay for active file/network/crypto operations
        when (val op = state.operationState) {
            is AsyncOperationState.Working -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(NavyAbyss.copy(alpha = 0.72f))
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = NavySurface
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = ElectricBlueBright)
                            Spacer(Modifier.width(14.dp))
                            Text(op.label, style = MaterialTheme.typography.titleSmall, color = PureWhite)
                        }
                    }
                }
            }

            is AsyncOperationState.Error -> {
                AlertDialog(
                    onDismissRequest = viewModel::clearOperationError,
                    title = { Text("Operation Failed") },
                    text = { Text(op.message, color = SlateSecondary) },
                    confirmButton = {
                        TextButton(onClick = viewModel::clearOperationError) {
                            Text("OK")
                        }
                    }
                )
            }

            AsyncOperationState.Idle -> Unit
        }

        // AI Error Assistant Modal
        state.aiTargetDiagnostic?.let { diag ->
            AiAssistantSheet(
                diagnostic = diag,
                response = state.aiResponse,
                isWorking = state.isAiWorking,
                isPlaceholderMode = state.isAiPlaceholderMode,
                onDismiss = viewModel::dismissAiAssistant,
                onExplain = viewModel::runAiExplain,
                onSuggestFix = viewModel::runAiSuggestFix,
                onApproveAndApplyFix = viewModel::applyApprovedAiFix
            )
        }
    }
}

private fun tabIcon(tab: StudioTab, selected: Boolean) = when (tab) {
    StudioTab.WORKSPACE -> if (selected) Icons.Rounded.FolderZip else Icons.Outlined.FolderZip
    StudioTab.DIAGNOSTICS -> if (selected) Icons.Rounded.BugReport else Icons.Outlined.BugReport
    StudioTab.EDITOR -> if (selected) Icons.Rounded.Code else Icons.Outlined.Code
    StudioTab.BUILD -> if (selected) Icons.Rounded.Build else Icons.Outlined.Build
    StudioTab.SIGN_VERIFY -> if (selected) Icons.Rounded.VerifiedUser else Icons.Outlined.VerifiedUser
}
