package com.example.data.engine

import com.example.data.model.ProjectRecord
import java.io.File

/**
 * Prepares imported Android/Flutter projects for Google Play Console release builds
 * by safely patching version codes, env-var-driven signingConfigs, and ProGuard rules.
 * Never writes or hardcodes signing passwords.
 */
class ReleasePrepManager {

    data class PatchResult(
        val relativePath: String,
        val updatedContent: String,
        val summary: String
    )

    fun bumpVersionPatch(project: ProjectRecord): PatchResult {
        val root = File(project.workspacePath)
        val candidates = listOf(
            "app/build.gradle.kts",
            "app/build.gradle",
            "android/app/build.gradle.kts",
            "android/app/build.gradle",
            "build.gradle.kts",
            "build.gradle"
        )
        val targetRel = candidates.firstOrNull { File(root, it).isFile }
            ?: if (File(root, "pubspec.yaml").isFile) "pubspec.yaml"
            else throw IllegalStateException("No build.gradle(.kts) or pubspec.yaml found to bump version.")

        val file = File(root, targetRel)
        val original = file.readText(Charsets.UTF_8)

        if (targetRel == "pubspec.yaml") {
            val regex = Regex("""(?m)^(version:\s*)(\d+\.\d+\.\d+)\+(\d+)""")
            val match = regex.find(original)
                ?: throw IllegalStateException("Could not find 'version: x.y.z+code' in pubspec.yaml.")
            val oldName = match.groupValues[2]
            val oldCode = match.groupValues[3].toInt()
            val newCode = oldCode + 1
            val newName = incrementPatch(oldName)
            val updated = regex.replaceFirst(original, "${match.groupValues[1]}$newName+$newCode")
            return PatchResult(targetRel, updated, "Bumped version $oldName+$oldCode → $newName+$newCode")
        }

        val vcRegex = Regex("""(versionCode\s*=?\s*)(\d+)""")
        val vcMatch = vcRegex.find(original)
            ?: throw IllegalStateException("Could not find versionCode in $targetRel.")
        val oldCode = vcMatch.groupValues[2].toInt()
        val newCode = oldCode + 1
        var updated = vcRegex.replaceFirst(original, "${vcMatch.groupValues[1]}$newCode")

        val vnRegex = Regex("""(versionName\s*=?\s*["'])([^"']+)(["'])""")
        val vnMatch = vnRegex.find(updated)
        val vnSummary = if (vnMatch != null) {
            val oldName = vnMatch.groupValues[2]
            val newName = incrementPatch(oldName)
            updated = vnRegex.replaceFirst(updated, "${vnMatch.groupValues[1]}$newName${vnMatch.groupValues[3]}")
            " ($oldName → $newName)"
        } else ""

        return PatchResult(targetRel, updated, "Bumped versionCode $oldCode → $newCode$vnSummary")
    }

    fun injectSigningConfigPatch(project: ProjectRecord): PatchResult {
        val root = File(project.workspacePath)
        val ktsRel = listOf("app/build.gradle.kts", "android/app/build.gradle.kts", "build.gradle.kts")
            .firstOrNull { File(root, it).isFile }
        val groovyRel = listOf("app/build.gradle", "android/app/build.gradle", "build.gradle")
            .firstOrNull { File(root, it).isFile }

        val targetRel = ktsRel ?: groovyRel
            ?: throw IllegalStateException("No module build.gradle(.kts) found.")
        val isKts = targetRel.endsWith(".kts")
        val content = File(root, targetRel).readText(Charsets.UTF_8)

        if (content.contains("signingConfigs")) {
            throw IllegalStateException("$targetRel already contains a signingConfigs block.")
        }

        val snippet = if (isKts) {
            """
    signingConfigs {
        create("release") {
            val ksPath = System.getenv("KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("STORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }
            """.trimEnd()
        } else {
            """
    signingConfigs {
        release {
            def ksPath = System.getenv("KEYSTORE_PATH")
            if (ksPath != null && !ksPath.isEmpty()) {
                storeFile file(ksPath)
                storePassword System.getenv("STORE_PASSWORD")
                keyAlias System.getenv("KEY_ALIAS")
                keyPassword System.getenv("KEY_PASSWORD")
            }
        }
    }
            """.trimEnd()
        }

        val anchor = Regex("""android\s*\{""").find(content)
            ?: throw IllegalStateException("Could not locate 'android {' block in $targetRel.")
        val insertAt = anchor.range.last + 1
        val updated = content.substring(0, insertAt) + "\n" + snippet + content.substring(insertAt)
        return PatchResult(targetRel, updated, "Injected env-var release signingConfigs (zero hardcoded passwords)")
    }

    fun generateProguardTemplate(project: ProjectRecord): PatchResult {
        val root = File(project.workspacePath)
        val rel = when {
            File(root, "app").isDirectory -> "app/proguard-rules.pro"
            File(root, "android/app").isDirectory -> "android/app/proguard-rules.pro"
            else -> "proguard-rules.pro"
        }
        val content = """
# Android Release Studio — Play Console ProGuard / R8 Keep Rules
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve Kotlin Metadata
-keep class kotlin.Metadata { *; }

# Preserve Parcelable creators
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Preserve WebView JavaScript interfaces
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Preserve serializable enums
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
        """.trimIndent() + "\n"
        return PatchResult(rel, content, "Generated production ProGuard/R8 rules in $rel")
    }

    fun generateKeyPropertiesExample(project: ProjectRecord): PatchResult {
        val root = File(project.workspacePath)
        val rel = if (File(root, "android").isDirectory) "android/key.properties.example" else "key.properties.example"
        val content = """
# Copy to key.properties locally (NEVER commit real passwords to Git)
storeFile=upload-keystore.p12
storePassword=YOUR_STORE_PASSWORD
keyAlias=upload
keyPassword=YOUR_KEY_PASSWORD
        """.trimIndent() + "\n"
        return PatchResult(rel, content, "Created $rel template (zero real secrets)")
    }

    private fun incrementPatch(version: String): String {
        val parts = version.split('.').toMutableList()
        val lastIdx = parts.lastIndex
        val lastNum = parts[lastIdx].toIntOrNull()
        return if (lastNum != null) {
            parts[lastIdx] = (lastNum + 1).toString()
            parts.joinToString(".")
        } else {
            "$version.1"
        }
    }
}
