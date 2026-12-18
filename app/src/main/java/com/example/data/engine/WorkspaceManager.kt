package com.example.data.engine

import android.content.Context
import android.net.Uri
import com.example.data.model.BuildConfigState
import com.example.data.model.DiagnosticRecord
import com.example.data.model.ProjectFileNode
import com.example.data.model.ProjectRecord
import com.example.data.model.ProjectType
import com.example.data.model.SearchHit
import com.example.data.model.SessionInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ImportedWorkspace(
    val projectId: String,
    val name: String,
    val rootDir: File,
    val projectType: ProjectType,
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
    val totalSizeBytes: Long
)

class WorkspaceManager(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "release_studio_session"
        private const val KEY_SESSION_ID = "anonymous_session_id"
        private const val KEY_SESSION_CREATED = "session_created_at"
        private const val RETENTION_DAYS = 7
        private const val MAX_FILES = 4000
        private const val MAX_TOTAL_BYTES = 150L * 1024L * 1024L
        private const val MAX_EDITABLE_BYTES = 1024L * 1024L

        private val IGNORED_SEGMENTS = setOf("__MACOSX", ".git", ".gradle", ".dart_tool", ".idea")
        private val SENSITIVE_EXTENSIONS = setOf("jks", "keystore", "p12", "pfx", "pem", "key")
        private val TEXT_EXTENSIONS = setOf(
            "kt", "kts", "java", "dart", "xml", "gradle", "properties", "yaml", "yml",
            "json", "md", "txt", "pro", "toml", "cfg", "ini", "sh", "bat", "html", "css", "js", "ts"
        )
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getOrCreateSession(): SessionInfo {
        var id = prefs.getString(KEY_SESSION_ID, null)
        var created = prefs.getLong(KEY_SESSION_CREATED, 0L)
        if (id.isNullOrBlank() || created <= 0L) {
            id = UUID.randomUUID().toString()
            created = System.currentTimeMillis()
            prefs.edit()
                .putString(KEY_SESSION_ID, id)
                .putLong(KEY_SESSION_CREATED, created)
                .apply()
        }
        return SessionInfo(sessionId = id, createdAtMillis = created, retentionDays = RETENTION_DAYS)
    }

    fun rotateAnonymousSession(): SessionInfo {
        val oldSession = getOrCreateSession()
        val oldDir = sessionDir(oldSession.sessionId)
        if (oldDir.exists()) oldDir.deleteRecursively()
        val id = UUID.randomUUID().toString()
        val created = System.currentTimeMillis()
        prefs.edit()
            .putString(KEY_SESSION_ID, id)
            .putLong(KEY_SESSION_CREATED, created)
            .apply()
        return SessionInfo(sessionId = id, createdAtMillis = created, retentionDays = RETENTION_DAYS)
    }

    fun sessionDir(sessionId: String): File =
        File(File(context.filesDir, "workspaces"), sessionId).apply { mkdirs() }

    fun importZipFromUri(uri: Uri, fallbackName: String): ImportedWorkspace {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(uri) ?: fallbackName
        val cleanName = displayName
            .removeSuffix(".zip")
            .removeSuffix(".ZIP")
            .ifBlank { "AndroidProject" }
        val input = resolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to open the selected ZIP file.")
        return input.use { importZipStream(it, cleanName) }
    }

    fun importZipStream(inputStream: InputStream, projectName: String): ImportedWorkspace {
        val session = getOrCreateSession()
        val projectId = UUID.randomUUID().toString()
        val projectDir = File(sessionDir(session.sessionId), projectId)
        if (projectDir.exists()) projectDir.deleteRecursively()
        projectDir.mkdirs()

        val canonicalRoot = projectDir.canonicalPath + File.separator
        var fileCount = 0
        var totalBytes = 0L

        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            val buffer = ByteArray(8192)
            while (entry != null) {
                val rawName = entry.name.replace('\\', '/').trimStart('/')
                if (rawName.isNotEmpty() && shouldExtractEntry(rawName)) {
                    val outFile = File(projectDir, rawName)
                    val canonicalTarget = outFile.canonicalPath
                    if (!canonicalTarget.startsWith(canonicalRoot)) {
                        throw SecurityException("Blocked unsafe ZIP entry path: $rawName")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        if (++fileCount > MAX_FILES) {
                            throw IllegalStateException("ZIP exceeds the $MAX_FILES-file workspace limit.")
                        }
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var read = zis.read(buffer)
                            while (read != -1) {
                                totalBytes += read
                                if (totalBytes > MAX_TOTAL_BYTES) {
                                    throw IllegalStateException("Uncompressed project exceeds 150 MB limit.")
                                }
                                fos.write(buffer, 0, read)
                                read = zis.read(buffer)
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        if (fileCount == 0) {
            projectDir.deleteRecursively()
            throw IllegalArgumentException("The archive did not contain any extractable project files.")
        }

        // Flatten single wrapper root directory (common in GitHub / macOS archives)
        val effectiveRoot = unwrapSingleTopLevelFolder(projectDir)
        val metadata = detectProjectMetadata(effectiveRoot)
        return ImportedWorkspace(
            projectId = projectId,
            name = projectName,
            rootDir = effectiveRoot,
            projectType = metadata.projectType,
            packageName = metadata.packageName,
            versionName = metadata.versionName,
            versionCode = metadata.versionCode,
            compileSdk = metadata.compileSdk,
            targetSdk = metadata.targetSdk,
            minSdk = metadata.minSdk,
            agpVersion = metadata.agpVersion,
            gradleVersion = metadata.gradleVersion,
            modules = metadata.modules,
            fileCount = metadata.fileCount,
            totalSizeBytes = totalBytes
        )
    }

    private fun shouldExtractEntry(path: String): Boolean {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.any { it in IGNORED_SEGMENTS }) return false
        if (parts.size >= 2 && parts[0] == "build") return false
        if (parts.size >= 3 && parts[1] == "build" && parts[0] == "app") return false
        return true
    }

    private fun unwrapSingleTopLevelFolder(root: File): File {
        var current = root
        repeat(3) {
            val children = current.listFiles()?.filter { !it.name.startsWith(".") } ?: return current
            if (children.size == 1 && children[0].isDirectory) {
                current = children[0]
            } else {
                return current
            }
        }
        return current
    }

    data class DetectedMetadata(
        val projectType: ProjectType,
        val packageName: String,
        val versionName: String,
        val versionCode: String,
        val compileSdk: String,
        val targetSdk: String,
        val minSdk: String,
        val agpVersion: String,
        val gradleVersion: String,
        val modules: List<String>,
        val fileCount: Int
    )

    fun detectProjectMetadata(rootDir: File): DetectedMetadata {
        val allFiles = rootDir.walkTopDown()
            .filter { it.isFile }
            .toList()
        val relPaths = allFiles.map { it.relativeTo(rootDir).path.replace('\\', '/') }

        val hasPubspec = relPaths.any { it == "pubspec.yaml" }
        val hasDart = relPaths.any { it.endsWith(".dart") }
        val hasKotlin = relPaths.any { it.endsWith(".kt") || it.endsWith(".kts") && !it.endsWith("build.gradle.kts") && !it.endsWith("settings.gradle.kts") }
        val hasJava = relPaths.any { it.endsWith(".java") }
        val hasGradle = relPaths.any { it.endsWith("build.gradle") || it.endsWith("build.gradle.kts") }
        val hasManifest = relPaths.any { it.endsWith("AndroidManifest.xml") }

        val hasWebView = allFiles.any { f ->
            val ext = f.extension.lowercase(Locale.ROOT)
            (ext == "kt" || ext == "java" || ext == "xml") && f.length() < 250_000L && runCatching {
                val text = f.readText()
                text.contains("android.webkit.WebView") || text.contains("<WebView")
            }.getOrDefault(false)
        }

        val projectType = when {
            hasPubspec && hasDart -> ProjectType.FLUTTER_ANDROID
            hasWebView && (hasKotlin || hasJava) -> ProjectType.WEBVIEW_ANDROID
            hasKotlin && hasGradle -> ProjectType.KOTLIN_ANDROID
            hasJava && hasGradle -> ProjectType.JAVA_ANDROID
            hasGradle || hasManifest -> ProjectType.GRADLE_ANDROID
            else -> ProjectType.UNKNOWN
        }

        var packageName = ""
        var versionName = ""
        var versionCode = ""
        var compileSdk = ""
        var targetSdk = ""
        var minSdk = ""
        var agpVersion = ""
        var gradleVersion = ""

        val appGradle = allFiles.firstOrNull {
            val rel = it.relativeTo(rootDir).path.replace('\\', '/')
            rel == "app/build.gradle.kts" || rel == "app/build.gradle" ||
                rel == "android/app/build.gradle.kts" || rel == "android/app/build.gradle" ||
                rel == "build.gradle.kts" || rel == "build.gradle"
        }
        if (appGradle != null) {
            val text = runCatching { appGradle.readText() }.getOrDefault("")
            packageName = firstMatch(text, """applicationId\s*=?\s*["']([^"']+)["']""")
                .ifEmpty { firstMatch(text, """namespace\s*=?\s*["']([^"']+)["']""") }
            versionName = firstMatch(text, """versionName\s*=?\s*["']([^"']+)["']""")
            versionCode = firstMatch(text, """versionCode\s*=?\s*(\d+)""")
            compileSdk = firstMatch(text, """compileSdk(?:Version)?\s*(?:=\s*release\((\d+)\)|=?\s*(\d+))""")
            targetSdk = firstMatch(text, """targetSdk(?:Version)?\s*=?\s*(\d+)""")
            minSdk = firstMatch(text, """minSdk(?:Version)?\s*=?\s*(\d+)""")
        }

        if (packageName.isEmpty()) {
            val manifest = allFiles.firstOrNull { it.name == "AndroidManifest.xml" }
            if (manifest != null) {
                val text = runCatching { manifest.readText() }.getOrDefault("")
                packageName = firstMatch(text, """package\s*=\s*["']([^"']+)["']""")
            }
        }

        if (hasPubspec && versionName.isEmpty()) {
            val pubspec = allFiles.firstOrNull { it.name == "pubspec.yaml" }
            if (pubspec != null) {
                val text = runCatching { pubspec.readText() }.getOrDefault("")
                val ver = firstMatch(text, """(?m)^version:\s*([^\s#]+)""")
                if (ver.contains('+')) {
                    versionName = ver.substringBefore('+')
                    versionCode = ver.substringAfter('+')
                } else if (ver.isNotEmpty()) {
                    versionName = ver
                }
            }
        }

        val rootGradle = allFiles.firstOrNull {
            val rel = it.relativeTo(rootDir).path.replace('\\', '/')
            rel == "build.gradle.kts" || rel == "build.gradle" ||
                rel == "android/build.gradle.kts" || rel == "android/build.gradle"
        }
        val toml = allFiles.firstOrNull { it.name == "libs.versions.toml" }
        if (toml != null) {
            val text = runCatching { toml.readText() }.getOrDefault("")
            agpVersion = firstMatch(text, """(?m)^agp\s*=\s*["']([^"']+)["']""")
        }
        if (agpVersion.isEmpty() && rootGradle != null) {
            val text = runCatching { rootGradle.readText() }.getOrDefault("")
            agpVersion = firstMatch(text, """com\.android\.tools\.build:gradle:([0-9][0-9A-Za-z.\-]+)""")
                .ifEmpty { firstMatch(text, """com\.android\.application["']\s+version\s+["']([^"']+)["']""") }
        }

        val wrapperProps = allFiles.firstOrNull { it.name == "gradle-wrapper.properties" }
        if (wrapperProps != null) {
            val text = runCatching { wrapperProps.readText() }.getOrDefault("")
            gradleVersion = firstMatch(text, """gradle-([0-9.]+)-(?:bin|all)\.zip""")
        }

        val settingsFile = allFiles.firstOrNull { it.name == "settings.gradle.kts" || it.name == "settings.gradle" }
        val modules = if (settingsFile != null) {
            val text = runCatching { settingsFile.readText() }.getOrDefault("")
            Regex("""["']:([a-zA-Z0-9_\-:]+)["']""").findAll(text)
                .map { it.groupValues[1] }
                .distinct()
                .toList()
                .ifEmpty { listOf("app") }
        } else {
            listOf("app")
        }

        return DetectedMetadata(
            projectType = projectType,
            packageName = packageName.ifEmpty { "Not specified" },
            versionName = versionName.ifEmpty { "—" },
            versionCode = versionCode.ifEmpty { "—" },
            compileSdk = compileSdk.ifEmpty { "—" },
            targetSdk = targetSdk.ifEmpty { "—" },
            minSdk = minSdk.ifEmpty { "—" },
            agpVersion = agpVersion.ifEmpty { "—" },
            gradleVersion = gradleVersion.ifEmpty { "—" },
            modules = modules,
            fileCount = allFiles.size
        )
    }

    private fun firstMatch(input: String, pattern: String): String {
        val m = Regex(pattern).find(input) ?: return ""
        return m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty().trim()
    }

    fun buildFileTree(workspacePath: String): List<ProjectFileNode> {
        val root = File(workspacePath)
        if (!root.exists()) return emptyList()
        val result = mutableListOf<ProjectFileNode>()

        fun traverse(dir: File, depth: Int) {
            val entries = dir.listFiles()
                ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) }))
                ?: return
            for (child in entries) {
                val rel = child.relativeTo(root).path.replace('\\', '/')
                result.add(
                    ProjectFileNode(
                        relativePath = rel,
                        name = child.name,
                        isDirectory = child.isDirectory,
                        depth = depth,
                        sizeBytes = if (child.isFile) child.length() else 0L,
                        extension = if (child.isFile) child.extension.lowercase(Locale.ROOT) else ""
                    )
                )
                if (child.isDirectory && depth < 10) {
                    traverse(child, depth + 1)
                }
            }
        }

        traverse(root, 0)
        return result
    }

    fun resolveSafeFile(workspacePath: String, relativePath: String): File {
        val root = File(workspacePath)
        val target = File(root, relativePath)
        val canonicalRoot = root.canonicalPath + File.separator
        if (!target.canonicalPath.startsWith(canonicalRoot) && target.canonicalPath != root.canonicalPath) {
            throw SecurityException("Access denied outside workspace root.")
        }
        return target
    }

    fun readFileText(workspacePath: String, relativePath: String): String {
        val file = resolveSafeFile(workspacePath, relativePath)
        if (!file.exists() || !file.isFile) {
            throw IllegalArgumentException("File not found: $relativePath")
        }
        if (file.length() > MAX_EDITABLE_BYTES) {
            throw IllegalStateException("File exceeds 1 MB editor preview limit.")
        }
        return file.readText(Charsets.UTF_8)
    }

    fun writeFileText(workspacePath: String, relativePath: String, content: String) {
        val file = resolveSafeFile(workspacePath, relativePath)
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
    }

    fun searchInProject(workspacePath: String, query: String, maxResults: Int = 120): List<SearchHit> {
        val needle = query.trim()
        if (needle.length < 2) return emptyList()
        val root = File(workspacePath)
        if (!root.exists()) return emptyList()
        val hits = mutableListOf<SearchHit>()

        root.walkTopDown().forEach { file ->
            if (hits.size >= maxResults) return hits
            if (file.isFile && file.extension.lowercase(Locale.ROOT) in TEXT_EXTENSIONS && file.length() < 512_000L) {
                val rel = file.relativeTo(root).path.replace('\\', '/')
                runCatching {
                    file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                        if (hits.size >= maxResults) return@forEachIndexed
                        val col = line.indexOf(needle, ignoreCase = true)
                        if (col >= 0) {
                            hits.add(
                                SearchHit(
                                    relativePath = rel,
                                    fileName = file.name,
                                    line = idx + 1,
                                    column = col + 1,
                                    preview = line.trim().take(120)
                                )
                            )
                        }
                    }
                }
            }
        }
        return hits
    }

    fun deleteProjectWorkspace(workspacePath: String) {
        val root = File(workspacePath)
        if (root.exists()) {
            // Walk up one level if unwrapSingleTopLevelFolder moved inside UUID dir
            val sessionRoot = File(context.filesDir, "workspaces").canonicalPath
            var toDelete = root
            if (root.parentFile?.canonicalPath?.startsWith(sessionRoot) == true &&
                root.parentFile?.parentFile?.canonicalPath?.startsWith(sessionRoot) == true
            ) {
                // Only delete the project folder (not the session folder itself)
                val grandParent = root.parentFile?.parentFile
                if (grandParent != null && grandParent.name == getOrCreateSession().sessionId) {
                    toDelete = root.parentFile ?: root
                }
            }
            toDelete.deleteRecursively()
        }
    }

    fun exportProjectBackupZip(
        project: ProjectRecord,
        diagnostics: List<DiagnosticRecord>,
        outputStream: OutputStream
    ) {
        val root = File(project.workspacePath)
        ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
            root.walkTopDown().forEach { file ->
                if (file.isFile && file.extension.lowercase(Locale.ROOT) !in SENSITIVE_EXTENSIONS) {
                    val rel = file.relativeTo(root).path.replace('\\', '/')
                    if (!rel.endsWith("local.properties")) {
                        zos.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
            val reportJson = buildReportJson(project, diagnostics, null)
            zos.putNextEntry(ZipEntry("release-studio-report.json"))
            zos.write(reportJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
    }

    fun exportCiBuildBundleZip(
        project: ProjectRecord,
        diagnostics: List<DiagnosticRecord>,
        buildConfig: BuildConfigState,
        outputStream: OutputStream
    ) {
        val root = File(project.workspacePath)
        ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
            root.walkTopDown().forEach { file ->
                if (file.isFile && file.extension.lowercase(Locale.ROOT) !in SENSITIVE_EXTENSIONS) {
                    val rel = file.relativeTo(root).path.replace('\\', '/')
                    if (!rel.endsWith("local.properties")) {
                        zos.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
            val workflowYaml = generateGitHubWorkflow(project, buildConfig)
            zos.putNextEntry(ZipEntry(".github/workflows/android-release.yml"))
            zos.write(workflowYaml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            val reportJson = buildReportJson(project, diagnostics, buildConfig)
            zos.putNextEntry(ZipEntry("release-studio-report.json"))
            zos.write(reportJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            val signingGuide = """
                # Android Release Studio — Signing & Build Instructions
                
                Project: ${project.name} (${project.projectType.displayName})
                Package: ${project.packageName}
                Selected Target: ${buildConfig.target.label} (`:${buildConfig.selectedModule}:${buildConfig.target.gradleTask}`)
                
                ## Security Note
                Keystore binaries and signing passwords were intentionally excluded from this archive.
                
                ## Local Build
                ```bash
                chmod +x gradlew
                ./gradlew :${buildConfig.selectedModule}:${buildConfig.target.gradleTask}
                ```
                
                ## GitHub Actions Secrets Required
                - `KEYSTORE_BASE64`: Base64-encoded PKCS12/JKS keystore file
                - `STORE_PASSWORD`: Keystore password
                - `KEY_ALIAS`: Signing key alias
                - `KEY_PASSWORD`: Private key password
            """.trimIndent()
            zos.putNextEntry(ZipEntry("SIGNING_SETUP.md"))
            zos.write(signingGuide.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            val playChecklist = """
                # Google Play Console Release Checklist
                
                - App Name: ${project.name}
                - Package ID: ${project.packageName}
                - Version: ${project.versionName} (versionCode ${project.versionCode})
                - SDK: minSdk ${project.minSdk} / targetSdk ${project.targetSdk} / compileSdk ${project.compileSdk}
                - Diagnostics: ${diagnostics.size} total items included in release-studio-report.json
                
                ## Before Uploading to Play Console
                1. Confirm `applicationId` is unique (never `com.example.*`).
                2. Confirm `targetSdk` is 35+ for new submissions/updates.
                3. Confirm `versionCode` is strictly higher than the previous Play Console release.
                4. Sign your release `.aab` with your persistent upload key (or enroll in Play App Signing).
                5. Verify the signed `.aab` SHA-256 fingerprint matches your Play Console App Integrity page.
                6. Complete Data Safety, Content Rating, Privacy Policy URL, and App Title (≤ 30 chars).
                7. Upload to **Internal testing** track first before promoting to Production.
            """.trimIndent()
            zos.putNextEntry(ZipEntry("PLAY_CONSOLE_CHECKLIST.md"))
            zos.write(playChecklist.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            val keyPropsExample = """
                # Template only — NEVER commit real passwords or keystores to Git
                storeFile=upload-keystore.p12
                storePassword=YOUR_STORE_PASSWORD
                keyAlias=upload
                keyPassword=YOUR_KEY_PASSWORD
            """.trimIndent()
            zos.putNextEntry(ZipEntry("key.properties.example"))
            zos.write(keyPropsExample.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
    }

    private fun generateGitHubWorkflow(project: ProjectRecord, config: BuildConfigState): String {
        val isFlutter = project.projectType == ProjectType.FLUTTER_ANDROID
        return if (isFlutter) {
            """
name: Flutter Android Release Build
on:
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    timeout-minutes: 25
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: subosito/flutter-action@v2
        with:
          channel: stable
      - run: flutter pub get
      - run: flutter build appbundle --release
      - uses: actions/upload-artifact@v4
        with:
          name: release-aab
          path: build/app/outputs/bundle/release/*.aab
            """.trimIndent()
        } else {
            val task = config.target.gradleTask.split(" ").joinToString(" ") { ":${config.selectedModule}:$it" }
            """
name: Android Release Studio Build
on:
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    timeout-minutes: 25
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - name: Decode Keystore
        env:
          KEYSTORE_BASE64: ${'$'}{{ secrets.KEYSTORE_BASE64 }}
        run: |
          if [ -n "${'$'}KEYSTORE_BASE64" ]; then
            echo "${'$'}KEYSTORE_BASE64" | base64 -d > upload-keystore.p12
          fi
      - name: Compile (${config.target.label})
        env:
          STORE_PASSWORD: ${'$'}{{ secrets.STORE_PASSWORD }}
          KEY_ALIAS: ${'$'}{{ secrets.KEY_ALIAS }}
          KEY_PASSWORD: ${'$'}{{ secrets.KEY_PASSWORD }}
        run: |
          chmod +x gradlew
          ./gradlew ${if (config.cleanBuild) "clean " else ""}$task --stacktrace
      - uses: actions/upload-artifact@v4
        with:
          name: release-artifacts
          path: |
            ${config.selectedModule}/build/outputs/apk/**/*.apk
            ${config.selectedModule}/build/outputs/bundle/**/*.aab
            """.trimIndent()
        }
    }

    private fun buildReportJson(
        project: ProjectRecord,
        diagnostics: List<DiagnosticRecord>,
        buildConfig: BuildConfigState?
    ): String {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        val root = JSONObject()
        root.put("generatedAt", dateFormat.format(Date()))
        root.put("projectName", project.name)
        root.put("projectType", project.projectType.displayName)
        root.put("packageName", project.packageName)
        root.put("versionName", project.versionName)
        root.put("versionCode", project.versionCode)
        root.put("compileSdk", project.compileSdk)
        root.put("targetSdk", project.targetSdk)
        root.put("minSdk", project.minSdk)
        root.put("agpVersion", project.agpVersion)
        root.put("gradleVersion", project.gradleVersion)
        if (buildConfig != null) {
            root.put(
                "buildTarget",
                JSONObject()
                    .put("label", buildConfig.target.label)
                    .put("module", buildConfig.selectedModule)
                    .put("task", buildConfig.target.gradleTask)
            )
        }
        val arr = JSONArray()
        diagnostics.forEach { d ->
            arr.put(
                JSONObject()
                    .put("severity", d.severity.label)
                    .put("category", d.category.label)
                    .put("ruleId", d.ruleId)
                    .put("file", d.filePath)
                    .put("line", d.line)
                    .put("column", d.column)
                    .put("title", d.title)
                    .put("cause", d.explanation)
                    .put("suggestedFix", d.suggestedFix)
            )
        }
        root.put("diagnostics", arr)
        return root.toString(2)
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && nameIndex >= 0) cursor.getString(nameIndex) else null
            }
        }.getOrNull()
    }
}
