package com.example.data.engine

import com.example.data.model.DiagnosticCategory
import com.example.data.model.DiagnosticRecord
import com.example.data.model.DiagnosticSeverity
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.StringReader
import java.util.Locale
import java.util.UUID

class ProjectAnalyzer {

    private val secretPatterns = listOf(
        "Google API Key" to Regex("""AIza[0-9A-Za-z\-_]{30,}"""),
        "OpenAI/Generic Secret Key" to Regex("""sk-[A-Za-z0-9]{20,}"""),
        "AWS Access Key" to Regex("""AKIA[0-9A-Z]{16}"""),
        "GitHub Token" to Regex("""ghp_[A-Za-z0-9]{20,}"""),
        "Private Key Block" to Regex("""-----BEGIN (?:RSA |EC )?PRIVATE KEY-----"""),
        "Hardcoded Password Literal" to Regex("""(?i)\b(?:storePassword|keyPassword|api[_-]?secret|auth[_-]?token)\s*[:=]\s*["']([^"'$]{6,})["']""")
    )

    private val broadPermissions = mapOf(
        "android.permission.READ_EXTERNAL_STORAGE" to "Use Android Photo Picker or Storage Access Framework instead of broad storage permission.",
        "android.permission.WRITE_EXTERNAL_STORAGE" to "Scoped storage makes WRITE_EXTERNAL_STORAGE obsolete on Android 10+.",
        "android.permission.READ_MEDIA_IMAGES" to "Prefer ActivityResultContracts.PickVisualMedia for user-selected images.",
        "android.permission.READ_MEDIA_VIDEO" to "Prefer ActivityResultContracts.PickVisualMedia for user-selected videos."
    )

    fun analyzeProject(projectId: String, workspacePath: String): List<DiagnosticRecord> {
        val root = File(workspacePath)
        if (!root.exists()) return emptyList()

        val results = mutableListOf<DiagnosticRecord>()
        val files = root.walkTopDown().filter { it.isFile }.toList()
        val relPaths = files.map { it.relativeTo(root).path.replace('\\', '/') }

        // Project-level structure checks
        val hasGradle = relPaths.any { it.endsWith("build.gradle") || it.endsWith("build.gradle.kts") }
        val hasManifest = relPaths.any { it.endsWith("AndroidManifest.xml") }
        val hasPubspec = relPaths.any { it == "pubspec.yaml" }

        if (!hasGradle && !hasPubspec) {
            results.add(
                makeDiagnostic(
                    projectId = projectId,
                    severity = DiagnosticSeverity.ERROR,
                    category = DiagnosticCategory.STRUCTURE,
                    title = "Missing Gradle build configuration",
                    explanation = "No build.gradle, build.gradle.kts, or pubspec.yaml file was found in the uploaded archive.",
                    suggestedFix = "Ensure you zipped the Android project root containing settings.gradle.kts and app/build.gradle.kts.",
                    filePath = relPaths.firstOrNull() ?: "root",
                    line = 1,
                    column = 1,
                    snippet = "",
                    ruleId = "STRUCT_NO_GRADLE"
                )
            )
        }
        if (!hasManifest) {
            results.add(
                makeDiagnostic(
                    projectId = projectId,
                    severity = DiagnosticSeverity.ERROR,
                    category = DiagnosticCategory.MANIFEST,
                    title = "Missing AndroidManifest.xml",
                    explanation = "No AndroidManifest.xml was detected in the project tree. APK/AAB packaging requires a main manifest.",
                    suggestedFix = "Restore app/src/main/AndroidManifest.xml or android/app/src/main/AndroidManifest.xml.",
                    filePath = relPaths.firstOrNull() ?: "root",
                    line = 1,
                    column = 1,
                    snippet = "",
                    ruleId = "MANIFEST_MISSING"
                )
            )
        }

        // Check wrapper vs AGP compatibility
        checkGradleAndAgpCompatibility(projectId, root, files, results)

        // Check each file
        for (file in files) {
            if (file.length() > 750_000L) continue
            val rel = file.relativeTo(root).path.replace('\\', '/')
            results.addAll(analyzeSingleFile(projectId, workspacePath, rel, root))
        }

        return results.sortedWith(
            compareByDescending<DiagnosticRecord> { it.severity.weight }
                .thenBy { it.filePath }
                .thenBy { it.line }
        )
    }

