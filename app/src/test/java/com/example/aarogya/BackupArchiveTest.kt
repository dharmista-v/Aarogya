package com.example.aarogya

import com.example.aarogya.backup.BackupArchive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

class BackupArchiveTest {
    private val tmp = Files.createTempDirectory("backup").toFile()

    @Test
    fun roundTripKeepsDatabaseSettingsAndPhotos() {
        val db = File(tmp, "src.db").apply { writeText("SQLite format 3 fake") }
        val photo = File(tmp, "cam_1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val out = ByteArrayOutputStream()
        BackupArchive.write(out, BackupArchive.manifest(8, 12, 1), db, JSONObject().put("goal", 1800), listOf(photo))

        val c = BackupArchive.extract(ByteArrayInputStream(out.toByteArray()), File(tmp, "restore"))
        assertEquals(12, c.manifest.getInt("foods"))
        assertEquals("SQLite format 3 fake", c.db.readText())
        assertEquals(1800, c.settings!!.getInt("goal"))
        assertEquals(listOf("cam_1.jpg"), c.photos.map { it.name })
        assertEquals(listOf<Byte>(1, 2, 3), c.photos.single().readBytes().toList())
    }

    @Test
    fun rejectsFilesThatAreNotBackups() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { it.putNextEntry(ZipEntry("other.txt")); it.write(1); it.closeEntry() }
        assertThrows(IOException::class.java) { BackupArchive.extract(ByteArrayInputStream(out.toByteArray()), File(tmp, "r")) }
    }

    @Test
    fun photoNamesCannotEscapeTheFolder() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry(BackupArchive.MANIFEST)); z.write(BackupArchive.manifest(8, 0, 0).toString().toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("photos/../../evil")); z.write(1); z.closeEntry()
        }
        assertThrows(IOException::class.java) { BackupArchive.extract(ByteArrayInputStream(out.toByteArray()), File(tmp, "r")) }
    }

    @Test
    fun infoReadsDateAndCounts() {
        val info = BackupArchive.info(BackupArchive.manifest(8, 214, 30, java.time.Instant.parse("2026-11-29T21:59:00Z")))
        assertEquals(java.time.Instant.parse("2026-11-29T21:59:00Z").toEpochMilli(), info.created)
        assertEquals(214, info.foods)
        assertEquals(30, info.photos)
        assertNull(BackupArchive.info(JSONObject()).created)
    }
}
