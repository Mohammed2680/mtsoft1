package com.example.data.engine

import com.example.data.model.BuildConfigState
import com.example.data.model.BuildLogEntry
import com.example.data.model.BuildLogLevel
import com.example.data.model.DiagnosticRecord
import com.example.data.model.ProjectRecord
import com.example.data.model.RemoteArtifactInfo
import com.example.data.model.WorkerHealthStatus
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class RemoteBuildClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES)
        .build()

    private val healthClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun checkHealth(rawUrl: String): WorkerHealthStatus {
        val baseUrl = rawUrl.trim().removeSuffix("/")
        if (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            return WorkerHealthStatus.Offline("Enter a valid http:// or https:// worker URL.")
        }
        val started = System.currentTimeMillis()
        return try {
            val req = Request.Builder()
                .url("$baseUrl/health")
                .get()
                .build()
            healthClient.newCall(req).execute().use { res ->
                val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                if (!res.isSuccessful) {
                    return WorkerHealthStatus.Offline("Server returned HTTP ${res.code} ${res.message}")
                }
                val body = res.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull()
                    ?: return WorkerHealthStatus.Offline("Invalid JSON response from /health endpoint.")
                WorkerHealthStatus.Online(
                    jdkVersion = json.optString("jdk", "unknown").take(40),
                    androidSdk = json.optString("androidSdk", "unknown"),
                    flutterAvailable = json.optBoolean("flutter", false),
                    activeJobs = json.optInt("activeJobs", 0),
                    latencyMs = latency
                )
            }
        } catch (e: Exception) {
            WorkerHealthStatus.Offline(e.localizedMessage ?: "Unable to connect to build worker.")
        }
    }

    fun dispatchRemoteBuild(
        cacheDir: File,
        project: ProjectRecord,
        diagnostics: List<DiagnosticRecord>,
        config: BuildConfigState,
        workspaceManager: WorkspaceManager,
        onLog: (BuildLogEntry) -> Unit,
        onArtifactFound: (RemoteArtifactInfo) -> Unit
    ): Boolean {
        val baseUrl = config.remoteWorkerUrl.trim().removeSuffix("/")
        if (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            onLog(log(BuildLogLevel.ERROR, "Invalid build worker URL. Use https://<your-worker-host>."))
            return false
        }

        val tempZip = File(cacheDir, "build_payload_${System.currentTimeMillis()}.zip")
        val checksums = mutableMapOf<String, String>()
        val discoveredArtifacts = mutableListOf<RemoteArtifactInfo>()

        return try {
            onLog(log(BuildLogLevel.INFO, "Packaging isolated source workspace (keystores & secrets excluded)..."))
            FileOutputStream(tempZip).use { fos ->
                workspaceManager.exportCiBuildBundleZip(project, diagnostics, config, fos)
            }
            onLog(log(BuildLogLevel.CMD, "POST $baseUrl/api/v1/build (${config.target.gradleTask})"))

            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("project_name", project.name)
                .addFormDataPart("module", config.selectedModule)
                .addFormDataPart("task", config.target.gradleTask)
                .addFormDataPart("target", config.target.name)
                .addFormDataPart("minify", config.minifyEnabled.toString())
                .addFormDataPart(
                    "source_zip",
                    "${project.name}.zip",
                    tempZip.asRequestBody("application/zip".toMediaType())
                )
                .build()

            val request = Request.Builder()
                .url("$baseUrl/api/v1/build")
                .post(body)
                .header("Accept", "text/plain, text/event-stream")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    onLog(log(BuildLogLevel.ERROR, "Remote worker responded with HTTP ${response.code}: ${response.message}"))
                    return false
                }
                val stream = response.body?.byteStream()
                if (stream == null) {
                    onLog(log(BuildLogLevel.ERROR, "Remote worker returned an empty stream."))
                    return false
                }
                BufferedReader(InputStreamReader(stream)).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        when {
                            line.startsWith("ARTIFACT_URL:") -> {
                                val relPath = line.removePrefix("ARTIFACT_URL:").trim()
                                val fullUrl = if (relPath.startsWith("http")) relPath else baseUrl + relPath
                                val fileName = relPath.substringAfterLast('/')
                                val info = RemoteArtifactInfo(
                                    fileName = java.net.URLDecoder.decode(fileName, "UTF-8"),
                                    downloadUrl = fullUrl
                                )
                                discoveredArtifacts.add(info)
                                onLog(log(BuildLogLevel.SUCCESS, "Artifact ready: ${info.fileName}"))
                            }
                            line.startsWith("ARTIFACT_SHA256:") -> {
                                val payload = line.removePrefix("ARTIFACT_SHA256:").trim()
                                val fname = payload.substringBefore('=')
                                val hash = payload.substringAfter('=', "")
                                if (fname.isNotEmpty() && hash.isNotEmpty()) {
                                    checksums[fname] = hash
                                }
                            }
                            else -> {
                                val level = when {
                                    line.contains("error", ignoreCase = true) || line.contains("FAILED") -> BuildLogLevel.ERROR
                                    line.contains("warn", ignoreCase = true) -> BuildLogLevel.WARN
                                    line.contains("BUILD SUCCESSFUL", ignoreCase = true) -> BuildLogLevel.SUCCESS
                                    else -> BuildLogLevel.INFO
                                }
                                onLog(log(level, line))
                            }
                        }
                        line = reader.readLine()
                    }
                }
                discoveredArtifacts.forEach { info ->
                    onArtifactFound(info.copy(sha256 = checksums[info.fileName]))
                }
                onLog(log(BuildLogLevel.SUCCESS, "Remote worker stream finished."))
                true
            }
        } catch (e: Exception) {
            onLog(log(BuildLogLevel.ERROR, "Could not reach remote build worker: ${e.localizedMessage ?: e.javaClass.simpleName}"))
            false
        } finally {
            tempZip.delete()
        }
    }

    fun downloadArtifactToStream(downloadUrl: String, outputStream: OutputStream) {
        val req = Request.Builder().url(downloadUrl).get().build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw IllegalStateException("Failed to download artifact: HTTP ${res.code}")
            }
            val body = res.body ?: throw IllegalStateException("Empty artifact response.")
            body.byteStream().use { src ->
                outputStream.use { dst ->
                    src.copyTo(dst)
                }
            }
        }
    }

    private fun log(level: BuildLogLevel, message: String) =
        BuildLogEntry(timeFmt.format(Date()), level, message)
}
