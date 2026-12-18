package com.example.data.model

enum class StudioTab(val label: String) {
    WORKSPACE("Workspace"),
    DIAGNOSTICS("Issues"),
    EDITOR("Editor"),
    BUILD("Build"),
    SIGN_VERIFY("Release")
}

enum class ProjectType(val displayName: String, val shortBadge: String) {
    KOTLIN_ANDROID("Kotlin Android", "KOTLIN"),
    JAVA_ANDROID("Java Android", "JAVA"),
    FLUTTER_ANDROID("Flutter Android", "FLUTTER"),
    WEBVIEW_ANDROID("Android WebView", "WEBVIEW"),
    GRADLE_ANDROID("Gradle Android", "GRADLE"),
    UNKNOWN("Unrecognized Project", "RAW")
}

enum class DiagnosticSeverity(val label: String, val weight: Int) {
    ERROR("Error", 3),
    SECURITY("Security", 2),
    WARNING("Warning", 1),
    INFO("Info", 0)
}

enum class DiagnosticCategory(val label: String) {
    MANIFEST("Manifest"),
    GRADLE("Gradle"),
    SDK("SDK / JDK"),
    KOTLIN("Kotlin"),
    JAVA("Java"),
    DART("Dart / Flutter"),
    XML("XML / Res"),
    DEPENDENCY("Dependency"),
    SECURITY("Security"),
    STRUCTURE("Structure")
}

data class SessionInfo(
    val sessionId: String,
    val createdAtMillis: Long,
    val retentionDays: Int = 7
) {
    val shortId: String
        get() = sessionId.take(8).uppercase()

    val expiresAtMillis: Long
        get() = createdAtMillis + retentionDays * 24L * 60L * 60L * 1000L
}

data class ProjectRecord(
    val id: String,
    val sessionId: String,
    val name: String,
    val sourceLabel: String,
    val projectType: ProjectType,
    val workspacePath: String,
    val packageName: String,
    val versionName: String,
    val versionCode: String,
    val compileSdk: String,
    val targetSdk: String,
    val minSdk: String,
    val agpVersion: String,
    val gradleVersion: String,
    val modules: List<String>,
    val fileCount: Int,
    val totalSizeBytes: Long,
    val errorCount: Int,
    val securityCount: Int,
    val warningCount: Int,
    val infoCount: Int,
    val importedAtMillis: Long,
    val lastAnalyzedAtMillis: Long
)

data class DiagnosticRecord(
    val id: String,
    val projectId: String,
    val severity: DiagnosticSeverity,
    val category: DiagnosticCategory,
    val title: String,
    val explanation: String,
    val suggestedFix: String,
    val filePath: String,
    val fileName: String,
    val line: Int,
    val column: Int,
    val codeSnippet: String,
    val ruleId: String,
    val replacementHint: String? = null
)

data class ProjectFileNode(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val depth: Int,
    val sizeBytes: Long,
    val extension: String
)

data class SearchHit(
    val relativePath: String,
    val fileName: String,
    val line: Int,
    val column: Int,
    val preview: String
)

data class FileSnapshot(
    val id: String,
    val projectId: String,
    val relativePath: String,
    val content: String,
    val label: String,
    val savedAtMillis: Long
)

enum class DiffLineType { UNCHANGED, ADDED, REMOVED }

data class DiffLine(
    val type: DiffLineType,
    val oldLineNumber: Int?,
    val newLineNumber: Int?,
    val text: String
)

enum class BuildTarget(val label: String, val gradleTask: String) {
    APK_DEBUG("APK Debug", "assembleDebug"),
    APK_RELEASE("APK Release", "assembleRelease"),
    AAB_RELEASE("AAB Release", "bundleRelease"),
    APK_AND_AAB("APK + AAB Release", "assembleRelease bundleRelease")
}

data class BuildConfigState(
    val target: BuildTarget = BuildTarget.AAB_RELEASE,
    val selectedModule: String = "app",
    val minifyEnabled: Boolean = true,
    val shrinkResources: Boolean = false,
    val runLintCheck: Boolean = true,
    val cleanBuild: Boolean = false,
    val remoteWorkerUrl: String = ""
)

