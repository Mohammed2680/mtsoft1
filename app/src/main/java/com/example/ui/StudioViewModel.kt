package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.StudioDatabase
import com.example.data.model.AiAssistantResponse
import com.example.data.model.ArtifactVerificationResult
import com.example.data.model.AsyncOperationState
import com.example.data.model.BuildConfigState
import com.example.data.model.BuildHistoryRecord
import com.example.data.model.BuildLogEntry
import com.example.data.model.BuildLogLevel
import com.example.data.model.BuildTarget
import com.example.data.model.DiagnosticRecord
import com.example.data.model.DiagnosticSeverity
import com.example.data.model.FileSnapshot
import com.example.data.model.KeystoreIdentity
import com.example.data.model.PlayConsoleAuditReport
import com.example.data.model.ProjectFileNode
import com.example.data.model.ProjectRecord
import com.example.data.model.RemoteArtifactInfo
import com.example.data.model.SearchHit
import com.example.data.model.SessionInfo
import com.example.data.model.SignVerifySection
import com.example.data.model.StudioTab
import com.example.data.model.WorkerHealthStatus
import com.example.data.repository.StudioRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class EditorState(
    val fileTree: List<ProjectFileNode> = emptyList(),
    val openFilePath: String? = null,
    val originalContent: String = "",
    val currentContent: String = "",
    val isDirty: Boolean = false,
    val highlightedLine: Int? = null,
    val isDiffMode: Boolean = false,
    val searchQuery: String = "",
    val searchHits: List<SearchHit> = emptyList()
)

data class StudioUiState(
    val activeTab: StudioTab = StudioTab.WORKSPACE,
    val signVerifySection: SignVerifySection = SignVerifySection.SIGNING,
    val sessionInfo: SessionInfo,
    val selectedProjectId: String? = null,
    val operationState: AsyncOperationState = AsyncOperationState.Idle,
    val diagnosticFilter: DiagnosticSeverity? = null,
    val diagnosticSearch: String = "",
    val editor: EditorState = EditorState(),
    val buildConfig: BuildConfigState = BuildConfigState(),
    val buildLogs: List<BuildLogEntry> = emptyList(),
    val isBuildRunning: Boolean = false,
    val workerHealth: WorkerHealthStatus = WorkerHealthStatus.Idle,
    val remoteArtifacts: List<RemoteArtifactInfo> = emptyList(),
    val activeKeystore: KeystoreIdentity? = null,
    val pendingKeystoreBytesUriToSave: Boolean = false,
    val verificationResult: ArtifactVerificationResult? = null,
    val playAuditReport: PlayConsoleAuditReport? = null,
    val aiTargetDiagnostic: DiagnosticRecord? = null,
    val aiResponse: AiAssistantResponse? = null,
    val isAiWorking: Boolean = false,
    val isAiPlaceholderMode: Boolean = true
)

