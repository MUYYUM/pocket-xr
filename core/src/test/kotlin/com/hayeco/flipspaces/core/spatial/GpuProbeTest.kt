package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.GpuProbeSchedule.Read
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuProbeTest {
    @Test
    fun gpuLineListsReadFilesOrSaysNone() {
        val line = GpuProbe.gpuLine(linkedMapOf("/sys/kernel/gpu/gpu_busy" to "87 %\n", "/sys/kernel/gpu/gpu_clock" to "377"))
        assertEquals("gpu: gpu_busy 87 %; gpu_clock 377", line)
        assertEquals("gpu: no GPU load file could be read (2 refused)", GpuProbe.gpuLine(emptyMap(), listOf("a", "b")))
    }

    @Test
    fun layerLineGivesRateAndIntervals() {
        val period = 16_666_667L
        val rows = (0 until 61).joinToString("\n") { i -> val t = 1_000_000_000L + i * period; "$t $t ${t - 1000}" }
        val line = GpuProbe.layerLine("SurfaceView[com.google.android.youtube]", "$period\n$rows")
        assertTrue(line, line.contains("60.0 presents a second"))
        assertTrue(line, line.contains("interval p50 16.7 ms"))
        assertEquals("layer x: no latency table", GpuProbe.layerLine("x", null))
    }

    @Test
    fun thermalLineReadsHalTemperatures() {
        val text = """
            Thermal Status: 2
            Current temperatures from HAL:
            	Temperature{mValue=52.3, mType=0, mName=AP, mStatus=2}
            	Temperature{mValue=38.0, mType=2, mName=BAT, mStatus=0}
            Current cooling devices from HAL:
        """.trimIndent()
        assertEquals("temperatures: AP 52.3, BAT 38.0; thermal status 2", GpuProbe.thermalLine(text))
    }

    @Test
    fun displayRateLinesReadEachDisplayOnce() {
        val text = """
            DisplayInfo{"Built-in Screen", displayId 0, real 2400 x 1080, fps=60.0, renderFrameRate 60.0, rest}
            DisplayInfo{"Pocket XR panel 1", displayId 5, real 1786 x 976, fps=60.0, renderFrameRate 60.0}
            DisplayInfo{"Built-in Screen", displayId 0, real 2400 x 1080, fps=60.0}
        """.trimIndent()
        val lines = GpuProbe.displayRateLines(text)
        assertEquals(2, lines.size)
        assertEquals("display rate: display 5 \"Pocket XR panel 1\" 1786x976, mode 60.0 Hz, app frames at 60.0", lines[1])
    }

    @Test
    fun codecLinesPickVideoKeys() {
        val text = "item: android.media.mediacodec.codec=c2.exynos.vp9.decoder, android.media.mediacodec.mime=video/x-vnd.on2.vp9, android.media.mediacodec.width=1920, android.media.mediacodec.height=1080"
        assertEquals(listOf("codec: codec c2.exynos.vp9.decoder, mime video/x-vnd.on2.vp9, width 1920, height 1080"), GpuProbe.codecLines(text))
    }

    @Test
    fun topLinesKeepHeaderAndBusiest() {
        val text = "Tasks: 700 total\n800%cpu 300%user\n  PID USER  %CPU NAME\n  1 system 90.0 surfaceflinger\n  2 u0_a1 40.0 youtube\n"
        val lines = GpuProbe.topLines(text, n = 1)
        assertEquals(listOf("top: Tasks: 700 total", "top: 800%cpu 300%user", "top: PID USER %CPU NAME", "top: 1 system 90.0 surfaceflinger"), lines)
    }

    @Test
    fun scheduleReadsBaselineThenWhileSliding() {
        val s = GpuProbeSchedule()
        assertEquals(Read.NONE, s.next(0.0, 0.0, 0.0))
        assertEquals(Read.FULL, s.next(0.02, 1.0, 60.0)) // smooth baseline while playing
        assertEquals(Read.LIGHT, s.next(0.02, 1.0, 60.0))
        assertEquals(Read.LIGHT, s.next(0.7, 25.0, 60.0)) // first bad line
        assertEquals(Read.FULL, s.next(0.7, 25.0, 60.0)) // second bad line
        assertEquals(Read.LIGHT, s.next(0.7, 25.0, 60.0))
        assertEquals(Read.LIGHT, s.next(0.7, 25.0, 60.0))
        assertEquals(Read.FULL, s.next(0.7, 25.0, 60.0)) // every 3 lines while sliding
    }

    @Test
    fun scheduleStopsFullReadsAtTheCap() {
        val s = GpuProbeSchedule()
        var full = 0
        repeat(200) { if (s.next(0.8, 30.0, 60.0) == Read.FULL) full++ }
        assertEquals(GpuProbeSchedule.MAX_FULL, full)
    }
}