    fun analyzeSingleFile(
        projectId: String,
        workspacePath: String,
        relativePath: String,
        rootOverride: File? = null
    ): List<DiagnosticRecord> {
        val root = rootOverride ?: File(workspacePath)
        val file = File(root, relativePath)
        if (!file.exists() || !file.isFile || file.length() > 750_000L) return emptyList()

        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        val lines = text.split('\n')
        val name = file.name
        val ext = file.extension.lowercase(Locale.ROOT)
        val out = mutableListOf<DiagnosticRecord>()

        when {
            name == "AndroidManifest.xml" -> analyzeManifest(projectId, relativePath, text, lines, out)
            name == "build.gradle" || name == "build.gradle.kts" -> analyzeGradleFile(projectId, relativePath, text, lines, out)
            name == "libs.versions.toml" -> analyzeVersionCatalog(projectId, relativePath, lines, out)
            name == "pubspec.yaml" -> analyzePubspec(projectId, root, relativePath, text, lines, out)
            ext == "xml" -> validateXmlWellFormed(projectId, relativePath, text, lines, out)
            ext == "kt" || ext == "java" || ext == "dart" -> analyzeSourceCode(projectId, relativePath, ext, text, lines, out)
        }

        // Security secret scan across text config/source files
        if (ext in setOf("kt", "kts", "java", "dart", "xml", "gradle", "properties", "yaml", "yml", "json")) {
            scanForSecrets(projectId, relativePath, lines, out)
        }

        return out
    }

