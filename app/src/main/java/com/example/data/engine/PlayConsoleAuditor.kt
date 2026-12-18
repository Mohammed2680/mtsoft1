package com.example.data.engine

import com.example.data.model.KeystoreIdentity
import com.example.data.model.PlayAuditItem
import com.example.data.model.PlayAuditStatus
import com.example.data.model.PlayConsoleAuditReport
import com.example.data.model.ProjectRecord
import java.io.File
import java.util.Locale

class PlayConsoleAuditor {

    private val buzzwords = listOf("free", "best", "#1", "top ", "new ", "download now")
    private val restrictedPermissions = listOf(
        "android.permission.READ_EXTERNAL_STORAGE" to "Use Android Photo Picker or SAF OpenDocument instead.",
        "android.permission.WRITE_EXTERNAL_STORAGE" to "Scoped storage replaces WRITE_EXTERNAL_STORAGE.",
        "android.permission.READ_MEDIA_IMAGES" to "Prefer ActivityResultContracts.PickVisualMedia.",
        "android.permission.READ_MEDIA_VIDEO" to "Prefer ActivityResultContracts.PickVisualMedia.",
        "android.permission.REQUEST_INSTALL_PACKAGES" to "High-risk permission requiring Play review declaration.",
        "android.permission.QUERY_ALL_PACKAGES" to "Use explicit <queries> declarations instead.",
        "android.permission.SYSTEM_ALERT_WINDOW" to "Avoid overlay abuse; use standard dialogs/notifications.",
        "android.permission.ACCESS_BACKGROUND_LOCATION" to "Requires prominent disclosure & Play justification."
    )

    private val dclPatterns = listOf(
        "DexClassLoader",
        "PathClassLoader",
        "InMemoryDexClassLoader",
        "BaseDexClassLoader"
    )

