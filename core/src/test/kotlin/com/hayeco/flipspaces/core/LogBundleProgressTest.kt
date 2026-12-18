package com.hayeco.flipspaces.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** Bridge test 6 (Crr66: Send logs took 38 s with nothing to watch): [LogBundle.write] says how far it is. */
class LogBundleProgressTest {
    private val info = LogBundle.Info("1.6.58.1", 245, "samsung SM-G980F", "13 (API 33)", "VITURE glasses", "2026-12-02 20:20")

    @Test fun eachLogFileIsCountedThenTheEnd() {
        val dir = Files.createTempDirectory("logs").toFile()
        val logs = (0 until 3).map { i -> File(dir, "log$i.log").apply { writeText("line $i\n") } }
        val seen = mutableListOf<Pair<Int, Int>>()
        LogBundle.write(ByteArrayOutputStream(), info, "", logs, onProgress = { done, total -> seen += done to total })
        assertEquals(listOf(0 to 3, 1 to 3, 2 to 3, 3 to 3), seen)
        dir.deleteRecursively()
    }
}
