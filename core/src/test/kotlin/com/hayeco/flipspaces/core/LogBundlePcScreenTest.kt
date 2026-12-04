package com.hayeco.flipspaces.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

/**
 * 1.6.55 (Frank's puck, 1 Dec 2026: his PC screen kept connecting and disconnecting, and his logs held not one PC screen
 * line): each PC screen process keeps its own file, and Send logs to Mike puts it in the zip.
 */
class LogBundlePcScreenTest {
    private val info = LogBundle.Info("1.6.55", 242, "XREAL Android XR Puck", "14 (API 34)", "none", "2026-12-01 15:30")

    @Test
    fun pcScreenLogsComeAfterTheNewestMainLogAndBeforeTheOlderOnes() {
        val dir = Files.createTempDirectory("logs").toFile()
        try {
            val main = RotatingLogFile(dir)
            main.file(0).writeText("main newest\n")
            main.file(1).writeText("main older\n")
            val screen5 = RotatingLogFile(dir, "pcscreen5", LogBundle.PC_SCREEN_LOG_BYTES, LogBundle.PC_SCREEN_LOG_FILES)
            screen5.file(0).writeText("PcScreen5: connect: lost\n")
            screen5.file(0).setLastModified(2_000_000L)
            val screen1 = RotatingLogFile(dir, "pcscreen", LogBundle.PC_SCREEN_LOG_BYTES, LogBundle.PC_SCREEN_LOG_FILES)
            screen1.file(0).writeText("PcScreen: streaming\n")
            screen1.file(0).setLastModified(1_000_000L)
            File(dir, "pcscreen-notes.txt").writeText("not a log")

            val logs = LogBundle.logFiles(dir).map { it.name }
            assertEquals(listOf("flipspaces.log", "pcscreen5.log", "pcscreen.log", "flipspaces.1.log"), logs)

            val out = ByteArrayOutputStream()
            LogBundle.write(out, info, "", LogBundle.logFiles(dir))
            val names = ZipInputStream(out.toByteArray().inputStream()).use { z -> generateSequence { z.nextEntry }.map { it.name }.toList() }
            assertTrue(names.toString(), "logs/pcscreen5.log" in names && "logs/pcscreen.log" in names)
        } finally {
            dir.deleteRecursively()
        }
    }
}
