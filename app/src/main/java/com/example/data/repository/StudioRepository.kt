package com.example.data.repository

import android.content.Context
import android.net.Uri
import com.example.data.engine.AabJarSigner
import com.example.data.engine.ArtifactVerifier
import com.example.data.engine.BuildWorkerBundleGenerator
import com.example.data.engine.GitImporter
import com.example.data.engine.ImportedWorkspace
import com.example.data.engine.KeystoreManager
import com.example.data.engine.PlayConsoleAuditor
import com.example.data.engine.ProjectAnalyzer
import com.example.data.engine.ReleasePrepManager
import com.example.data.engine.RemoteBuildClient
import com.example.data.engine.WorkspaceManager
import com.example.data.local.BuildHistoryEntity
import com.example.data.local.DiagnosticEntity
import com.example.data.local.FileSnapshotEntity
import com.example.data.local.ProjectEntity
import com.example.data.local.StudioDao
import com.example.data.model.AiAssistantResponse
import com.example.data.model.ArtifactVerificationResult
import com.example.data.model.BuildConfigState
import com.example.data.model.BuildHistoryRecord
import com.example.data.model.BuildLogEntry
import com.example.data.model.DiagnosticCategory
import com.example.data.model.DiagnosticRecord
import com.example.data.model.DiagnosticSeverity
import com.example.data.model.FileSnapshot
import com.example.data.model.KeystoreIdentity
import com.example.data.model.PlayConsoleAuditReport
import com.example.data.model.ProjectFileNode
import com.example.data.model.ProjectRecord
import com.example.data.model.ProjectType
import com.example.data.model.RemoteArtifactInfo
import com.example.data.model.SearchHit
import com.example.data.model.SessionInfo
import com.example.data.model.WorkerHealthStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.OutputStream
import java.util.UUID