@OptIn(ExperimentalCoroutinesApi::class)
class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = StudioRepository(
        context = application.applicationContext,
        dao = StudioDatabase.getInstance(application.applicationContext).studioDao()
    )

    private val sessionFlow = MutableStateFlow(repo.getSession())

    private val _uiState = MutableStateFlow(
        StudioUiState(
            sessionInfo = sessionFlow.value,
            isAiPlaceholderMode = repo.aiAssistant.isPlaceholderMode
        )
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    val projects: StateFlow<List<ProjectRecord>> = sessionFlow
        .flatMapLatest { repo.observeProjects(it.sessionId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val selectedProjectIdFlow = MutableStateFlow<String?>(null)

    val diagnostics: StateFlow<List<DiagnosticRecord>> = selectedProjectIdFlow
        .flatMapLatest { id -> if (id != null) repo.observeDiagnostics(id) else flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val buildHistory: StateFlow<List<BuildHistoryRecord>> = selectedProjectIdFlow
        .flatMapLatest { id -> if (id != null) repo.observeBuildHistory(id) else flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val openFilePairFlow = MutableStateFlow<Pair<String, String>?>(null)
    val fileSnapshots: StateFlow<List<FileSnapshot>> = openFilePairFlow
        .flatMapLatest { pair ->
            if (pair != null) repo.observeSnapshots(pair.first, pair.second) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            repo.cleanupExpiredProjects()
        }
        viewModelScope.launch {
            projects.collect { list ->
                val currentId = _uiState.value.selectedProjectId
                if (currentId == null && list.isNotEmpty()) {
                    selectProject(list.first())
                } else if (currentId != null && list.none { it.id == currentId }) {
                    val next = list.firstOrNull()
                    if (next != null) {
                        selectProject(next)
                    } else {
                        selectedProjectIdFlow.value = null
                        openFilePairFlow.value = null
                        _uiState.update { it.copy(selectedProjectId = null, editor = EditorState()) }
                    }
                }
            }
        }
    }

    fun setTab(tab: StudioTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun setSignVerifySection(section: SignVerifySection) {
        _uiState.update { it.copy(signVerifySection = section) }
    }

    fun clearOperationError() {
        _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
    }

    fun selectProject(project: ProjectRecord, switchToIssues: Boolean = false) {
        selectedProjectIdFlow.value = project.id
        _uiState.update {
            it.copy(
                selectedProjectId = project.id,
                activeTab = if (switchToIssues) StudioTab.DIAGNOSTICS else it.activeTab,
                buildConfig = it.buildConfig.copy(
                    selectedModule = project.modules.firstOrNull() ?: "app"
                ),
                editor = EditorState()
            )
        }
        loadFileTree(project)
        refreshPlayAudit(project)
    }

    fun refreshPlayAudit(projectOverride: ProjectRecord? = null) {
        val project = projectOverride ?: currentProject() ?: run {
            _uiState.update { it.copy(playAuditReport = null) }
            return
        }
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) {
                repo.auditPlayConsole(project, _uiState.value.activeKeystore)
            }
            _uiState.update { it.copy(playAuditReport = report) }
        }
    }

    private fun loadFileTree(project: ProjectRecord) {
        viewModelScope.launch {
            val tree = withContext(Dispatchers.IO) {
                repo.getFileTree(project.workspacePath)
            }
            _uiState.update { it.copy(editor = it.editor.copy(fileTree = tree)) }
        }
    }

    fun importZip(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Extracting & analyzing ZIP…")) }
            try {
                val project = withContext(Dispatchers.IO) { repo.importZip(uri) }
                _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
                selectProject(project, switchToIssues = true)
                _toastMessage.tryEmit("Imported ${project.name} (${project.projectType.displayName})")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Failed to import ZIP."))
                }
            }
        }
    }

    fun importGitRepository(url: String, branch: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Downloading Git archive…")) }
            try {
                val project = withContext(Dispatchers.IO) { repo.importGit(url, branch) }
                _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
                selectProject(project, switchToIssues = true)
                _toastMessage.tryEmit("Imported ${project.name} from Git")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Git import failed."))
                }
            }
        }
    }

    fun reanalyzeSelectedProject() {
        val project = currentProject() ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Re-running diagnostics…")) }
            try {
                val updated = withContext(Dispatchers.IO) { repo.reanalyzeProject(project) }
                _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
                loadFileTree(updated)
                refreshPlayAudit(updated)
                _toastMessage.tryEmit("Analysis complete: ${updated.errorCount} errors, ${updated.securityCount} security")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Analysis failed."))
                }
            }
        }
    }

    fun deleteProject(project: ProjectRecord) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.deleteProject(project) }
            _toastMessage.tryEmit("Deleted ${project.name} and its isolated workspace")
        }
    }

    fun wipeAnonymousSession() {
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Wiping session workspace…")) }
            val newSession = withContext(Dispatchers.IO) { repo.wipeAnonymousSession() }
            sessionFlow.value = newSession
            selectedProjectIdFlow.value = null
            openFilePairFlow.value = null
            _uiState.update {
                it.copy(
                    sessionInfo = newSession,
                    selectedProjectId = null,
                    editor = EditorState(),
                    activeKeystore = null,
                    verificationResult = null,
                    buildLogs = emptyList(),
                    operationState = AsyncOperationState.Idle,
                    activeTab = StudioTab.WORKSPACE
                )
            }
            _toastMessage.tryEmit("New anonymous session started (${newSession.shortId})")
        }
    }

    fun exportProjectBackup(project: ProjectRecord, uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Packaging backup ZIP…")) }
            try {
                withContext(Dispatchers.IO) { repo.exportBackupZip(project, uri) }
                _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
                _toastMessage.tryEmit("Backup saved (signing keys excluded)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Backup export failed."))
                }
            }
        }
    }

    // --- Diagnostics Filters ---
    fun setDiagnosticFilter(severity: DiagnosticSeverity?) {
        _uiState.update { it.copy(diagnosticFilter = severity) }
    }

    fun setDiagnosticSearch(query: String) {
        _uiState.update { it.copy(diagnosticSearch = query) }
    }

    // --- Editor ---
    fun openFile(relativePath: String, jumpToLine: Int? = null, switchToEditor: Boolean = true) {
        val project = currentProject() ?: return
        viewModelScope.launch {
            try {
                val (content, original) = withContext(Dispatchers.IO) {
                    val text = repo.readFile(project.workspacePath, relativePath)
                    val orig = repo.ensureOriginalSnapshot(project.id, relativePath, text)
                    text to orig
                }
                openFilePairFlow.value = project.id to relativePath
                _uiState.update {
                    it.copy(
                        activeTab = if (switchToEditor) StudioTab.EDITOR else it.activeTab,
                        editor = it.editor.copy(
                            openFilePath = relativePath,
                            originalContent = original,
                            currentContent = content,
                            isDirty = false,
                            highlightedLine = jumpToLine,
                            isDiffMode = false
                        )
                    )
                }
            } catch (e: Exception) {
                _toastMessage.tryEmit(e.localizedMessage ?: "Could not open file.")
            }
        }
    }

    fun updateEditorContent(newContent: String) {
        _uiState.update {
            it.copy(
                editor = it.editor.copy(
                    currentContent = newContent,
                    isDirty = true
                )
            )
        }
    }

    fun toggleDiffMode() {
        _uiState.update { it.copy(editor = it.editor.copy(isDiffMode = !it.editor.isDiffMode)) }
    }

    fun saveOpenFile() {
        val project = currentProject() ?: return
        val path = _uiState.value.editor.openFilePath ?: return
        val content = _uiState.value.editor.currentContent
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Saving & re-analyzing…")) }
            try {
                withContext(Dispatchers.IO) {
                    repo.saveFileAndReanalyze(project, path, content)
                }
                _uiState.update {
                    it.copy(
                        operationState = AsyncOperationState.Idle,
                        editor = it.editor.copy(isDirty = false)
                    )
                }
                refreshPlayAudit()
                _toastMessage.tryEmit("Saved & re-analyzed ${path.substringAfterLast('/')}")
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Failed to save file."))
                }
            }
        }
    }

    fun restoreSnapshot(snapshot: FileSnapshot) {
        val project = currentProject() ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    repo.saveFileAndReanalyze(
                        project,
                        snapshot.relativePath,
                        snapshot.content,
                        snapshotLabel = "Restored snapshot"
                    )
                }
                _uiState.update {
                    it.copy(
                        editor = it.editor.copy(
                            currentContent = snapshot.content,
                            isDirty = false,
                            isDiffMode = false
                        )
                    )
                }
                _toastMessage.tryEmit("Restored ${snapshot.label}")
            } catch (e: Exception) {
                _toastMessage.tryEmit(e.localizedMessage ?: "Restore failed.")
            }
        }
    }

    fun searchInProject(query: String) {
        _uiState.update { it.copy(editor = it.editor.copy(searchQuery = query)) }
        val project = currentProject() ?: return
        if (query.trim().length < 2) {
            _uiState.update { it.copy(editor = it.editor.copy(searchHits = emptyList())) }
            return
        }
        viewModelScope.launch {
            val hits = withContext(Dispatchers.IO) {
                repo.searchProject(project.workspacePath, query)
            }
            _uiState.update { it.copy(editor = it.editor.copy(searchHits = hits)) }
        }
    }

    // --- AI Error Assistant ---
    fun openAiAssistant(diagnostic: DiagnosticRecord) {
        _uiState.update {
            it.copy(
                aiTargetDiagnostic = diagnostic,
                aiResponse = null,
                isAiWorking = false
            )
        }
    }

    fun dismissAiAssistant() {
        _uiState.update { it.copy(aiTargetDiagnostic = null, aiResponse = null, isAiWorking = false) }
    }

    fun runAiExplain() {
        val diagnostic = _uiState.value.aiTargetDiagnostic ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isAiWorking = true) }
            try {
                val res = withContext(Dispatchers.IO) {
                    repo.explainDiagnostic(currentProject(), diagnostic)
                }
                _uiState.update { it.copy(isAiWorking = false, aiResponse = res) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isAiWorking = false) }
                _toastMessage.tryEmit(e.localizedMessage ?: "AI assistant failed.")
            }
        }
    }

    fun runAiSuggestFix() {
        val diagnostic = _uiState.value.aiTargetDiagnostic ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isAiWorking = true) }
            try {
                val res = withContext(Dispatchers.IO) {
                    repo.suggestDiagnosticFix(currentProject(), diagnostic)
                }
                _uiState.update { it.copy(isAiWorking = false, aiResponse = res) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isAiWorking = false) }
                _toastMessage.tryEmit(e.localizedMessage ?: "Could not generate fix suggestion.")
            }
        }
    }

    fun applyApprovedAiFix() {
        val project = currentProject() ?: return
        val diagnostic = _uiState.value.aiTargetDiagnostic ?: return
        val replacement = _uiState.value.aiResponse?.suggestedLineReplacement ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isAiWorking = true) }
            try {
                withContext(Dispatchers.IO) {
                    repo.applyLineFix(project, diagnostic, replacement)
                }
                _uiState.update { it.copy(isAiWorking = false, aiTargetDiagnostic = null, aiResponse = null) }
                if (_uiState.value.editor.openFilePath == diagnostic.filePath) {
                    openFile(diagnostic.filePath, diagnostic.line, switchToEditor = false)
                }
                refreshPlayAudit()
                _toastMessage.tryEmit("Fix applied & ${diagnostic.fileName} re-analyzed")
            } catch (e: Exception) {
                _uiState.update { it.copy(isAiWorking = false) }
                _toastMessage.tryEmit(e.localizedMessage ?: "Could not apply patch.")
            }
        }
    }

    // --- Build System ---
    fun updateBuildTarget(target: BuildTarget) {
        _uiState.update { it.copy(buildConfig = it.buildConfig.copy(target = target)) }
    }

    fun updateBuildModule(module: String) {
        _uiState.update { it.copy(buildConfig = it.buildConfig.copy(selectedModule = module)) }
    }

    fun updateBuildFlags(minify: Boolean, shrink: Boolean, lint: Boolean, clean: Boolean) {
        _uiState.update {
            it.copy(
                buildConfig = it.buildConfig.copy(
                    minifyEnabled = minify,
                    shrinkResources = shrink,
                    runLintCheck = lint,
                    cleanBuild = clean
                )
            )
        }
    }

    fun updateRemoteWorkerUrl(url: String) {
        _uiState.update { it.copy(buildConfig = it.buildConfig.copy(remoteWorkerUrl = url)) }
    }

    fun exportCiBuildBundle(uri: Uri) {
        val project = currentProject() ?: return
        val config = _uiState.value.buildConfig
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Exporting CI build bundle…")) }
            try {
                withContext(Dispatchers.IO) { repo.exportCiBundleZip(project, config, uri) }
                appendBuildLog(BuildLogLevel.SUCCESS, "Exported CI build bundle with GitHub Actions workflow & release report.")
                _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
                _toastMessage.tryEmit("CI build bundle exported")
            } catch (e: Exception) {
                appendBuildLog(BuildLogLevel.ERROR, "Bundle export failed: ${e.localizedMessage}")
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Export failed."))
                }
            }
        }
    }

    fun checkWorkerHealth() {
        val url = _uiState.value.buildConfig.remoteWorkerUrl
        viewModelScope.launch {
            _uiState.update { it.copy(workerHealth = WorkerHealthStatus.Checking) }
            val status = withContext(Dispatchers.IO) { repo.checkWorkerHealth(url) }
            _uiState.update { it.copy(workerHealth = status) }
            when (status) {
                is WorkerHealthStatus.Online -> _toastMessage.tryEmit("Virtual build server online (${status.latencyMs} ms)")
                is WorkerHealthStatus.Offline -> _toastMessage.tryEmit("Server offline: ${status.reason.take(60)}")
                else -> Unit
            }
        }
    }

    fun exportWorkerServerZip(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Exporting Docker build server…")) }
            try {
                withContext(Dispatchers.IO) { repo.exportWorkerServerZip(uri) }
                _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
                appendBuildLog(BuildLogLevel.SUCCESS, "Exported release-studio-worker.zip (Dockerfile, docker-compose.yml, server.js, start.sh).")
                _toastMessage.tryEmit("Docker build server package saved")
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Export failed."))
                }
            }
        }
    }

    fun downloadAndVerifyRemoteArtifact(artifact: RemoteArtifactInfo, destUri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Downloading & verifying ${artifact.fileName}…")) }
            try {
                val verification = withContext(Dispatchers.IO) {
                    repo.downloadAndVerifyRemoteArtifact(artifact, destUri)
                }
                _uiState.update {
                    it.copy(
                        verificationResult = verification,
                        activeTab = StudioTab.SIGN_VERIFY,
                        signVerifySection = SignVerifySection.VERIFY,
                        operationState = AsyncOperationState.Idle
                    )
                }
                _toastMessage.tryEmit(if (verification.isVerified) "Downloaded & VERIFIED" else "Downloaded — review verification issues")
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Download failed."))
                }
            }
        }
    }

    fun runRemoteWorkerBuild() {
        val project = currentProject() ?: return
        val config = _uiState.value.buildConfig
        if (config.remoteWorkerUrl.isBlank()) {
            appendBuildLog(
                BuildLogLevel.WARN,
                "No build server URL connected. Export the Docker Build Server ZIP above, run 'docker compose up -d --build', then enter its URL."
            )
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBuildRunning = true, buildLogs = emptyList(), remoteArtifacts = emptyList()) }
            try {
                withContext(Dispatchers.IO) {
                    repo.dispatchRemoteBuild(
                        project = project,
                        config = config,
                        onLog = { entry -> appendBuildLog(entry.level, entry.message) },
                        onArtifactFound = { info ->
                            _uiState.update { it.copy(remoteArtifacts = it.remoteArtifacts + info) }
                        }
                    )
                }
            } finally {
                _uiState.update { it.copy(isBuildRunning = false) }
            }
        }
    }

    private fun appendBuildLog(level: BuildLogLevel, message: String) {
        val entry = BuildLogEntry(timeFmt.format(Date()), level, message)
        _uiState.update { it.copy(buildLogs = (it.buildLogs + entry).takeLast(250)) }
    }

    // --- Signing & Verification ---
    fun generateKeystore(
        alias: String,
        storePassword: String,
        keyPassword: String,
        commonName: String,
        organization: String,
        countryCode: String,
        validityYears: Int
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Generating RSA-2048 PKCS12 keystore…")) }
            try {
                val identity = withContext(Dispatchers.IO) {
                    repo.generateKeystore(
                        alias = alias,
                        storePassword = storePassword.toCharArray(),
                        keyPassword = keyPassword.toCharArray(),
                        cn = commonName,
                        org = organization,
                        country = countryCode,
                        validityYears = validityYears
                    )
                }
                _uiState.update {
                    it.copy(
                        activeKeystore = identity,
                        operationState = AsyncOperationState.Idle
                    )
                }
                refreshPlayAudit()
                _toastMessage.tryEmit("Keystore created — download it to keep your signing identity")
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Keystore generation failed."))
                }
            }
        }
    }

    fun inspectExistingKeystore(uri: Uri, alias: String, storePassword: String, keyPassword: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Validating keystore in memory…")) }
            try {
                val identity = withContext(Dispatchers.IO) {
                    repo.inspectKeystore(uri, alias, storePassword.toCharArray(), keyPassword.toCharArray())
                }
                _uiState.update {
                    it.copy(
                        activeKeystore = identity,
                        operationState = AsyncOperationState.Idle
                    )
                }
                refreshPlayAudit()
                _toastMessage.tryEmit("Keystore verified: ${identity.alias}")
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Could not unlock keystore."))
                }
            }
        }
    }

    fun saveActiveKeystoreToUri(uri: Uri) {
        val bytes = _uiState.value.activeKeystore?.rawBytes ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repo.writeKeystoreBytes(uri, bytes) }
                _toastMessage.tryEmit("Keystore downloaded securely")
            } catch (e: Exception) {
                _toastMessage.tryEmit(e.localizedMessage ?: "Could not save keystore.")
            }
        }
    }

    fun clearActiveKeystore() {
        _uiState.update { it.copy(activeKeystore = null) }
        refreshPlayAudit()
    }

    fun bumpProjectVersion() {
        val project = currentProject() ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Bumping versionCode…")) }
            try {
                val (updated, summary) = withContext(Dispatchers.IO) { repo.bumpProjectVersion(project) }
                _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
                refreshPlayAudit(updated)
                _toastMessage.tryEmit(summary)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Version bump failed."))
                }
            }
        }
    }

    fun injectSigningConfig() {
        val project = currentProject() ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Injecting release signingConfigs…")) }
            try {
                val (updated, summary) = withContext(Dispatchers.IO) { repo.injectSigningConfig(project) }
                _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
                loadFileTree(updated)
                refreshPlayAudit(updated)
                _toastMessage.tryEmit(summary)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Could not inject signingConfigs."))
                }
            }
        }
    }

    fun generateProguardTemplate() {
        val project = currentProject() ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Generating ProGuard rules…")) }
            try {
                val (updated, summary) = withContext(Dispatchers.IO) { repo.generateProguardRules(project) }
                _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
                loadFileTree(updated)
                refreshPlayAudit(updated)
                _toastMessage.tryEmit(summary)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "ProGuard generation failed."))
                }
            }
        }
    }

    fun generateKeyPropertiesExample() {
        val project = currentProject() ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Creating key.properties.example…")) }
            try {
                val (updated, summary) = withContext(Dispatchers.IO) { repo.generateKeyPropertiesExample(project) }
                _uiState.update { it.copy(operationState = AsyncOperationState.Idle) }
                loadFileTree(updated)
                refreshPlayAudit(updated)
                _toastMessage.tryEmit(summary)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Template generation failed."))
                }
            }
        }
    }

    fun signArchiveAndVerify(sourceUri: Uri, destUri: Uri) {
        val identity = _uiState.value.activeKeystore ?: run {
            _toastMessage.tryEmit("Generate or unlock a PKCS12 keystore first.")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Signing & verifying bundle…")) }
            try {
                val (signedCount, verification) = withContext(Dispatchers.IO) {
                    repo.signArchiveAndVerify(sourceUri, destUri, identity)
                }
                _uiState.update {
                    it.copy(
                        verificationResult = verification,
                        signVerifySection = SignVerifySection.VERIFY,
                        operationState = AsyncOperationState.Idle
                    )
                }
                _toastMessage.tryEmit(
                    if (verification.isVerified) {
                        "Signed $signedCount entries & VERIFIED"
                    } else {
                        "Signed $signedCount entries — check verification report"
                    }
                )
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Artifact signing failed."))
                }
            }
        }
    }

    fun verifyArtifactFromUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(operationState = AsyncOperationState.Working("Verifying artifact & certificate…")) }
            try {
                val result = withContext(Dispatchers.IO) { repo.verifyArtifact(uri) }
                _uiState.update {
                    it.copy(
                        verificationResult = result,
                        operationState = AsyncOperationState.Idle
                    )
                }
                _toastMessage.tryEmit(if (result.isVerified) "Artifact VERIFIED" else "Verification found issues")
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(operationState = AsyncOperationState.Error(e.localizedMessage ?: "Verification failed."))
                }
            }
        }
    }

    fun currentProject(): ProjectRecord? {
        val id = _uiState.value.selectedProjectId ?: return null
        return projects.value.firstOrNull { it.id == id }
    }
}
