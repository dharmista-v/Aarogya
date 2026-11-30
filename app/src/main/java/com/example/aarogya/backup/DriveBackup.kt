package com.example.aarogya.backup

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.core.content.edit
import com.example.aarogya.AarogyaApp
import com.example.aarogya.classify.ClassifyWorker
import com.example.aarogya.data.Store
import com.example.aarogya.reminders.MealReminders
import com.example.aarogya.reminders.SupplementReminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Backs up the database, settings and meal photos to a file the user picks once with the system file
 * picker (normally in Google Drive). The picker grants access to that one file, so no Google sign-in
 * scope is involved. A Drive scope can't be used here: Google sign-in hands out one token carrying
 * every granted scope, and the Google Health API rejects tokens with non-Health scopes.
 */
class DriveBackup(private val app: AarogyaApp) {
    private val prefs = app.getSharedPreferences("drive_backup", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val work get() = File(app.cacheDir, "backup")
    private val restoreDir get() = File(work, "restore")
    private var staged: BackupArchive.Contents? = null

    data class State(
        /** The chosen backup file, and its name as the picker showed it. */
        val target: Uri?,
        val targetName: String?,
        val auto: Boolean,
        val lastBackup: Long,
        /** "Backing up…" / "Reading backup…" / "Restoring…" while one runs. */
        val busy: String? = null,
        /** A picked backup waiting for the user to confirm the restore. */
        val pendingRestore: BackupArchive.Info? = null,
        val message: String? = null,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(readState())
    val state: StateFlow<State> = _state
    private fun readState() = State(
        target = prefs.getString("uri", null)?.let(Uri::parse),
        targetName = prefs.getString("name", null),
        auto = prefs.getBoolean("auto", false),
        lastBackup = prefs.getLong("last_backup", 0),
    )
    private fun update(f: State.() -> State) { _state.value = _state.value.f() }

    /** Uses [uri] (from the "create document" picker) for every backup from now on, and backs up to it. */
    suspend fun setTarget(uri: Uri) {
        runCatching { app.contentResolver.takePersistableUriPermission(uri, RW) }
        val name = displayName(uri) ?: BackupArchive.FILE_NAME
        prefs.edit { putString("uri", uri.toString()); putString("name", name) }
        update { copy(target = uri, targetName = name, error = null) }
        backup()
    }

    fun forgetTarget() {
        _state.value.target?.let { runCatching { app.contentResolver.releasePersistableUriPermission(it, RW) } }
        prefs.edit { remove("uri"); remove("name"); remove("last_backup"); putBoolean("auto", false) }
        DriveBackupWorker.schedule(app, false)
        _state.value = readState()
    }

    fun setAuto(on: Boolean) {
        prefs.edit { putBoolean("auto", on) }
        update { copy(auto = on) }
        DriveBackupWorker.schedule(app, on)
    }

    /** Writes a fresh backup over the chosen file. Returns false when it didn't happen. */
    suspend fun backup(): Boolean = withContext(Dispatchers.IO) {
        val target = _state.value.target ?: return@withContext false
        if (!lock.tryLock()) return@withContext false
        update { copy(busy = "Backing up…", message = null, error = null) }
        try {
            val (zip, foods) = buildArchive()
            val out = app.contentResolver.openOutputStream(target, "wt") ?: throw IOException("Couldn't open the backup file.")
            out.use { o -> zip.inputStream().use { it.copyTo(o) } }
            val now = System.currentTimeMillis()
            prefs.edit { putLong("last_backup", now) }
            update { copy(lastBackup = now, message = "Backed up $foods foods (${Formatter.formatShortFileSize(app, zip.length())}).") }
            true
        } catch (e: SecurityException) {
            update { copy(error = "Lost access to the backup file. Choose it again.") }
            false
        } catch (e: FileNotFoundException) {
            update { copy(error = "The backup file was moved or deleted. Choose a new one.") }
            false
        } catch (e: Exception) {
            update { copy(error = "Backup failed: ${e.message}") }
            false
        } finally {
            File(work, BackupArchive.FILE_NAME).delete()
            File(work, BackupArchive.DB).delete()
            update { copy(busy = null) }
            lock.unlock()
        }
    }

    /** Reads and checks a backup the user picked, so the confirmation can show its date and size. */
    suspend fun prepareRestore(uri: Uri) = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) return@withContext
        update { copy(busy = "Reading backup…", message = null, error = null, pendingRestore = null) }
        try {
            work.mkdirs()
            val contents = (app.contentResolver.openInputStream(uri) ?: throw IOException("couldn't open it."))
                .use { BackupArchive.extract(it, restoreDir) }
            val foods = checkDatabase(contents.db)
            staged = contents
            update { copy(pendingRestore = BackupArchive.info(contents.manifest).copy(foods = foods)) }
        } catch (e: Exception) {
            restoreDir.deleteRecursively()
            update { copy(error = "Can't restore from that file: ${e.message}") }
        } finally {
            update { copy(busy = null) }
            lock.unlock()
        }
    }

