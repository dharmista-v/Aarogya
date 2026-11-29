package com.example.aarogya.backup

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import androidx.core.content.edit
import com.example.aarogya.AarogyaApp
import com.example.aarogya.classify.ClassifyWorker
import com.example.aarogya.data.Store
import com.example.aarogya.reminders.MealReminders
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Backs up the database, settings and meal photos to the app's private folder in the user's Google
 * Drive (the `drive.appdata` scope: hidden from the Drive UI, and the app can't see any other files).
 * Sign-in is the same Play services authorization as Google Health, so no client secret ships.
 */
class DriveBackup(private val app: AarogyaApp) {
    private val prefs = app.getSharedPreferences("drive_backup", Context.MODE_PRIVATE)
    private val client get() = Identity.getAuthorizationClient(app)
    private val lock = Mutex()
    private val work get() = File(app.cacheDir, "backup")

    data class State(
        val connected: Boolean,
        val auto: Boolean,
        val lastBackup: Long,
        /** "Backing up…" / "Restoring…" while one runs. */
        val busy: String? = null,
        val latest: DriveBackupFile? = null,
        val backups: Int = 0,
        val message: String? = null,
        val error: String? = null,
        val needsSignIn: Boolean = false,
    )

    private val _state = MutableStateFlow(readState())
    val state: StateFlow<State> = _state
    private fun readState() = State(
        connected = prefs.getBoolean("connected", false),
        auto = prefs.getBoolean("auto", false),
        lastBackup = prefs.getLong("last_backup", 0),
    )
    private fun update(f: State.() -> State) { _state.value = _state.value.f() }

    private val request get() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    /** Returns Google's consent screen when it's needed (launch it, then call [completeConnect]); null once connected. */
    suspend fun beginConnect(): PendingIntent? {
        val result = runCatching { client.authorize(request).await() }.getOrElse { e ->
            update { copy(error = "Google sign-in failed: ${e.message}") }; return null
        }
        if (result.hasResolution()) return result.pendingIntent
        onAuthorized(result)
        return null
    }

    suspend fun completeConnect(data: Intent?) {
        val result = runCatching { client.getAuthorizationResultFromIntent(data) }.getOrElse { e ->
            update { copy(error = "Google sign-in was cancelled or failed (${e.message}).") }; return
        }
        onAuthorized(result)
    }

    private suspend fun onAuthorized(result: AuthorizationResult) {
        prefs.edit { putBoolean("connected", true) }
        update { copy(connected = true, needsSignIn = false, error = null) }
        result.accessToken?.let { refresh(it) }
    }

    /** Silent token; null (and [State.needsSignIn]) when consent has to be given again. */
    private suspend fun token(): String? {
        val result = client.authorize(request).await()
        if (result.hasResolution()) { update { copy(needsSignIn = true) }; return null }
        return result.accessToken
    }

    /** Looks up the newest backup in Drive, for the Settings row and the Restore button. */
    suspend fun refresh(given: String? = null) = withContext(Dispatchers.IO) {
        if (!_state.value.connected) return@withContext
        runCatching {
            val token = given ?: token() ?: return@withContext
            val files = list(token)
            update { copy(latest = files.firstOrNull(), backups = files.size, error = null) }
        }.onFailure { e -> update { copy(error = e.message) } }
    }

    fun setAuto(on: Boolean) {
        prefs.edit { putBoolean("auto", on) }
        update { copy(auto = on) }
        DriveBackupWorker.schedule(app, on)
    }

    fun disconnect() {
        prefs.edit { clear() }
        DriveBackupWorker.schedule(app, false)
        _state.value = readState()
    }

    /** Uploads a fresh backup and keeps the newest [KEEP]. Returns false when it didn't happen. */
    suspend fun backup(): Boolean = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) return@withContext false
        update { copy(busy = "Backing up…", message = null, error = null) }
        try {
            val token = token() ?: return@withContext false
            val zip = buildArchive()
            val foods = zip.second
            upload(token, zip.first, foods)
            val files = list(token)
            files.drop(KEEP).forEach { runCatching { delete(token, it.id) } }
            val now = System.currentTimeMillis()
            prefs.edit { putLong("last_backup", now) }
            update { copy(lastBackup = now, latest = files.firstOrNull(), backups = minOf(files.size, KEEP), message = "Backed up $foods foods.") }
            true
        } catch (e: Exception) {
            update { copy(error = "Backup failed: ${e.message}") }
            false
        } finally {
            work.deleteRecursively()
            update { copy(busy = null) }
            lock.unlock()
        }
    }

    /** Replaces everything on this phone with [file]. Returns true when the restore went through. */
    suspend fun restore(file: DriveBackupFile): Boolean = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) return@withContext false
        update { copy(busy = "Restoring…", message = null, error = null) }
        try {
            val token = token() ?: return@withContext false
            work.mkdirs()
            val zip = File(work, "download.zip")
            download(token, file.id, zip)
            val contents = zip.inputStream().use { BackupArchive.extract(it, File(work, "restore")) }
            val foods = checkDatabase(contents.db)

            ClassifyWorker.cancel(app) // nothing writes old rows into the restored database
            val photoDir = File(app.filesDir, "photos")
            photoDir.listFiles()?.forEach { it.delete() }
            photoDir.mkdirs()
            contents.photos.forEach { it.copyTo(File(photoDir, it.name), overwrite = true) }
            app.store.replaceWith(contents.db, app.getDatabasePath(Store.NAME), photoDir)
            contents.settings?.let { app.prefs.import(it) }

            MealReminders.scheduleAll(app)
            if (app.store.pendingFoods().isNotEmpty()) ClassifyWorker.enqueue(app)
            update { copy(message = "Restored $foods foods from the backup.") }
            true
        } catch (e: Exception) {
            update { copy(error = "Restore failed: ${e.message}") }
            false
        } finally {
            work.deleteRecursively()
            update { copy(busy = null) }
            lock.unlock()
        }
    }

    /** Snapshot of the database plus the photos it uses, zipped. Returns the zip and the number of foods. */
    private fun buildArchive(): Pair<File, Int> {
        work.deleteRecursively(); work.mkdirs()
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
        val zip = File(work, NAME)
        zip.outputStream().use {
            BackupArchive.write(it, BackupArchive.manifest(Store.VERSION, foods, photos.size), db, app.prefs.export(), photos)
        }
        return zip to foods
    }

    /** Opens the restored database read-only to make sure it's usable before anything is replaced. */
    private fun checkDatabase(db: File): Int = SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
        if (d.version > Store.VERSION) throw IOException("This backup was made by a newer version of Aarogya. Update the app first.")
        d.rawQuery("SELECT COUNT(*) FROM food", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    // ---------------- Drive REST ----------------

    private fun list(token: String): List<DriveBackupFile> {
        val q = enc("name = '$NAME' and trashed = false")
        val fields = enc("files(id,createdTime,size,appProperties)")
        return DriveFiles.parse(request("$FILES?spaces=appDataFolder&q=$q&fields=$fields&orderBy=createdTime%20desc&pageSize=50", "GET", token))
    }

    /** Resumable upload in one PUT: multipart uploads stop at 5 MB, and photos can take a backup past that. */
    private fun upload(token: String, zip: File, foods: Int) {
        val meta = JSONObject().put("name", NAME).put("parents", JSONArray().put("appDataFolder"))
            .put("appProperties", JSONObject().put("foods", foods.toString()).put("format", BackupArchive.FORMAT.toString()))
        val start = open("$UPLOAD?uploadType=resumable", "POST", token).apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Upload-Content-Type", "application/zip")
            setRequestProperty("X-Upload-Content-Length", zip.length().toString())
        }
        val location = try {
            start.outputStream.use { it.write(meta.toString().toByteArray()) }
            check(start)
            start.getHeaderField("Location") ?: throw IOException("Drive didn't return an upload location.")
        } finally { start.disconnect() }

        val put = open(location, "PUT", token).apply {
            doOutput = true
            setFixedLengthStreamingMode(zip.length())
            setRequestProperty("Content-Type", "application/zip")
            readTimeout = 120_000
        }
        try {
            put.outputStream.use { out -> zip.inputStream().use { it.copyTo(out) } }
            check(put)
        } finally { put.disconnect() }
    }

    private fun download(token: String, id: String, dest: File) {
        val conn = open("$FILES/$id?alt=media", "GET", token).apply { readTimeout = 120_000 }
        try {
            check(conn)
            conn.inputStream.use { input -> dest.outputStream().use { input.copyTo(it) } }
        } finally { conn.disconnect() }
    }

    private fun delete(token: String, id: String) { request("$FILES/$id", "DELETE", token) }

    private fun request(url: String, method: String, token: String): String {
        val conn = open(url, method, token)
        try {
            check(conn)
            return conn.inputStream.bufferedReader().readText()
        } finally { conn.disconnect() }
    }

    private fun open(url: String, method: String, token: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        setRequestProperty("Authorization", "Bearer $token")
        connectTimeout = 15_000; readTimeout = 30_000
    }

    private fun check(conn: HttpURLConnection) {
        val code = conn.responseCode
        if (code in 200..299) return
        val body = conn.errorStream?.bufferedReader()?.readText().orEmpty()
        throw IOException(errorMessage(code, body))
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        const val NAME = "aarogya-backup.zip"
        const val KEEP = 5
        private const val FILES = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"

        fun errorMessage(code: Int, body: String): String {
            val detail = runCatching { JSONObject(body).getJSONObject("error").optString("message") }.getOrNull().orEmpty()
            return when {
                code == 401 -> "Google sign-in expired. Tap Connect again."
                code == 403 && (detail.contains("not been used", true) || detail.contains("disabled", true)) ->
                    "The Google Drive API isn't enabled in your Cloud project. Enable it, then try again."
                code == 403 && detail.contains("storage", true) -> "Your Google Drive is full."
                code == 403 -> "Google denied access${if (detail.isNotEmpty()) ": $detail" else "."} Check the drive.appdata scope in your Cloud project."
                code == 404 -> "That backup is no longer in Drive."
                code == 429 -> "Drive rate limit reached. Try again in a minute."
                else -> "Drive error $code${if (detail.isNotEmpty()) ": $detail" else ""}"
            }
        }
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
}
