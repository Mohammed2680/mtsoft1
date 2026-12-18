package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface StudioDao {
    @Query("SELECT * FROM projects WHERE sessionId = :sessionId ORDER BY importedAtMillis DESC")
    fun observeProjects(sessionId: String): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
    suspend fun getProjectById(projectId: String): ProjectEntity?

    @Query("SELECT * FROM projects WHERE sessionId = :sessionId AND importedAtMillis < :cutoffMillis")
    suspend fun getExpiredProjects(sessionId: String, cutoffMillis: Long): List<ProjectEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProjectById(projectId: String)

    @Query("SELECT * FROM diagnostics WHERE projectId = :projectId ORDER BY line ASC")
    fun observeDiagnostics(projectId: String): Flow<List<DiagnosticEntity>>

    @Query("SELECT * FROM diagnostics WHERE projectId = :projectId")
    suspend fun getDiagnosticsForProject(projectId: String): List<DiagnosticEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDiagnostics(items: List<DiagnosticEntity>)

    @Query("DELETE FROM diagnostics WHERE projectId = :projectId")
    suspend fun deleteDiagnosticsForProject(projectId: String)

    @Query("DELETE FROM diagnostics WHERE projectId = :projectId AND filePath = :filePath")
    suspend fun deleteDiagnosticsForFile(projectId: String, filePath: String)

    @Query(
        "SELECT * FROM file_snapshots WHERE projectId = :projectId AND relativePath = :relativePath " +
            "ORDER BY savedAtMillis DESC"
    )
    fun observeSnapshots(projectId: String, relativePath: String): Flow<List<FileSnapshotEntity>>

    @Query(
        "SELECT * FROM file_snapshots WHERE projectId = :projectId AND relativePath = :relativePath " +
            "ORDER BY savedAtMillis ASC LIMIT 1"
    )
    suspend fun getOriginalSnapshot(projectId: String, relativePath: String): FileSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnapshot(snapshot: FileSnapshotEntity)

    @Query("DELETE FROM file_snapshots WHERE projectId = :projectId")
    suspend fun deleteSnapshotsForProject(projectId: String)

    @Query("SELECT * FROM build_history WHERE projectId = :projectId ORDER BY createdAtMillis DESC")
    fun observeBuildHistory(projectId: String): Flow<List<BuildHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBuildHistory(record: BuildHistoryEntity)

    @Query("DELETE FROM build_history WHERE projectId = :projectId")
    suspend fun deleteBuildHistoryForProject(projectId: String)
}