    fun cancelRestore() {
        staged = null
        restoreDir.deleteRecursively()
        update { copy(pendingRestore = null) }
    }

    /** Replaces everything on this phone with the backup read by [prepareRestore]. */
    suspend fun confirmRestore(): Boolean = withContext(Dispatchers.IO) {
        val contents = staged ?: return@withContext false
        if (!lock.tryLock()) return@withContext false
        val foods = _state.value.pendingRestore?.foods
        update { copy(busy = "Restoring…", pendingRestore = null) }
        try {
            ClassifyWorker.cancel(app) // nothing writes old rows into the restored database
            val photoDir = File(app.filesDir, "photos")
            photoDir.listFiles()?.forEach { it.delete() }
            photoDir.mkdirs()
            contents.photos.forEach { it.copyTo(File(photoDir, it.name), overwrite = true) }
            app.store.replaceWith(contents.db, app.getDatabasePath(Store.NAME), photoDir)
            contents.settings?.let { app.prefs.import(it) }

            MealReminders.scheduleAll(app)
            SupplementReminders.scheduleAll(app)
            if (app.store.pendingFoods().isNotEmpty()) ClassifyWorker.enqueue(app)
            update { copy(message = "Restored ${foods ?: "all"} foods from the backup.") }
            true
        } catch (e: Exception) {
            update { copy(error = "Restore failed: ${e.message}") }
            false
        } finally {
            staged = null
            restoreDir.deleteRecursively()
            update { copy(busy = null) }
            lock.unlock()
        }
    }

    /** Snapshot of the database plus the photos it uses, zipped. Returns the zip and the number of foods. */
    private fun buildArchive(): Pair<File, Int> {
        work.mkdirs()
        val db = File(work, BackupArchive.DB)
        app.store.snapshotTo(app.getDatabasePath(Store.NAME), db)
        var foods = 0
        val photoNames = mutableSetOf<String>()
        SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE).use { copy ->
            // Fold the write-ahead log into the file so the backup is one self-contained database.
            copy.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            copy.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
            copy.rawQuery("SELECT COUNT(*) FROM food", null).use { if (it.moveToFirst()) foods = it.getInt(0) }
            copy.rawQuery("SELECT DISTINCT photo FROM food WHERE photo IS NOT NULL", null).use { c ->
                while (c.moveToNext()) photoNames += File(c.getString(0)).name
            }
        }
        File(db.path + "-wal").delete(); File(db.path + "-shm").delete()
        val photoDir = File(app.filesDir, "photos")
        val photos = photoNames.map { File(photoDir, it) }.filter { it.isFile }
        val zip = File(work, BackupArchive.FILE_NAME)
        zip.outputStream().use {
            BackupArchive.write(it, BackupArchive.manifest(Store.VERSION, foods, photos.size), db, app.prefs.export(), photos)
        }
        return zip to foods
    }

    /** Opens the restored database read-only to make sure it's usable before anything is replaced. */
    private fun checkDatabase(db: File): Int = SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
        if (d.version > Store.VERSION) throw IOException("it was made by a newer version of Aarogya. Update the app first.")
        d.rawQuery("SELECT COUNT(*) FROM food", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    companion object {
        private const val RW = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
