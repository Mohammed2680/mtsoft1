package com.example.data.engine

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class GitImporter {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    data class GitArchiveCandidate(
        val archiveUrl: String,
        val displayRepoName: String,
        val branch: String
    )

    fun importRepository(
        rawUrl: String,
        branchOverride: String,
        workspaceManager: WorkspaceManager
    ): ImportedWorkspace {
        val candidates = resolveCandidates(rawUrl.trim(), branchOverride.trim())
        var lastError: String? = null

        for (candidate in candidates) {
            val request = Request.Builder()
                .url(candidate.archiveUrl)
                .header("User-Agent", "AndroidReleaseStudio/1.0")
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body
                            ?: throw IllegalStateException("Empty response body from Git host.")
                        return body.byteStream().use { stream ->
                            workspaceManager.importZipStream(stream, candidate.displayRepoName)
                        }
                    } else {
                        lastError = when (response.code) {
                            404 -> "Repository or branch '${candidate.branch}' not found (HTTP 404)."
                            401, 403 -> "Repository appears private or rate-limited (HTTP ${response.code}). Download a ZIP and upload it directly."
                            else -> "Git host returned HTTP ${response.code} for ${candidate.archiveUrl}"
                        }
                    }
                }
            } catch (e: Exception) {
                lastError = e.localizedMessage ?: "Network request failed while downloading repository."
            }
        }

        throw IllegalStateException(lastError ?: "Failed to import repository archive.")
    }

    private fun resolveCandidates(rawUrl: String, branchOverride: String): List<GitArchiveCandidate> {
        val cleaned = rawUrl.removeSuffix("/").removeSuffix(".git")
        val branches = if (branchOverride.isNotBlank()) listOf(branchOverride) else listOf("main", "master")

        if (cleaned.endsWith(".zip", ignoreCase = true)) {
            val name = cleaned.substringAfterLast('/').removeSuffix(".zip").ifBlank { "ImportedRepo" }
            return listOf(GitArchiveCandidate(cleaned, name, branchOverride.ifBlank { "archive" }))
        }

        val githubMatch = Regex("""^https?://github\.com/([^/]+)/([^/]+)$""").find(cleaned)
        if (githubMatch != null) {
            val owner = githubMatch.groupValues[1]
            val repo = githubMatch.groupValues[2]
            return branches.map { branch ->
                GitArchiveCandidate(
                    archiveUrl = "https://github.com/$owner/$repo/archive/refs/heads/$branch.zip",
                    displayRepoName = repo,
                    branch = branch
                )
            }
        }

        val gitlabMatch = Regex("""^https?://gitlab\.com/(.+)/([^/]+)$""").find(cleaned)
        if (gitlabMatch != null) {
            val path = gitlabMatch.groupValues[1] + "/" + gitlabMatch.groupValues[2]
            val repo = gitlabMatch.groupValues[2]
            return branches.map { branch ->
                GitArchiveCandidate(
                    archiveUrl = "https://gitlab.com/$path/-/archive/$branch/$repo-$branch.zip",
                    displayRepoName = repo,
                    branch = branch
                )
            }
        }

        val bitbucketMatch = Regex("""^https?://bitbucket\.org/([^/]+)/([^/]+)$""").find(cleaned)
        if (bitbucketMatch != null) {
            val owner = bitbucketMatch.groupValues[1]
            val repo = bitbucketMatch.groupValues[2]
            return branches.map { branch ->
                GitArchiveCandidate(
                    archiveUrl = "https://bitbucket.org/$owner/$repo/get/$branch.zip",
                    displayRepoName = repo,
                    branch = branch
                )
            }
        }

        throw IllegalArgumentException(
            "Enter a public GitHub, GitLab, Bitbucket repository URL or direct .zip archive URL."
        )
    }
}
