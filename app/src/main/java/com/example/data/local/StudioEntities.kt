package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val name: String,
    val sourceLabel: String,
    val projectType: String,
    val workspacePath: String,
    val packageName: String,
    val versionName: String,
    val versionCode: String,
    val compileSdk: String,
    val targetSdk: String,
    val minSdk: String,
    val agpVersion: String,
    val gradleVersion: String,
    val modulesCsv: String,
    val fileCount: Int,
    val totalSizeBytes: Long,
    val errorCount: Int,
    val securityCount: Int,
    val warningCount: Int,
    val infoCount: Int,
    val importedAtMillis: Long,
    val lastAnalyzedAtMillis: Long
)

@Entity(
    tableName = "diagnostics",
    indices = [Index(value = ["projectId"])]
)
data class DiagnosticEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val severity: String,
    val category: String,
    val title: String,
    val explanation: String,
    val suggestedFix: String,
    val filePath: String,
    val fileName: String,
    val line: Int,
    val column: Int,
    val codeSnippet: String,
    val ruleId: String,
    val replacementHint: String?
)

@Entity(
    tableName = "file_snapshots",
    indices = [Index(value = ["projectId", "relativePath"])]
)
data class FileSnapshotEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val relativePath: String,
    val content: String,
    val label: String,
    val savedAtMillis: Long
)

@Entity(
    tableName = "build_history",
    indices = [Index(value = ["projectId"])]
)
data class BuildHistoryEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val targetLabel: String,
    val moduleName: String,
    val status: String,
    val detail: String,
    val createdAtMillis: Long
)
