package com.dripai.yijian.editor.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val canvasWidth: Int,
    val canvasHeight: Int,
    val frameRate: Int,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(tableName = "assets", indices = [Index(value = ["uri"], unique = true)])
data class AssetEntity(
    @PrimaryKey val id: String,
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val kind: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val source: String,
    val createdAtMs: Long,
)

@Entity(
    tableName = "clips",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = AssetEntity::class,
            parentColumns = ["id"],
            childColumns = ["assetId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index("projectId"),
        Index("assetId"),
        Index(value = ["projectId", "trackType", "sortOrder"], unique = true),
    ],
)
data class ClipEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val assetId: String,
    val trackType: String,
    val sortOrder: Int,
    val sourceStartMs: Long,
    val durationMs: Long,
    val volume: Float,
    val role: String = ClipRole.Content.name,
)

@Entity(
    tableName = "overlays",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("projectId")],
)
data class OverlayEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val kind: String,
    val content: String,
    val startMs: Long,
    val durationMs: Long,
    val zIndex: Int,
    val anchorClipId: String? = null,
    val animation: String = OverlayAnimation.None.name,
)

@Entity(
    tableName = "export_jobs",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("projectId")],
)
data class ExportJobEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val status: String,
    val progress: Int,
    val outputUri: String?,
    val thumbnailUri: String?,
    val error: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "ai_jobs",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("projectId"), Index(value = ["remoteJobId"], unique = true)],
)
data class AiJobEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val remoteJobId: String?,
    val kind: String,
    val status: String,
    val requestJson: String,
    val resultAssetId: String?,
    val error: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

data class ProjectListItem(
    val id: String,
    val name: String,
    val updatedAtMs: Long,
    val clipCount: Int,
)

@Dao
interface ProjectDao {
    @Query(
        """
        SELECT projects.id, projects.name, projects.updatedAtMs, COUNT(clips.id) AS clipCount
        FROM projects
        LEFT JOIN clips ON clips.projectId = projects.id
        GROUP BY projects.id
        ORDER BY projects.updatedAtMs DESC
        """,
    )
    suspend fun list(): List<ProjectListItem>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun get(id: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: ProjectEntity)

    @Update
    suspend fun update(project: ProjectEntity)

    @Delete
    suspend fun delete(project: ProjectEntity)
}

@Dao
interface AssetDao {
    @Query("SELECT * FROM assets ORDER BY createdAtMs DESC")
    suspend fun list(): List<AssetEntity>

    @Query("SELECT * FROM assets WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<AssetEntity>

    @Query("SELECT * FROM assets WHERE uri = :uri LIMIT 1")
    suspend fun getByUri(uri: String): AssetEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(asset: AssetEntity)
}

@Dao
interface TimelineDao {
    @Query("SELECT * FROM clips WHERE projectId = :projectId ORDER BY trackType, sortOrder")
    suspend fun clips(projectId: String): List<ClipEntity>

    @Query("SELECT * FROM overlays WHERE projectId = :projectId ORDER BY zIndex")
    suspend fun overlays(projectId: String): List<OverlayEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertClip(clip: ClipEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertClips(clips: List<ClipEntity>)

    @Delete
    suspend fun deleteClip(clip: ClipEntity)

    @Query("DELETE FROM clips WHERE projectId = :projectId")
    suspend fun clearClips(projectId: String)

    @Query("DELETE FROM clips WHERE projectId = :projectId AND trackType = :trackType")
    suspend fun clearTrack(projectId: String, trackType: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOverlay(overlay: OverlayEntity)

    @Delete
    suspend fun deleteOverlay(overlay: OverlayEntity)

    @Query("DELETE FROM overlays WHERE projectId = :projectId")
    suspend fun clearOverlays(projectId: String)
}

@Dao
interface JobDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExport(job: ExportJobEntity)

    @Query("SELECT * FROM export_jobs WHERE projectId = :projectId ORDER BY createdAtMs DESC")
    suspend fun exports(projectId: String): List<ExportJobEntity>

    @Query(
        """
        UPDATE export_jobs
        SET status = 'FAILED', error = :error, updatedAtMs = :now
        WHERE status IN ('QUEUED', 'RUNNING', 'PUBLISHING')
        """,
    )
    suspend fun failInterruptedExports(error: String, now: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAi(job: AiJobEntity)

    @Query("SELECT * FROM ai_jobs WHERE id = :id")
    suspend fun getAi(id: String): AiJobEntity?

    @Query("SELECT * FROM ai_jobs WHERE projectId = :projectId ORDER BY createdAtMs DESC")
    suspend fun aiJobs(projectId: String): List<AiJobEntity>

    @Query(
        """
        UPDATE ai_jobs
        SET status = 'FAILED', error = :error, updatedAtMs = :now
        WHERE status IN ('UPLOADING', 'RUNNING', 'DOWNLOADING', 'VALIDATING')
        """,
    )
    suspend fun failInterruptedAiJobs(error: String, now: Long)
}

@Database(
    entities = [
        ProjectEntity::class,
        AssetEntity::class,
        ClipEntity::class,
        OverlayEntity::class,
        ExportJobEntity::class,
        AiJobEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class ProjectDatabase : RoomDatabase() {
    abstract fun projects(): ProjectDao
    abstract fun assets(): AssetDao
    abstract fun timeline(): TimelineDao
    abstract fun jobs(): JobDao

    companion object {
        @Volatile
        private var instance: ProjectDatabase? = null

        fun get(context: Context): ProjectDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ProjectDatabase::class.java,
                "yijian-projects.db",
            )
                .addMigrations(MIGRATION_1_2)
                .build()
                .also { instance = it }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE clips ADD COLUMN role TEXT NOT NULL DEFAULT 'Content'",
                )
                db.execSQL(
                    "ALTER TABLE overlays ADD COLUMN anchorClipId TEXT DEFAULT NULL",
                )
                db.execSQL(
                    "ALTER TABLE overlays ADD COLUMN animation TEXT NOT NULL DEFAULT 'None'",
                )
            }
        }
    }
}