enum class BuildLogLevel { INFO, CMD, WARN, ERROR, SUCCESS }

data class BuildLogEntry(
    val timestamp: String,
    val level: BuildLogLevel,
    val message: String
)

data class BuildHistoryRecord(
    val id: String,
    val projectId: String,
    val targetLabel: String,
    val moduleName: String,
    val status: String,
    val detail: String,
    val createdAtMillis: Long
)

data class KeystoreIdentity(
    val displayName: String,
    val format: String,
    val alias: String,
    val subjectDn: String,
    val issuerDn: String,
    val sha256Fingerprint: String,
    val sha1Fingerprint: String,
    val algorithm: String,
    val keySizeBits: Int,
    val validFrom: String,
    val validUntil: String,
    val rawBytes: ByteArray?,
    val isGenerated: Boolean,
    val privateKey: java.security.PrivateKey? = null,
    val certificate: java.security.cert.X509Certificate? = null
) {
    val canSignArtifacts: Boolean
        get() = privateKey != null && certificate != null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is KeystoreIdentity) return false
        return displayName == other.displayName &&
            alias == other.alias &&
            sha256Fingerprint == other.sha256Fingerprint &&
            format == other.format
    }

    override fun hashCode(): Int {
        var result = displayName.hashCode()
        result = 31 * result + alias.hashCode()
        result = 31 * result + sha256Fingerprint.hashCode()
        return result
    }
}

data class VerificationCheckItem(
    val title: String,
    val passed: Boolean,
    val detail: String
)

data class ArtifactVerificationResult(
    val fileName: String,
    val artifactType: String,
    val fileSizeBytes: Long,
    val isVerified: Boolean,
    val packageName: String,
    val versionName: String,
    val versionCode: String,
    val minSdk: String,
    val targetSdk: String,
    val signatureScheme: String,
    val signerSubject: String,
    val sha256Fingerprint: String,
    val sha1Fingerprint: String,
    val validUntil: String,
    val checks: List<VerificationCheckItem>,
    val verifiedAtMillis: Long,
    val summaryMessage: String
)

enum class AiAssistantAction {
    EXPLAIN,
    SUGGEST_FIX
}

data class AiAssistantResponse(
    val action: AiAssistantAction,
    val diagnosticId: String,
    val explanation: String,
    val suggestedLineReplacement: String?,
    val originalSnippet: String,
    val patchedPreview: String?,
    val redactedNotice: String,
    val isPlaceholder: Boolean,
    val providerNote: String
)

sealed interface AsyncOperationState {
    data object Idle : AsyncOperationState
    data class Working(val label: String) : AsyncOperationState
    data class Error(val message: String) : AsyncOperationState
}

enum class SignVerifySection(val label: String) {
    SIGNING("Signing"),
    PLAY_CONSOLE("Play Console"),
    VERIFY("Verify")
}

enum class PlayAuditStatus { PASS, WARN, FAIL }

data class PlayAuditItem(
    val id: String,
    val category: String,
    val title: String,
    val status: PlayAuditStatus,
    val detail: String,
    val recommendation: String,
    val filePath: String? = null,
    val line: Int = 1
)

data class PlayConsoleAuditReport(
    val scorePercent: Int,
    val readyForRelease: Boolean,
    val passCount: Int,
    val warnCount: Int,
    val failCount: Int,
    val appTitle: String,
    val items: List<PlayAuditItem>
)

sealed interface WorkerHealthStatus {
    data object Idle : WorkerHealthStatus
    data object Checking : WorkerHealthStatus
    data class Online(
        val jdkVersion: String,
        val androidSdk: String,
        val flutterAvailable: Boolean,
        val activeJobs: Int,
        val latencyMs: Long
    ) : WorkerHealthStatus
    data class Offline(val reason: String) : WorkerHealthStatus
}

data class RemoteArtifactInfo(
    val fileName: String,
    val downloadUrl: String,
    val sha256: String? = null
)