    private fun analyzeManifest(
        projectId: String,
        rel: String,
        text: String,
        lines: List<String>,
        out: MutableList<DiagnosticRecord>
    ) {
        validateXmlWellFormed(projectId, rel, text, lines, out)

        var hasMainAction = false
        lines.forEachIndexed { idx, line ->
            val ln = idx + 1
            if (line.contains("android.intent.action.MAIN")) hasMainAction = true

            if (line.contains("""android:debuggable="true"""")) {
                out.add(
                    makeDiagnostic(
                        projectId, DiagnosticSeverity.SECURITY, DiagnosticCategory.MANIFEST,
                        "Debuggable flag enabled in manifest",
                        "android:debuggable=\"true\" allows attackers to attach debuggers and inspect runtime memory in release builds.",
                        "Remove android:debuggable=\"true\" or set it to \"false\" for release artifacts.",
                        rel, ln, line.indexOf("debuggable").coerceAtLeast(0) + 1, line.trim(),
                        "MANIFEST_DEBUGGABLE",
                        replacementHint = line.replace("""android:debuggable="true"""", """android:debuggable="false"""")
                    )
                )
            }
            if (line.contains("""android:usesCleartextTraffic="true"""")) {
                out.add(
                    makeDiagnostic(
                        projectId, DiagnosticSeverity.SECURITY, DiagnosticCategory.SECURITY,
                        "Cleartext HTTP traffic allowed",
                        "Enabling usesCleartextTraffic=\"true\" permits unencrypted HTTP requests vulnerable to interception.",
                        "Set android:usesCleartextTraffic=\"false\" and use HTTPS endpoints.",
                        rel, ln, line.indexOf("usesCleartextTraffic").coerceAtLeast(0) + 1, line.trim(),
                        "MANIFEST_CLEARTEXT",
                        replacementHint = line.replace("""android:usesCleartextTraffic="true"""", """android:usesCleartextTraffic="false"""")
                    )
                )
            }
            broadPermissions.forEach { (perm, advice) ->
                if (line.contains(perm)) {
                    out.add(
                        makeDiagnostic(
                            projectId, DiagnosticSeverity.WARNING, DiagnosticCategory.MANIFEST,
                            "Sensitive storage permission: ${perm.substringAfterLast('.')}",
                            "Google Play policy restricts broad media/storage permissions on modern Android targets.",
                            advice,
                            rel, ln, line.indexOf(perm).coerceAtLeast(0) + 1, line.trim(),
                            "MANIFEST_STORAGE_PERM"
                        )
                    )
                }
            }
        }

        // Check exported attribute on components with intent-filter
        val componentRegex = Regex("""<(activity|service|receiver)\b([\s\S]*?)>""")
        componentRegex.findAll(text).forEach { match ->
            val tag = match.groupValues[1]
            val attrs = match.groupValues[2]
            val endTagIdx = text.indexOf("</$tag>", match.range.last)
            val body = if (endTagIdx > match.range.last) text.substring(match.range.last, endTagIdx) else ""
            if (body.contains("<intent-filter") && !attrs.contains("android:exported=")) {
                val lineNum = text.substring(0, match.range.first).count { it == '\n' } + 1
                val snippet = lines.getOrNull(lineNum - 1)?.trim().orEmpty()
                out.add(
                    makeDiagnostic(
                        projectId, DiagnosticSeverity.ERROR, DiagnosticCategory.MANIFEST,
                        "Missing android:exported on <$tag>",
                        "Apps targeting Android 12 (API 31+) fail to install if a <$tag> with an <intent-filter> omits android:exported.",
                        "Add android:exported=\"true\" (for launcher/external intents) or android:exported=\"false\".",
                        rel, lineNum, 1, snippet,
                        "MANIFEST_MISSING_EXPORTED"
                    )
                )
            }
        }

        if (!rel.contains("debug/") && !rel.contains("profile/") && text.contains("<application") && !hasMainAction && rel.contains("src/main/")) {
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.INFO, DiagnosticCategory.MANIFEST,
                    "No MAIN launcher activity declared",
                    "This manifest does not declare android.intent.action.MAIN. Verify another merged manifest provides a launcher.",
                    "If this is an app module, add MAIN and LAUNCHER intent-filter entries to your entry Activity.",
                    rel, 1, 1, lines.firstOrNull()?.trim().orEmpty(),
                    "MANIFEST_NO_LAUNCHER"
                )
            )
        }
    }

    private fun analyzeGradleFile(
        projectId: String,
        rel: String,
        text: String,
        lines: List<String>,
        out: MutableList<DiagnosticRecord>
    ) {
        val isAppModule = text.contains("com.android.application") || text.contains("applicationId")
        val seenDeps = mutableMapOf<String, Int>()
        val depRegex = Regex("""(?:implementation|api|kapt|ksp)\s*\(?\s*["']([^"':]+:[^"':]+):([^"']+)["']""")

        var compileSdkVal: Int? = null
        var targetSdkVal: Int? = null
        var minSdkVal: Int? = null

        lines.forEachIndexed { idx, line ->
            val ln = idx + 1
            val trimmed = line.trim()

            if (trimmed.contains("jcenter()")) {
                out.add(
                    makeDiagnostic(
                        projectId, DiagnosticSeverity.ERROR, DiagnosticCategory.GRADLE,
                        "Deprecated jcenter() repository",
                        "JCenter is shut down and causes Gradle sync/build failures on missing or uncached artifacts.",
                        "Replace jcenter() with mavenCentral().",
                        rel, ln, line.indexOf("jcenter").coerceAtLeast(0) + 1, trimmed,
                        "GRADLE_JCENTER",
                        replacementHint = line.replace("jcenter()", "mavenCentral()")
                    )
                )
            }
            if (trimmed.contains("http://") && !trimmed.contains("schemas.android.com") && !trimmed.startsWith("//")) {
                out.add(
                    makeDiagnostic(
                        projectId, DiagnosticSeverity.SECURITY, DiagnosticCategory.GRADLE,
                        "Insecure HTTP URL in Gradle script",
                        "Gradle blocks insecure HTTP Maven repositories by default due to supply-chain hijacking risk.",
                        "Upgrade the URL to https://.",
                        rel, ln, line.indexOf("http://").coerceAtLeast(0) + 1, trimmed,
                        "GRADLE_HTTP_REPO",
                        replacementHint = line.replace("http://", "https://")
                    )
                )
            }
            if (trimmed.contains("isMinifyEnabled = false") || trimmed.contains("minifyEnabled false")) {
                out.add(
                    makeDiagnostic(
                        projectId, DiagnosticSeverity.INFO, DiagnosticCategory.GRADLE,
                        "R8/ProGuard shrinking disabled",
                        "Disabling minification keeps unused bytecode and increases APK/AAB release size.",
                        "Consider enabling isMinifyEnabled = true with tested ProGuard keep rules for release builds.",
                        rel, ln, 1, trimmed,
                        "GRADLE_MINIFY_OFF"
                    )
                )
            }

            // SDK parsing
            Regex("""compileSdk(?:Version)?\s*(?:=\s*release\((\d+)\)|=?\s*(\d+))""").find(line)?.let { m ->
                val v = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toIntOrNull()
                if (v != null) {
                    compileSdkVal = v
                    if (v < 34) {
                        out.add(
                            makeDiagnostic(
                                projectId, DiagnosticSeverity.WARNING, DiagnosticCategory.SDK,
                                "Outdated compileSdk ($v)",
                                "Modern AndroidX libraries and Google Play target requirements expect compileSdk 34 or higher.",
                                "Update compileSdk to 35 or newer after verifying dependency compatibility.",
                                rel, ln, 1, trimmed,
                                "SDK_LOW_COMPILE"
                            )
                        )
                    }
                }
            }
            Regex("""targetSdk(?:Version)?\s*=?\s*(\d+)""").find(line)?.let { m ->
                val v = m.groupValues[1].toIntOrNull()
                if (v != null) {
                    targetSdkVal = v
                    if (v < 34) {
                        out.add(
                            makeDiagnostic(
                                projectId, DiagnosticSeverity.WARNING, DiagnosticCategory.SDK,
                                "Outdated targetSdk ($v)",
                                "Google Play requires new apps and updates to target recent Android API levels (34+).",
                                "Raise targetSdk to 35 and review behavioral changes (exported flags, notifications, storage).",
                                rel, ln, 1, trimmed,
                                "SDK_LOW_TARGET"
                            )
                        )
                    }
                }
            }
            Regex("""minSdk(?:Version)?\s*=?\s*(\d+)""").find(line)?.let { m ->
                minSdkVal = m.groupValues[1].toIntOrNull()
            }

            // Duplicate / conflicting dependency coordinates
            depRegex.find(line)?.let { m ->
                val coord = m.groupValues[1]
                val prevLine = seenDeps[coord]
                if (prevLine != null) {
                    out.add(
                        makeDiagnostic(
                            projectId, DiagnosticSeverity.WARNING, DiagnosticCategory.DEPENDENCY,
                            "Duplicate dependency: $coord",
                            "Dependency $coord is declared more than once (first seen on line $prevLine), risking version conflicts.",
                            "Keep a single declaration or centralize versions in gradle/libs.versions.toml.",
                            rel, ln, 1, trimmed,
                            "DEP_DUPLICATE"
                        )
                    )
                } else {
                    seenDeps[coord] = ln
                }
            }
        }

        if (isAppModule && !text.contains("namespace")) {
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.WARNING, DiagnosticCategory.GRADLE,
                    "Missing namespace in Android module",
                    "AGP 8.0+ requires specifying namespace in the android { } block rather than relying on manifest package attributes.",
                    "Add namespace = \"com.yourcompany.app\" inside android { }.",
                    rel, 1, 1, lines.firstOrNull()?.trim().orEmpty(),
                    "GRADLE_MISSING_NAMESPACE"
                )
            )
        }

        if (minSdkVal != null && targetSdkVal != null && minSdkVal!! > targetSdkVal!!) {
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.ERROR, DiagnosticCategory.SDK,
                    "minSdk ($minSdkVal) exceeds targetSdk ($targetSdkVal)",
                    "Gradle will reject builds where minSdk is higher than targetSdk or compileSdk.",
                    "Lower minSdk or raise targetSdk/compileSdk so minSdk <= targetSdk <= compileSdk.",
                    rel, 1, 1, "",
                    "SDK_MIN_GT_TARGET"
                )
            )
        }
        if (targetSdkVal != null && compileSdkVal != null && targetSdkVal!! > compileSdkVal!!) {
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.ERROR, DiagnosticCategory.SDK,
                    "targetSdk ($targetSdkVal) exceeds compileSdk ($compileSdkVal)",
                    "Targeting an API level higher than compileSdk causes resource and API resolution errors.",
                    "Increase compileSdk to at least $targetSdkVal.",
                    rel, 1, 1, "",
                    "SDK_TARGET_GT_COMPILE"
                )
            )
        }

        checkBalancedDelimiters(projectId, rel, "gradle", text, lines, out)
    }

    private fun analyzeVersionCatalog(
        projectId: String,
        rel: String,
        lines: List<String>,
        out: MutableList<DiagnosticRecord>
    ) {
        var kotlinVer: String? = null
        var kspVer: String? = null
        var kspLine = 1

        lines.forEachIndexed { idx, line ->
            val ln = idx + 1
            Regex("""(?m)^kotlin\s*=\s*["']([^"']+)["']""").find(line)?.let {
                kotlinVer = it.groupValues[1]
            }
            Regex("""(?m)^(?:googleDevtoolsKsp|ksp)\s*=\s*["']([^"']+)["']""").find(line)?.let {
                kspVer = it.groupValues[1]
                kspLine = ln
            }
        }

        if (kotlinVer != null && kspVer != null && kspVer!!.contains("-") && !kspVer!!.startsWith(kotlinVer!!)) {
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.ERROR, DiagnosticCategory.SDK,
                    "KSP/Kotlin version mismatch ($kspVer vs $kotlinVer)",
                    "Legacy KSP versions prefixed with Kotlin version must match kotlin=$kotlinVer to avoid compilation failure.",
                    "Update KSP version to match Kotlin $kotlinVer.",
                    rel, kspLine, 1, lines.getOrNull(kspLine - 1)?.trim().orEmpty(),
                    "GRADLE_KSP_MISMATCH"
                )
            )
        }
    }

