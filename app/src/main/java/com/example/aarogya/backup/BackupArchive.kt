package com.example.aarogya.backup

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The backup file: a zip with the database, the settings and the meal photos it refers to.
 * Account links (WHOOP, Google) and the Weight PIN are not included; they are set up again on the phone.
 */
object BackupArchive {
    const val FORMAT = 1
    const val MANIFEST = "manifest.json"
    const val DB = "aarogya.db"
    const val SETTINGS = "settings.json"
    const val PHOTOS = "photos/"

    data class Contents(val manifest: JSONObject, val db: File, val settings: JSONObject?, val photos: List<File>)

    fun write(out: OutputStream, manifest: JSONObject, db: File, settings: JSONObject, photos: List<File>) {
        ZipOutputStream(out.buffered()).use { zip ->
            fun put(name: String, bytes: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
            put(MANIFEST, manifest.toString().toByteArray())
            put(SETTINGS, settings.toString().toByteArray())
            zip.putNextEntry(ZipEntry(DB)); db.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
            for (p in photos) {
                zip.putNextEntry(ZipEntry(PHOTOS + p.name)); p.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
            }
        }
    }

    /** Unpacks into [dir]; throws if this isn't an Aarogya backup. Entry names are checked so nothing lands outside [dir]. */
    fun extract(input: InputStream, dir: File): Contents {
        dir.deleteRecursively()
        val photoDir = File(dir, "photos").apply { mkdirs() }
        var manifest: JSONObject? = null
        var settings: JSONObject? = null
        var db: File? = null
        val photos = mutableListOf<File>()
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                when {
                    e.isDirectory -> Unit
                    e.name == MANIFEST -> manifest = JSONObject(zip.readBytes().decodeToString())
                    e.name == SETTINGS -> settings = JSONObject(zip.readBytes().decodeToString())
                    e.name == DB -> db = File(dir, DB).also { f -> f.outputStream().use { zip.copyTo(it) } }
                    e.name.startsWith(PHOTOS) -> {
                        val name = e.name.removePrefix(PHOTOS)
                        if (!safeName(name)) throw IOException("Unexpected file in backup: ${e.name}")
                        photos += File(photoDir, name).also { f -> f.outputStream().use { zip.copyTo(it) } }
                    }
                    else -> Unit // newer formats may add files; ignore them
                }
            }
        }
        val m = manifest ?: throw IOException("This file isn't an Aarogya backup.")
        if (m.optString("app") != "aarogya") throw IOException("This file isn't an Aarogya backup.")
        if (m.optInt("format") > FORMAT) throw IOException("This backup was made by a newer version of Aarogya. Update the app first.")
        return Contents(m, db ?: throw IOException("The backup has no database."), settings, photos)
    }

    fun manifest(dbVersion: Int, foods: Int, photos: Int, created: Instant = Instant.now()): JSONObject = JSONObject()
        .put("app", "aarogya").put("format", FORMAT).put("dbVersion", dbVersion)
        .put("foods", foods).put("photos", photos).put("created", created.toString())

    fun safeName(name: String) = name.isNotEmpty() && name != "." && name != ".." && !name.contains('/') && !name.contains('\\')
}

/** A backup file in Drive's app data folder. */
data class DriveBackupFile(val id: String, val created: Long, val size: Long, val foods: Int?)

/** Parses a Drive `files.list` response, newest first. */
object DriveFiles {
    fun parse(json: String): List<DriveBackupFile> {
        val arr = JSONObject(json).optJSONArray("files") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val created = runCatching { Instant.parse(o.getString("createdTime")).toEpochMilli() }.getOrNull() ?: return@mapNotNull null
            DriveBackupFile(
                id = o.getString("id"),
                created = created,
                size = o.optString("size").toLongOrNull() ?: 0,
                foods = o.optJSONObject("appProperties")?.optString("foods")?.toIntOrNull(),
            )
        }.sortedByDescending { it.created }
    }
}