    fun audit(project: ProjectRecord, activeKeystore: KeystoreIdentity?): PlayConsoleAuditReport {
        val root = File(project.workspacePath)
        val items = mutableListOf<PlayAuditItem>()
        if (!root.exists()) {
            return PlayConsoleAuditReport(0, false, 0, 0, 1, project.name, emptyList())
        }

        val allFiles = root.walkTopDown().filter { it.isFile }.toList()
        val relMap = allFiles.associateBy { it.relativeTo(root).path.replace('\\', '/') }

        // 1. Package Name / Application ID
        val pkg = project.packageName.trim()
        val validPkg = Regex("""^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$""").matches(pkg)
        val isExamplePkg = pkg.startsWith("com.example")
        items.add(
            PlayAuditItem(
                id = "pkg_id",
                category = "Identity",
                title = "Unique Application ID",
                status = when {
                    !validPkg -> PlayAuditStatus.FAIL
                    isExamplePkg -> PlayAuditStatus.FAIL
                    else -> PlayAuditStatus.PASS
                },
                detail = if (pkg.isBlank() || pkg == "Not specified") "Missing applicationId" else pkg,
                recommendation = when {
                    isExamplePkg -> "Google Play rejects 'com.example.*' package names. Use your own reverse-domain ID."
                    !validPkg -> "Set a lowercase reverse-DNS applicationId in app/build.gradle.kts."
                    else -> "Application ID format is valid for Play Console."
                }
            )
        )

        // 2. App Title Policy Check (<=30 chars, no emojis, no ALL CAPS, no buzzwords)
        val stringsFile = relMap.entries.firstOrNull { it.key.endsWith("res/values/strings.xml") }
        val appTitle = stringsFile?.value?.let { f ->
            runCatching {
                Regex("""<string\s+name="app_name">([^<]+)</string>""").find(f.readText())?.groupValues?.get(1)?.trim()
            }.getOrNull()
        } ?: project.name
        val hasEmoji = appTitle.any { ch -> Character.getType(ch) == Character.SURROGATE.toInt() }
        val isAllCaps = appTitle.length > 4 && appTitle == appTitle.uppercase(Locale.ROOT) && appTitle.any { it.isLetter() }
        val hasBuzzword = buzzwords.any { appTitle.lowercase(Locale.ROOT).contains(it) }
        val titleFail = appTitle.length > 30 || hasEmoji || isAllCaps || hasBuzzword
        items.add(
            PlayAuditItem(
                id = "app_title",
                category = "Store Listing",
                title = "App Title Policy (≤ 30 chars)",
                status = if (titleFail) PlayAuditStatus.WARN else PlayAuditStatus.PASS,
                detail = "\"$appTitle\" (${appTitle.length}/30 chars)",
                recommendation = when {
                    appTitle.length > 30 -> "Shorten app_name to 30 characters or fewer."
                    hasEmoji -> "Remove emojis from app_name for Play listing compliance."
                    isAllCaps -> "Avoid ALL CAPS app titles."
                    hasBuzzword -> "Remove promotional buzzwords like 'Free', 'Best', or '#1'."
                    else -> "Title complies with Google Play metadata policy."
                },
                filePath = stringsFile?.key
            )
        )

        // 3. Target & Compile SDK
        val targetSdkInt = project.targetSdk.toIntOrNull()
        val compileSdkInt = project.compileSdk.toIntOrNull()
        items.add(
            PlayAuditItem(
                id = "target_sdk",
                category = "API Level",
                title = "Google Play Target API (35+)",
                status = when {
                    targetSdkInt == null -> PlayAuditStatus.WARN
                    targetSdkInt >= 35 -> PlayAuditStatus.PASS
                    targetSdkInt == 34 -> PlayAuditStatus.WARN
                    else -> PlayAuditStatus.FAIL
                },
                detail = "targetSdk=${project.targetSdk}, compileSdk=${project.compileSdk}",
                recommendation = if (targetSdkInt != null && targetSdkInt >= 35) {
                    "Meets modern Google Play target API requirements."
                } else {
                    "Update targetSdk and compileSdk to 35+ before submitting new releases."
                }
            )
        )
        if (compileSdkInt != null && targetSdkInt != null && compileSdkInt < targetSdkInt) {
            items.add(
                PlayAuditItem(
                    id = "sdk_mismatch",
                    category = "API Level",
                    title = "compileSdk >= targetSdk",
                    status = PlayAuditStatus.FAIL,
                    detail = "compileSdk=$compileSdkInt < targetSdk=$targetSdkInt",
                    recommendation = "Raise compileSdk to match or exceed targetSdk."
                )
            )
        }

        // 4. Version Code & Name
        val vc = project.versionCode.toIntOrNull()
        items.add(
            PlayAuditItem(
                id = "versioning",
                category = "Release",
                title = "Version Code & Name",
                status = if (vc != null && vc >= 1 && project.versionName != "—") PlayAuditStatus.PASS else PlayAuditStatus.FAIL,
                detail = "versionName=${project.versionName}, versionCode=${project.versionCode}",
                recommendation = "Use a positive integer versionCode that strictly increases on every Play Console upload."
            )
        )

        // 5. Adaptive Launcher Icon
        val hasAdaptiveIcon = relMap.keys.any { it.endsWith("mipmap-anydpi-v26/ic_launcher.xml") }
        items.add(
            PlayAuditItem(
                id = "adaptive_icon",
                category = "Branding",
                title = "Adaptive Launcher Icon",
                status = if (hasAdaptiveIcon) PlayAuditStatus.PASS else PlayAuditStatus.WARN,
                detail = if (hasAdaptiveIcon) "ic_launcher.xml present" else "Missing mipmap-anydpi-v26/ic_launcher.xml",
                recommendation = if (hasAdaptiveIcon) {
                    "Adaptive launcher icon resource detected."
                } else {
                    "Provide an adaptive launcher icon (<adaptive-icon>) for Android 8+ devices."
                }
            )
        )

        // 6. Manifest Policy Checks (restricted permissions, debuggable, cleartext, FGS)
        val mainManifest = relMap.entries.firstOrNull { it.key.endsWith("src/main/AndroidManifest.xml") }
        if (mainManifest != null) {
            val text = runCatching { mainManifest.value.readText() }.getOrDefault("")
            val lines = text.split('\n')

            val foundRestricted = restrictedPermissions.filter { (perm, _) -> text.contains(perm) }
            if (foundRestricted.isEmpty()) {
                items.add(
                    PlayAuditItem(
                        id = "permissions_min",
                        category = "Policy",
                        title = "Least-Privilege Permissions",
                        status = PlayAuditStatus.PASS,
                        detail = "No restricted storage/overlay/install permissions found",
                        recommendation = "Great — zero high-risk Play policy permissions detected.",
                        filePath = mainManifest.key
                    )
                )
            } else {
                foundRestricted.forEach { (perm, advice) ->
                    val ln = (lines.indexOfFirst { it.contains(perm) } + 1).coerceAtLeast(1)
                    items.add(
                        PlayAuditItem(
                            id = "perm_${perm.substringAfterLast('.')}",
                            category = "Policy",
                            title = "Restricted: ${perm.substringAfterLast('.')}",
                            status = PlayAuditStatus.WARN,
                            detail = "Declared at line $ln of ${mainManifest.key}",
                            recommendation = advice,
                            filePath = mainManifest.key,
                            line = ln
                        )
                    )
                }
            }

            val debuggable = text.contains("""android:debuggable="true"""")
            items.add(
                PlayAuditItem(
                    id = "not_debuggable",
                    category = "Security",
                    title = "Release Debuggable Flag Off",
                    status = if (debuggable) PlayAuditStatus.FAIL else PlayAuditStatus.PASS,
                    detail = if (debuggable) "debuggable=\"true\" detected" else "Release-safe manifest flag",
                    recommendation = if (debuggable) {
                        "Google Play blocks APKs/AABs with android:debuggable=\"true\"."
                    } else {
                        "Manifest is not hardcoded as debuggable."
                    },
                    filePath = mainManifest.key
                )
            )

            val cleartext = text.contains("""android:usesCleartextTraffic="true"""")
            items.add(
                PlayAuditItem(
                    id = "cleartext",
                    category = "Security",
                    title = "HTTPS-Only Network Policy",
                    status = if (cleartext) PlayAuditStatus.WARN else PlayAuditStatus.PASS,
                    detail = if (cleartext) "usesCleartextTraffic=\"true\" enabled" else "Cleartext HTTP disabled by default",
                    recommendation = if (cleartext) {
                        "Disable usesCleartextTraffic and migrate endpoints to HTTPS."
                    } else {
                        "Encrypted network transport enforced."
                    },
                    filePath = mainManifest.key
                )
            )

            val hasFgsPerm = text.contains("FOREGROUND_SERVICE")
            val hasServiceTag = text.contains("<service")
            val missingFgsType = hasFgsPerm && hasServiceTag && !text.contains("android:foregroundServiceType")
            if (hasFgsPerm) {
                items.add(
                    PlayAuditItem(
                        id = "fgs_type",
                        category = "Policy",
                        title = "Foreground Service Type (API 34+)",
                        status = if (missingFgsType) PlayAuditStatus.FAIL else PlayAuditStatus.PASS,
                        detail = if (missingFgsType) "FOREGROUND_SERVICE declared without foregroundServiceType" else "foregroundServiceType present",
                        recommendation = "Android 14+ requires android:foregroundServiceType on every foreground <service>.",
                        filePath = mainManifest.key
                    )
                )
            }
        }

        // 7. Dynamic Code Loading Check (Prohibited by Play Policy)
        var dclHit: Pair<String, Int>? = null
        for ((rel, file) in relMap) {
            if ((rel.endsWith(".kt") || rel.endsWith(".java")) && file.length() < 350_000L) {
                val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
                lines.forEachIndexed { idx, line ->
                    if (dclHit == null && dclPatterns.any { line.contains(it) }) {
                        dclHit = rel to (idx + 1)
                    }
                }
            }
        }
        items.add(
            PlayAuditItem(
                id = "no_dcl",
                category = "Integrity",
                title = "No Dynamic Code Loading (DCL)",
                status = if (dclHit != null) PlayAuditStatus.FAIL else PlayAuditStatus.PASS,
                detail = if (dclHit != null) "Detected at ${dclHit!!.first}:${dclHit!!.second}" else "No DexClassLoader usage found",
                recommendation = if (dclHit != null) {
                    "Google Play prohibits downloading/executing external .dex/.jar/.so code at runtime."
                } else {
                    "Complies with Play Device & System Integrity policy."
                },
                filePath = dclHit?.first,
                line = dclHit?.second ?: 1
            )
        )

        // 8. Release Signing Configuration in Gradle + Active Keystore
        val appGradle = relMap.entries.firstOrNull {
            it.key == "app/build.gradle.kts" || it.key == "app/build.gradle" ||
                it.key == "android/app/build.gradle.kts" || it.key == "android/app/build.gradle"
        }
        val gradleText = appGradle?.value?.let { runCatching { it.readText() }.getOrNull() }.orEmpty()
        val hasSigningConfig = gradleText.contains("signingConfigs")
        items.add(
            PlayAuditItem(
                id = "gradle_signing",
                category = "Signing",
                title = "Release signingConfigs Configured",
                status = if (hasSigningConfig) PlayAuditStatus.PASS else PlayAuditStatus.WARN,
                detail = if (hasSigningConfig) "signingConfigs block found" else "No release signingConfigs block found",
                recommendation = if (hasSigningConfig) {
                    "Verify secrets are read from environment variables, never hardcoded."
                } else {
                    "Use 'Inject Signing Config' below to add an env-var-driven release signing block."
                },
                filePath = appGradle?.key
            )
        )

        items.add(
            PlayAuditItem(
                id = "active_keystore",
                category = "Signing",
                title = "Release Upload Keystore Ready",
                status = if (activeKeystore != null) PlayAuditStatus.PASS else PlayAuditStatus.WARN,
                detail = activeKeystore?.let { "${it.displayName} (alias: ${it.alias})" } ?: "No keystore generated/loaded",
                recommendation = if (activeKeystore != null) {
                    "Ready to sign AAB bundles directly on device or export SHA-256 for Play App Signing."
                } else {
                    "Create or upload a PKCS12 release keystore in the Signing tab."
                }
            )
        )

        // 9. Static compile/security errors summary
        items.add(
            PlayAuditItem(
                id = "static_errors",
                category = "Quality",
                title = "Zero Static Errors",
                status = when {
                    project.errorCount > 0 -> PlayAuditStatus.FAIL
                    project.securityCount > 0 -> PlayAuditStatus.WARN
                    else -> PlayAuditStatus.PASS
                },
                detail = "${project.errorCount} errors, ${project.securityCount} security findings",
                recommendation = if (project.errorCount > 0 || project.securityCount > 0) {
                    "Resolve flagged issues in the Issues tab before compiling your release AAB."
                } else {
                    "Static scan is clean."
                }
            )
        )

        val passCount = items.count { it.status == PlayAuditStatus.PASS }
        val warnCount = items.count { it.status == PlayAuditStatus.WARN }
        val failCount = items.count { it.status == PlayAuditStatus.FAIL }
        val total = items.size.coerceAtLeast(1)
        val rawScore = ((passCount * 1.0 + warnCount * 0.5) / total) * 100.0
        val score = rawScore.toInt().coerceIn(0, 100)

        return PlayConsoleAuditReport(
            scorePercent = score,
            readyForRelease = failCount == 0 && project.errorCount == 0,
            passCount = passCount,
            warnCount = warnCount,
            failCount = failCount,
            appTitle = appTitle,
            items = items
        )
    }
}