    private fun analyzePubspec(
        projectId: String,
        root: File,
        rel: String,
        text: String,
        lines: List<String>,
        out: MutableList<DiagnosticRecord>
    ) {
        if (!File(root, "android").exists()) {
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.ERROR, DiagnosticCategory.DART,
                    "Missing Flutter android/ platform folder",
                    "This Flutter project has pubspec.yaml but no android/ directory to build APK/AAB artifacts.",
                    "Run 'flutter create --platforms=android .' to regenerate the Android host project.",
                    rel, 1, 1, lines.firstOrNull()?.trim().orEmpty(),
                    "FLUTTER_NO_ANDROID"
                )
            )
        }
        if (!Regex("""(?m)^name:\s*\S+""").containsMatchIn(text)) {
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.ERROR, DiagnosticCategory.DART,
                    "Missing package name in pubspec.yaml",
                    "Flutter requires a valid snake_case 'name:' field in pubspec.yaml.",
                    "Add 'name: your_app_name' at the top of pubspec.yaml.",
                    rel, 1, 1, "",
                    "FLUTTER_NO_NAME"
                )
            )
        }
        if (!Regex("""(?m)^version:\s*\S+""").containsMatchIn(text)) {
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.WARNING, DiagnosticCategory.DART,
                    "Missing version field in pubspec.yaml",
                    "No version/build number declared; release artifacts require versionName+versionCode.",
                    "Add 'version: 1.0.0+1' to pubspec.yaml.",
                    rel, 1, 1, "",
                    "FLUTTER_NO_VERSION"
                )
            )
        }
    }

    private fun checkGradleAndAgpCompatibility(
        projectId: String,
        root: File,
        files: List<File>,
        out: MutableList<DiagnosticRecord>
    ) {
        val wrapper = files.firstOrNull { it.name == "gradle-wrapper.properties" } ?: return
        val wrapperRel = wrapper.relativeTo(root).path.replace('\\', '/')
        val wLines = runCatching { wrapper.readLines() }.getOrDefault(emptyList())
        val gradleLineIdx = wLines.indexOfFirst { it.contains("distributionUrl") }
        val gradleLine = if (gradleLineIdx >= 0) wLines[gradleLineIdx] else ""
        val gradleVer = Regex("""gradle-([0-9]+)\.([0-9]+)""").find(gradleLine)
        val gradleMajor = gradleVer?.groupValues?.get(1)?.toIntOrNull()

        val toml = files.firstOrNull { it.name == "libs.versions.toml" }
        val agpText = toml?.let { runCatching { it.readText() }.getOrNull() }.orEmpty()
        val agpMajor = Regex("""(?m)^agp\s*=\s*["'](\d+)\.""").find(agpText)?.groupValues?.get(1)?.toIntOrNull()

        if (gradleMajor != null && agpMajor != null && agpMajor >= 8 && gradleMajor < 8) {
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.ERROR, DiagnosticCategory.SDK,
                    "Gradle $gradleMajor.x incompatible with AGP $agpMajor.x",
                    "Android Gradle Plugin $agpMajor requires Gradle 8.0 or newer (and JDK 17+).",
                    "Upgrade distributionUrl in gradle-wrapper.properties to Gradle 8.x+.",
                    wrapperRel, (gradleLineIdx + 1).coerceAtLeast(1), 1, gradleLine.trim(),
                    "GRADLE_AGP_COMPAT"
                )
            )
        }
    }

    private fun validateXmlWellFormed(
        projectId: String,
        rel: String,
        text: String,
        lines: List<String>,
        out: MutableList<DiagnosticRecord>
    ) {
        try {
            val factory = XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = true
            val parser = factory.newPullParser()
            parser.setInput(StringReader(text))
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                event = parser.next()
            }
        } catch (e: XmlPullParserException) {
            val ln = e.lineNumber.coerceAtLeast(1)
            val col = e.columnNumber.coerceAtLeast(1)
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.ERROR, DiagnosticCategory.XML,
                    "Malformed XML syntax",
                    e.message?.lineSequence()?.firstOrNull()?.take(180) ?: "XML parser failed to read document.",
                    "Inspect line $ln, column $col for unclosed tags, missing quotes, or invalid attributes.",
                    rel, ln, col, lines.getOrNull(ln - 1)?.trim().orEmpty(),
                    "XML_SYNTAX_ERROR"
                )
            )
        }
    }

    private fun analyzeSourceCode(
        projectId: String,
        rel: String,
        ext: String,
        text: String,
        lines: List<String>,
        out: MutableList<DiagnosticRecord>
    ) {
        val category = when (ext) {
            "kt" -> DiagnosticCategory.KOTLIN
            "java" -> DiagnosticCategory.JAVA
            else -> DiagnosticCategory.DART
        }

        checkBalancedDelimiters(projectId, rel, ext, text, lines, out)

        var jsEnabled = false
        var jsBridgeLine: Int? = null

        lines.forEachIndexed { idx, line ->
            val ln = idx + 1
            val trimmed = line.trim()

            if (trimmed.contains("javaScriptEnabled = true") || trimmed.contains("setJavaScriptEnabled(true)")) {
                jsEnabled = true
            }
            if (trimmed.contains("addJavascriptInterface(")) {
                jsBridgeLine = ln
            }
            if (trimmed.contains("handler.proceed()") && text.contains("onReceivedSslError")) {
                out.add(
                    makeDiagnostic(
                        projectId, DiagnosticSeverity.SECURITY, DiagnosticCategory.SECURITY,
                        "SSL certificate error bypassed in WebView",
                        "Calling handler.proceed() inside onReceivedSslError disables TLS validation and enables man-in-the-middle attacks.",
                        "Replace handler.proceed() with handler.cancel() and display an error state.",
                        rel, ln, 1, trimmed,
                        "WEBVIEW_SSL_BYPASS",
                        replacementHint = line.replace("handler.proceed()", "handler.cancel()")
                    )
                )
            }
            if (trimmed.contains("setAllowFileAccessFromFileURLs(true)") || trimmed.contains("allowFileAccessFromFileURLs = true")) {
                out.add(
                    makeDiagnostic(
                        projectId, DiagnosticSeverity.SECURITY, DiagnosticCategory.SECURITY,
                        "WebView local file URL access enabled",
                        "Allowing file:// URLs to read other local files exposes private app data to untrusted HTML/JS.",
                        "Set allowFileAccessFromFileURLs to false.",
                        rel, ln, 1, trimmed,
                        "WEBVIEW_FILE_ACCESS"
                    )
                )
            }
            if (trimmed.contains("FIXME:") || trimmed.contains("TODO:") && trimmed.contains("fix", ignoreCase = true)) {
                out.add(
                    makeDiagnostic(
                        projectId, DiagnosticSeverity.INFO, category,
                        "Unresolved code marker",
                        "Developer left an unresolved TODO/FIXME note that may impact release behavior.",
                        "Review and resolve the comment before publishing your release artifact.",
                        rel, ln, 1, trimmed.take(120),
                        "CODE_TODO"
                    )
                )
            }
        }

        if (jsEnabled && jsBridgeLine != null) {
            val ln = jsBridgeLine!!
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.SECURITY, DiagnosticCategory.SECURITY,
                    "WebView JavaScript bridge with JS enabled",
                    "Combining addJavascriptInterface with JavaScript enabled requires strict URL origin allow-listing and @JavascriptInterface annotations.",
                    "Restrict loaded URLs to trusted HTTPS origins and validate all inputs crossing the bridge.",
                    rel, ln, 1, lines.getOrNull(ln - 1)?.trim().orEmpty(),
                    "WEBVIEW_JS_BRIDGE"
                )
            )
        }
    }

    private fun checkBalancedDelimiters(
        projectId: String,
        rel: String,
        ext: String,
        text: String,
        lines: List<String>,
        out: MutableList<DiagnosticRecord>
    ) {
        val cat = when (ext) {
            "kt" -> DiagnosticCategory.KOTLIN
            "java" -> DiagnosticCategory.JAVA
            "dart" -> DiagnosticCategory.DART
            else -> DiagnosticCategory.GRADLE
        }
        val stack = ArrayDeque<Triple<Char, Int, Int>>()
        var lineNum = 1
        var col = 0
        var inSingle = false
        var inDouble = false
        var inLineComment = false
        var inBlockComment = false
        var i = 0

        while (i < text.length) {
            val c = text[i]
            val next = if (i + 1 < text.length) text[i + 1] else '\u0000'
            if (c == '\n') {
                lineNum++
                col = 0
                inLineComment = false
                i++
                continue
            }
            col++

            if (inLineComment) {
                i++
                continue
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false
                    i += 2
                    col++
                    continue
                }
                i++
                continue
            }
            if ((inSingle || inDouble) && c == '\\') {
                i += 2
                col++
                continue
            }
            if (!inSingle && !inDouble) {
                if (c == '/' && next == '/') {
                    inLineComment = true
                    i += 2
                    col++
                    continue
                }
                if (c == '/' && next == '*') {
                    inBlockComment = true
                    i += 2
                    col++
                    continue
                }
            }
            if (c == '"' && !inSingle) {
                inDouble = !inDouble
                i++
                continue
            }
            if (c == '\'' && !inDouble && ext != "kt") {
                inSingle = !inSingle
                i++
                continue
            }
            if (!inSingle && !inDouble) {
                when (c) {
                    '{', '(' -> stack.addLast(Triple(c, lineNum, col))
                    '}', ')' -> {
                        val expected = if (c == '}') '{' else '('
                        if (stack.isEmpty() || stack.last().first != expected) {
                            out.add(
                                makeDiagnostic(
                                    projectId, DiagnosticSeverity.ERROR, cat,
                                    "Unmatched closing '$c'",
                                    "Found closing delimiter '$c' at line $lineNum:$col with no matching '$expected'.",
                                    "Remove the extra '$c' or add the missing opening '$expected'.",
                                    rel, lineNum, col, lines.getOrNull(lineNum - 1)?.trim().orEmpty(),
                                    "SYNTAX_UNMATCHED_CLOSE"
                                )
                            )
                            return
                        } else {
                            stack.removeLast()
                        }
                    }
                }
            }
            i++
        }

        if (stack.isNotEmpty()) {
            val (ch, ln, c) = stack.last()
            out.add(
                makeDiagnostic(
                    projectId, DiagnosticSeverity.ERROR, cat,
                    "Unclosed delimiter '$ch'",
                    "Opening '$ch' at line $ln:$c was never closed before end of file.",
                    "Add the matching closing '${if (ch == '{') '}' else ')'}' delimiter.",
                    rel, ln, c, lines.getOrNull(ln - 1)?.trim().orEmpty(),
                    "SYNTAX_UNCLOSED_OPEN"
                )
            )
        }
    }

    private fun scanForSecrets(
        projectId: String,
        rel: String,
        lines: List<String>,
        out: MutableList<DiagnosticRecord>
    ) {
        if (rel.endsWith(".example") || rel.contains("test/")) return
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("#")) return@forEachIndexed
            secretPatterns.forEach { (label, regex) ->
                val match = regex.find(line)
                if (match != null) {
                    out.add(
                        makeDiagnostic(
                            projectId, DiagnosticSeverity.SECURITY, DiagnosticCategory.SECURITY,
                            "Potential hardcoded secret: $label",
                            "Committed API keys, tokens, or signing passwords can be extracted from APKs and source archives.",
                            "Move secrets to environment variables / CI Secrets / Secrets panel instead of source code.",
                            rel, idx + 1, match.range.first + 1,
                            trimmed.replace(match.value, "[REDACTED]").take(120),
                            "SEC_HARDCODED_SECRET"
                        )
                    )
                }
            }
        }
    }

    private fun makeDiagnostic(
        projectId: String,
        severity: DiagnosticSeverity,
        category: DiagnosticCategory,
        title: String,
        explanation: String,
        suggestedFix: String,
        filePath: String,
        line: Int,
        column: Int,
        snippet: String,
        ruleId: String,
        replacementHint: String? = null
    ) = DiagnosticRecord(
        id = UUID.randomUUID().toString(),
        projectId = projectId,
        severity = severity,
        category = category,
        title = title,
        explanation = explanation,
        suggestedFix = suggestedFix,
        filePath = filePath,
        fileName = filePath.substringAfterLast('/'),
        line = line.coerceAtLeast(1),
        column = column.coerceAtLeast(1),
        codeSnippet = snippet,
        ruleId = ruleId,
        replacementHint = replacementHint
    )
}