class StudioRepository(
    private val context: Context,
    private val dao: StudioDao,
    val workspaceManager: WorkspaceManager = WorkspaceManager(context),
    private val gitImporter: GitImporter = GitImporter(),
    private val analyzer: ProjectAnalyzer = ProjectAnalyzer(),
    private val keystoreManager: KeystoreManager = KeystoreManager(),
    private val artifactVerifier: ArtifactVerifier = ArtifactVerifier(context),
    private val remoteBuildClient: RemoteBuildClient = RemoteBuildClient(),
    private val workerBundleGenerator: BuildWorkerBundleGenerator = BuildWorkerBundleGenerator(),
    private val playConsoleAuditor: PlayConsoleAuditor = PlayConsoleAuditor(),
    private val releasePrepManager: ReleasePrepManager = ReleasePrepManager(),
    private val aabJarSigner: AabJarSigner = AabJarSigner(),
    val aiAssistant: AiAssistantRepository = PlaceholderAiAssistantRepository()
) {
    fun getSession(): SessionInfo = workspaceManager.getOrCreateSession()

    fun observeProjects(sessionId: String): Flow<List<ProjectRecord>> =
        dao.observeProjects(sessionId).map { list -> list.map { it.toDomain() } }

    fun observeDiagnostics(projectId: String): Flow<List<DiagnosticRecord>> =
        dao.observeDiagnostics(projectId).map { list ->
            list.map { it.toDomain() }.sortedWith(
                compareByDescending<DiagnosticRecord> { it.severity.weight }
                    .thenBy { it.filePath }
                    .thenBy { it.line }
            )
        }

    fun observeSnapshots(projectId: String, relativePath: String): Flow<List<FileSnapshot>> =
        dao.observeSnapshots(projectId, relativePath).map { list -> list.map { it.toDomain() } }

    fun observeBuildHistory(projectId: String): Flow<List<BuildHistoryRecord>> =
        dao.observeBuildHistory(projectId).map { list -> list.map { it.toDomain() } }

    suspend fun cleanupExpiredProjects() {
        val session = getSession()
        val cutoff = System.currentTimeMillis() - session.retentionDays * 24L * 60L * 60L * 1000L
        val expired = dao.getExpiredProjects(session.sessionId, cutoff)
        expired.forEach { entity ->
            workspaceManager.deleteProjectWorkspace(entity.workspacePath)
            dao.deleteDiagnosticsForProject(entity.id)
            dao.deleteSnapshotsForProject(entity.id)
            dao.deleteBuildHistoryForProject(entity.id)
            dao.deleteProjectById(entity.id)
        }
    }

    suspend fun importZip(uri: Uri): ProjectRecord {
        val imported = workspaceManager.importZipFromUri(uri, "UploadedProject")
        return persistAndAnalyze(imported, sourceLabel = "ZIP Upload")
    }

    suspend fun importGit(url: String, branch: String): ProjectRecord {
        val imported = gitImporter.importRepository(url, branch, workspaceManager)
        val label = if (branch.isNotBlank()) "Git ($branch)" else "Git Import"
        return persistAndAnalyze(imported, sourceLabel = label)
    }

    private suspend fun persistAndAnalyze(imported: ImportedWorkspace, sourceLabel: String): ProjectRecord {
        val session = getSession()
        val diagnostics = analyzer.analyzeProject(imported.projectId, imported.rootDir.absolutePath)
        val now = System.currentTimeMillis()
        val entity = ProjectEntity(
            id = imported.projectId,
            sessionId = session.sessionId,
            name = imported.name,
            sourceLabel = sourceLabel,
            projectType = imported.projectType.name,
            workspacePath = imported.rootDir.absolutePath,
            packageName = imported.packageName,
            versionName = imported.versionName,
            versionCode = imported.versionCode,
            compileSdk = imported.compileSdk,
            targetSdk = imported.targetSdk,
            minSdk = imported.minSdk,
            agpVersion = imported.agpVersion,
            gradleVersion = imported.gradleVersion,
            modulesCsv = imported.modules.joinToString(","),
            fileCount = imported.fileCount,
            totalSizeBytes = imported.totalSizeBytes,
            errorCount = diagnostics.count { it.severity == DiagnosticSeverity.ERROR },
            securityCount = diagnostics.count { it.severity == DiagnosticSeverity.SECURITY },
            warningCount = diagnostics.count { it.severity == DiagnosticSeverity.WARNING },
            infoCount = diagnostics.count { it.severity == DiagnosticSeverity.INFO },
            importedAtMillis = now,
            lastAnalyzedAtMillis = now
        )
        dao.upsertProject(entity)
        dao.deleteDiagnosticsForProject(imported.projectId)
        if (diagnostics.isNotEmpty()) {
            dao.insertDiagnostics(diagnostics.map { it.toEntity() })
        }
        return entity.toDomain()
    }

    suspend fun reanalyzeProject(project: ProjectRecord): ProjectRecord {
        val meta = workspaceManager.detectProjectMetadata(java.io.File(project.workspacePath))
        val diagnostics = analyzer.analyzeProject(project.id, project.workspacePath)
        val now = System.currentTimeMillis()
        val updated = project.copy(
            projectType = meta.projectType,
            packageName = meta.packageName,
            versionName = meta.versionName,
            versionCode = meta.versionCode,
            compileSdk = meta.compileSdk,
            targetSdk = meta.targetSdk,
            minSdk = meta.minSdk,
            agpVersion = meta.agpVersion,
            gradleVersion = meta.gradleVersion,
            modules = meta.modules,
            fileCount = meta.fileCount,
            errorCount = diagnostics.count { it.severity == DiagnosticSeverity.ERROR },
            securityCount = diagnostics.count { it.severity == DiagnosticSeverity.SECURITY },
            warningCount = diagnostics.count { it.severity == DiagnosticSeverity.WARNING },
            infoCount = diagnostics.count { it.severity == DiagnosticSeverity.INFO },
            lastAnalyzedAtMillis = now
        )
        dao.upsertProject(updated.toEntity())
        dao.deleteDiagnosticsForProject(project.id)
        if (diagnostics.isNotEmpty()) {
            dao.insertDiagnostics(diagnostics.map { it.toEntity() })
        }
        return updated
    }

    suspend fun deleteProject(project: ProjectRecord) {
        workspaceManager.deleteProjectWorkspace(project.workspacePath)
        dao.deleteDiagnosticsForProject(project.id)
        dao.deleteSnapshotsForProject(project.id)
        dao.deleteBuildHistoryForProject(project.id)
        dao.deleteProjectById(project.id)
    }

    suspend fun wipeAnonymousSession(): SessionInfo {
        val oldSession = getSession()
        val newSession = workspaceManager.rotateAnonymousSession()
        // Old workspace directory is already removed; room records are strictly scoped by sessionId
        val cutoff = Long.MAX_VALUE
        dao.getExpiredProjects(oldSession.sessionId, cutoff).forEach {
            dao.deleteDiagnosticsForProject(it.id)
            dao.deleteSnapshotsForProject(it.id)
            dao.deleteBuildHistoryForProject(it.id)
            dao.deleteProjectById(it.id)
        }
        return newSession
    }

    fun getFileTree(workspacePath: String): List<ProjectFileNode> =
        workspaceManager.buildFileTree(workspacePath)

    fun readFile(workspacePath: String, relativePath: String): String =
        workspaceManager.readFileText(workspacePath, relativePath)

    fun searchProject(workspacePath: String, query: String): List<SearchHit> =
        workspaceManager.searchInProject(workspacePath, query)

    suspend fun ensureOriginalSnapshot(projectId: String, relativePath: String, content: String): String {
        val existing = dao.getOriginalSnapshot(projectId, relativePath)
        if (existing != null) return existing.content
        dao.insertSnapshot(
            FileSnapshotEntity(
                id = UUID.randomUUID().toString(),
                projectId = projectId,
                relativePath = relativePath,
                content = content,
                label = "Original imported version",
                savedAtMillis = System.currentTimeMillis() - 1000L
            )
        )
        return content
    }

    suspend fun saveFileAndReanalyze(
        project: ProjectRecord,
        relativePath: String,
        newContent: String,
        snapshotLabel: String = "Manual edit"
    ): ProjectRecord {
        val previous = runCatching { workspaceManager.readFileText(project.workspacePath, relativePath) }.getOrDefault(newContent)
        ensureOriginalSnapshot(project.id, relativePath, previous)
        workspaceManager.writeFileText(project.workspacePath, relativePath, newContent)
        dao.insertSnapshot(
            FileSnapshotEntity(
                id = UUID.randomUUID().toString(),
                projectId = project.id,
                relativePath = relativePath,
                content = newContent,
                label = snapshotLabel,
                savedAtMillis = System.currentTimeMillis()
            )
        )

        // Re-analyze the affected file immediately
        dao.deleteDiagnosticsForFile(project.id, relativePath)
        val fileDiags = analyzer.analyzeSingleFile(project.id, project.workspacePath, relativePath)
        if (fileDiags.isNotEmpty()) {
            dao.insertDiagnostics(fileDiags.map { it.toEntity() })
        }
        val allDiags = dao.getDiagnosticsForProject(project.id)
        val updated = project.copy(
            errorCount = allDiags.count { it.severity == DiagnosticSeverity.ERROR.name },
            securityCount = allDiags.count { it.severity == DiagnosticSeverity.SECURITY.name },
            warningCount = allDiags.count { it.severity == DiagnosticSeverity.WARNING.name },
            infoCount = allDiags.count { it.severity == DiagnosticSeverity.INFO.name },
            lastAnalyzedAtMillis = System.currentTimeMillis()
        )
        dao.upsertProject(updated.toEntity())
        return updated
    }

    suspend fun applyLineFix(
        project: ProjectRecord,
        diagnostic: DiagnosticRecord,
        replacementLine: String
    ): ProjectRecord {
        val content = workspaceManager.readFileText(project.workspacePath, diagnostic.filePath)
        val lines = content.split('\n').toMutableList()
        val idx = diagnostic.line - 1
        if (idx !in lines.indices) {
            throw IllegalStateException("Line ${diagnostic.line} no longer exists in ${diagnostic.fileName}.")
        }
        val originalLine = lines[idx]
        val leadingWs = originalLine.takeWhile { it == ' ' || it == '\t' }
        val cleanReplacement = if (replacementLine.startsWith(leadingWs)) replacementLine else leadingWs + replacementLine.trimStart()
        lines[idx] = cleanReplacement
        return saveFileAndReanalyze(
            project = project,
            relativePath = diagnostic.filePath,
            newContent = lines.joinToString("\n"),
            snapshotLabel = "Applied fix (${diagnostic.ruleId})"
        )
    }

    suspend fun exportBackupZip(project: ProjectRecord, uri: Uri) {
        val diags = dao.getDiagnosticsForProject(project.id).map { it.toDomain() }
        val os: OutputStream = context.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("Unable to open destination file.")
        os.use { workspaceManager.exportProjectBackupZip(project, diags, it) }
    }

    suspend fun exportCiBundleZip(project: ProjectRecord, config: BuildConfigState, uri: Uri) {
        val diags = dao.getDiagnosticsForProject(project.id).map { it.toDomain() }
        val os: OutputStream = context.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("Unable to open destination file.")
        os.use { workspaceManager.exportCiBuildBundleZip(project, diags, config, it) }
        dao.insertBuildHistory(
            BuildHistoryEntity(
                id = UUID.randomUUID().toString(),
                projectId = project.id,
                targetLabel = config.target.label,
                moduleName = config.selectedModule,
                status = "BUNDLE EXPORTED",
                detail = "CI workflow + release report packaged",
                createdAtMillis = System.currentTimeMillis()
            )
        )
    }

    fun checkWorkerHealth(url: String): WorkerHealthStatus = remoteBuildClient.checkHealth(url)

    fun exportWorkerServerZip(uri: Uri) {
        val os: OutputStream = context.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("Unable to open destination file.")
        os.use { workerBundleGenerator.exportWorkerServerZip(it) }
    }

    fun downloadAndVerifyRemoteArtifact(artifact: RemoteArtifactInfo, destUri: Uri): ArtifactVerificationResult {
        val os: OutputStream = context.contentResolver.openOutputStream(destUri)
            ?: throw IllegalStateException("Unable to create artifact file.")
        remoteBuildClient.downloadArtifactToStream(artifact.downloadUrl, os)
        return artifactVerifier.verifyFromUri(destUri)
    }

    suspend fun dispatchRemoteBuild(
        project: ProjectRecord,
        config: BuildConfigState,
        onLog: (BuildLogEntry) -> Unit,
        onArtifactFound: (RemoteArtifactInfo) -> Unit
    ): Boolean {
        val diags = dao.getDiagnosticsForProject(project.id).map { it.toDomain() }
        val ok = remoteBuildClient.dispatchRemoteBuild(
            cacheDir = context.cacheDir,
            project = project,
            diagnostics = diags,
            config = config,
            workspaceManager = workspaceManager,
            onLog = onLog,
            onArtifactFound = onArtifactFound
        )
        dao.insertBuildHistory(
            BuildHistoryEntity(
                id = UUID.randomUUID().toString(),
                projectId = project.id,
                targetLabel = config.target.label,
                moduleName = config.selectedModule,
                status = if (ok) "WORKER DONE" else "WORKER FAILED",
                detail = config.remoteWorkerUrl.take(48),
                createdAtMillis = System.currentTimeMillis()
            )
        )
        return ok
    }

    fun generateKeystore(
        alias: String,
        storePassword: CharArray,
        keyPassword: CharArray,
        cn: String,
        org: String,
        country: String,
        validityYears: Int
    ): KeystoreIdentity = keystoreManager.generatePkcs12Keystore(
        alias, storePassword, keyPassword, cn, org, country, validityYears
    )

    fun inspectKeystore(
        uri: Uri,
        alias: String,
        storePassword: CharArray,
        keyPassword: CharArray
    ): KeystoreIdentity {
        val name = queryFileName(uri) ?: "upload.p12"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Unable to read keystore file.")
        return keystoreManager.inspectExistingKeystore(bytes, name, alias, storePassword, keyPassword)
    }

    fun writeKeystoreBytes(uri: Uri, bytes: ByteArray) {
        val os = context.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("Unable to save keystore file.")
        os.use { it.write(bytes) }
    }

    fun verifyArtifact(uri: Uri): ArtifactVerificationResult = artifactVerifier.verifyFromUri(uri)

    fun auditPlayConsole(project: ProjectRecord, activeKeystore: KeystoreIdentity?): PlayConsoleAuditReport =
        playConsoleAuditor.audit(project, activeKeystore)

    suspend fun bumpProjectVersion(project: ProjectRecord): Pair<ProjectRecord, String> {
        val patch = releasePrepManager.bumpVersionPatch(project)
        saveFileAndReanalyze(project, patch.relativePath, patch.updatedContent, "Version bump")
        val updated = reanalyzeProject(project)
        return updated to patch.summary
    }

    suspend fun injectSigningConfig(project: ProjectRecord): Pair<ProjectRecord, String> {
        val patch = releasePrepManager.injectSigningConfigPatch(project)
        saveFileAndReanalyze(project, patch.relativePath, patch.updatedContent, "Injected signingConfigs")
        val updated = reanalyzeProject(project)
        return updated to patch.summary
    }

    suspend fun generateProguardRules(project: ProjectRecord): Pair<ProjectRecord, String> {
        val patch = releasePrepManager.generateProguardTemplate(project)
        saveFileAndReanalyze(project, patch.relativePath, patch.updatedContent, "Generated ProGuard rules")
        val updated = reanalyzeProject(project)
        return updated to patch.summary
    }

    suspend fun generateKeyPropertiesExample(project: ProjectRecord): Pair<ProjectRecord, String> {
        val patch = releasePrepManager.generateKeyPropertiesExample(project)
        saveFileAndReanalyze(project, patch.relativePath, patch.updatedContent, "Generated key.properties.example")
        val updated = reanalyzeProject(project)
        return updated to patch.summary
    }

    fun signArchiveAndVerify(
        sourceUri: Uri,
        destUri: Uri,
        identity: KeystoreIdentity
    ): Pair<Int, ArtifactVerificationResult> {
        val input = context.contentResolver.openInputStream(sourceUri)
            ?: throw IllegalStateException("Unable to open the unsigned AAB/APK file.")
        val output = context.contentResolver.openOutputStream(destUri)
            ?: throw IllegalStateException("Unable to create the signed output file.")
        val count = input.use { src ->
            output.use { dst ->
                aabJarSigner.signArchive(src, dst, identity)
            }
        }
        val verification = artifactVerifier.verifyFromUri(destUri)
        return count to verification
    }

    suspend fun explainDiagnostic(
        project: ProjectRecord?,
        diagnostic: DiagnosticRecord
    ): AiAssistantResponse {
        val contextLines = if (project != null) readContextSnippet(project, diagnostic) else diagnostic.codeSnippet
        return aiAssistant.explainError(diagnostic, contextLines)
    }

    suspend fun suggestDiagnosticFix(
        project: ProjectRecord?,
        diagnostic: DiagnosticRecord
    ): AiAssistantResponse {
        val contextLines = if (project != null) readContextSnippet(project, diagnostic) else diagnostic.codeSnippet
        return aiAssistant.suggestFix(diagnostic, contextLines)
    }

    private fun readContextSnippet(project: ProjectRecord, diagnostic: DiagnosticRecord): String {
        return runCatching {
            val allLines = workspaceManager.readFileText(project.workspacePath, diagnostic.filePath).split('\n')
            val start = (diagnostic.line - 3).coerceAtLeast(0)
            val end = (diagnostic.line + 2).coerceAtMost(allLines.lastIndex)
            (start..end).joinToString("\n") { i -> "${i + 1}: ${allLines[i]}" }
        }.getOrDefault(diagnostic.codeSnippet)
    }

    private fun queryFileName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && idx >= 0) c.getString(idx) else null
            }
        }.getOrNull()
    }

    private fun ProjectEntity.toDomain() = ProjectRecord(
        id = id,
        sessionId = sessionId,
        name = name,
        sourceLabel = sourceLabel,
        projectType = runCatching { ProjectType.valueOf(projectType) }.getOrDefault(ProjectType.UNKNOWN),
        workspacePath = workspacePath,
        packageName = packageName,
        versionName = versionName,
        versionCode = versionCode,
        compileSdk = compileSdk,
        targetSdk = targetSdk,
        minSdk = minSdk,
        agpVersion = agpVersion,
        gradleVersion = gradleVersion,
        modules = modulesCsv.split(',').filter { it.isNotBlank() }.ifEmpty { listOf("app") },
        fileCount = fileCount,
        totalSizeBytes = totalSizeBytes,
        errorCount = errorCount,
        securityCount = securityCount,
        warningCount = warningCount,
        infoCount = infoCount,
        importedAtMillis = importedAtMillis,
        lastAnalyzedAtMillis = lastAnalyzedAtMillis
    )

    private fun ProjectRecord.toEntity() = ProjectEntity(
        id = id,
        sessionId = sessionId,
        name = name,
        sourceLabel = sourceLabel,
        projectType = projectType.name,
        workspacePath = workspacePath,
        packageName = packageName,
        versionName = versionName,
        versionCode = versionCode,
        compileSdk = compileSdk,
        targetSdk = targetSdk,
        minSdk = minSdk,
        agpVersion = agpVersion,
        gradleVersion = gradleVersion,
        modulesCsv = modules.joinToString(","),
        fileCount = fileCount,
        totalSizeBytes = totalSizeBytes,
        errorCount = errorCount,
        securityCount = securityCount,
        warningCount = warningCount,
        infoCount = infoCount,
        importedAtMillis = importedAtMillis,
        lastAnalyzedAtMillis = lastAnalyzedAtMillis
    )

    private fun DiagnosticEntity.toDomain() = DiagnosticRecord(
        id = id,
        projectId = projectId,
        severity = runCatching { DiagnosticSeverity.valueOf(severity) }.getOrDefault(DiagnosticSeverity.INFO),
        category = runCatching { DiagnosticCategory.valueOf(category) }.getOrDefault(DiagnosticCategory.STRUCTURE),
        title = title,
        explanation = explanation,
        suggestedFix = suggestedFix,
        filePath = filePath,
        fileName = fileName,
        line = line,
        column = column,
        codeSnippet = codeSnippet,
        ruleId = ruleId,
        replacementHint = replacementHint
    )

    private fun DiagnosticRecord.toEntity() = DiagnosticEntity(
        id = id,
        projectId = projectId,
        severity = severity.name,
        category = category.name,
        title = title,
        explanation = explanation,
        suggestedFix = suggestedFix,
        filePath = filePath,
        fileName = fileName,
        line = line,
        column = column,
        codeSnippet = codeSnippet,
        ruleId = ruleId,
        replacementHint = replacementHint
    )

    private fun FileSnapshotEntity.toDomain() = FileSnapshot(
        id = id,
        projectId = projectId,
        relativePath = relativePath,
        content = content,
        label = label,
        savedAtMillis = savedAtMillis
    )

    private fun BuildHistoryEntity.toDomain() = BuildHistoryRecord(
        id = id,
        projectId = projectId,
        targetLabel = targetLabel,
        moduleName = moduleName,
        status = status,
        detail = detail,
        createdAtMillis = createdAtMillis
    )
}
