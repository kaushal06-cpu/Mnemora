package app.mnemora.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * Encrypted Room database backed by SQLCipher 4.6.1.
 * Never uses destructive migration so recorded memories survive updates and restarts.
 */
@Database(
    entities = [
        MemoryEventEntity::class,
        UniqueImageEntity::class,
        CaptureGapEntity::class,
        AskHistoryEntity::class,
        CorrectionRuleEntity::class,
        CaptureMetaEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class EncryptedVaultDatabase : RoomDatabase() {
    abstract fun vaultDao(): MemoryVaultDao

    companion object {
        private const val DB_NAME = "mnemora_vault.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE memory_events ADD COLUMN eventKind TEXT NOT NULL DEFAULT 'app_switch'")
                db.execSQL("ALTER TABLE memory_events ADD COLUMN captionText TEXT")
                db.execSQL("ALTER TABLE memory_events ADD COLUMN mediaDurationMs INTEGER")
                db.execSQL("ALTER TABLE memory_events ADD COLUMN mediaPositionMs INTEGER")
                db.execSQL("ALTER TABLE memory_events ADD COLUMN fileName TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_memory_events_uniqueImageId ON memory_events(uniqueImageId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_unique_images_sha256 ON unique_images(sha256)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_unique_images_firstSeenMs ON unique_images(firstSeenMs)")
            }
        }

        @Volatile
        private var instance: EncryptedVaultDatabase? = null

        fun get(context: Context): EncryptedVaultDatabase {
            return instance ?: synchronized(this) {
                instance ?: build(context.applicationContext).also { instance = it }
            }
        }

        private fun build(appContext: Context): EncryptedVaultDatabase {
            System.loadLibrary("sqlcipher")
            val passphrase = KeystorePassphraseManager.getOrCreatePassphrase(appContext)
            val factory = SupportOpenHelperFactory(passphrase)
            return Room.databaseBuilder(
                appContext,
                EncryptedVaultDatabase::class.java,
                DB_NAME,
            )
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_1_2)
                .build()
        }
    }
}
