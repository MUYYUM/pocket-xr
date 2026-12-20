package com.hayeco.flipspaces.core.spatial

import java.util.Locale

/**
 * Test build gpuprobe1 (Crr66, Galaxy S20 SM-G980F with an Exynos 990, VITURE Luma XR, 1.7.3 and 1.7.4 logs of 19 and 20
 * Dec 2026): whenever YouTube's window draws 60 frames a second, the Space's draws wait 20 to 40 ms for a GPU busy with
 * other work and it slides from 60 to 25 fps over about 40 s. Holding the window's copies to 30 a second (PR 437) did
 * not help, so the work is not Pocket XR's. These lines say what the phone is doing while it happens, so one log
 * answers it: the GPU's load and clock and any heat cap on it, how SurfaceFlinger composes each display (CLIENT is a
 * GPU pass every frame, the suspect for the YouTube window's display), YouTube's own layer and frame times, the video
 * decoder in use, the busiest threads, the temperatures, and the displays' refresh rates.
 *
 * Everything here only turns shell output into short lines; the reads run in the shell's process (PanelHostService).
 */
object GpuProbe {
    /** The GPU's sysfs files worth reading on Exynos (Mali), Qualcomm (Adreno) and MediaTek phones, in this order. */
    val GPU_FILES: List<String> = listOf(
        // Samsung Exynos (Mali): load %, clock now, the clock range, the heat cap, the governor.
        "/sys/kernel/gpu/gpu_busy",
        "/sys/kernel/gpu/gpu_clock",
        "/sys/kernel/gpu/gpu_max_clock",
        "/sys/kernel/gpu/gpu_min_clock",
        "/sys/kernel/gpu/gpu_max_clock_limit",
        "/sys/kernel/gpu/gpu_tmu",
        "/sys/kernel/gpu/gpu_governor",
        "/sys/kernel/gpu/gpu_model",
        // Qualcomm (Adreno).
        "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
        "/sys/class/kgsl/kgsl-3d0/gpuclk",
        "/sys/class/kgsl/kgsl-3d0/max_gpuclk",
        "/sys/class/kgsl/kgsl-3d0/thermal_pwrlevel",
        // MediaTek.
        "/proc/gpufreq/gpufreq_var_dump",
        "/sys/kernel/ged/hal/gpu_utilization",
    )

    /** A file's first line, cut to [max] characters, or null when empty. */
    fun firstLine(text: String?, max: Int = 80): String? =
        text?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }?.take(max)

    /** `gpu: gpu_busy 87; gpu_clock 377 ...` from the files that could be read ([values] by path), or why none. */
    fun gpuLine(values: Map<String, String?>, unreadable: List<String> = emptyList()): String {
        val read = values.entries.mapNotNull { (path, v) -> firstLine(v)?.let { "${path.substringAfterLast('/')} $it" } }
        if (read.isEmpty()) return "gpu: no GPU load file could be read" + if (unreadable.isEmpty()) "" else " (${unreadable.size} refused)"
        return "gpu: " + read.joinToString("; ")
    }

    /**
     * How SurfaceFlinger composes each display: its layers by composition type, and the CLIENT ones (drawn on the GPU
     * every frame) by name, so a YouTube window's display composed on the GPU shows as such.
     */
    fun compositionLine(displays: List<HwcComposition.Display>): String {
        if (displays.isEmpty()) return "composition: no HWC layer table in dumpsys SurfaceFlinger"
        return "composition: " + displays.joinToString(" | ") { d ->
            val counts = d.layers.groupingBy { it.comp }.eachCount().entries.sortedBy { it.key }.joinToString(", ") { "${it.key} ${it.value}" }
            val client = d.layers.filter { it.comp == "CLIENT" }.joinToString(", ") { "${it.name.take(60)} ${it.width}x${it.height}" }
            "display ${d.id}: ${d.layers.size} layers ($counts)" + if (client.isEmpty()) "" else "; on the GPU: $client"
        }
    }

    /**
     * SurfaceFlinger's displays as it lists them (`dumpsys SurfaceFlinger` display headers), with any virtual display's
     * composition note: these Androids print whether a virtual display is composed by the GPU or by the HWC.
     */
    fun displayHeaders(dump: String, max: Int = 12): List<String> = dump.lineSequence()
        .map { it.trim() }
        .filter { l ->
            (l.startsWith("Display ") && ("(" in l || "HWC" in l)) ||
                l.contains("virtual", ignoreCase = true) && (l.contains("composition", ignoreCase = true) || l.contains("GPU", ignoreCase = false) || l.contains("HWC"))
        }
        .distinct()
        .take(max)
        .map { it.take(200) }
        .toList()

    /** YouTube's (or any) layer's `--latency` table as its frame rate and the intervals of its presents. */
    fun layerLine(name: String, table: String?): String {
        val t = SfLatency.parse(table) ?: return "layer $name: no latency table"
        val presents = t.frames.filter { it.presented }.map { it.actualNs }.distinct().sorted()
        if (presents.size < 3) return "layer $name: ${presents.size} presents in the table"
        val gaps = presents.zipWithNext { a, b -> (b - a) / 1e6 }.sorted()
        val spanS = (presents.last() - presents.first()) / 1e9
        return String.format(
            Locale.ROOT,
            "layer %s: %.1f presents a second over %.1f s, interval p50 %.1f ms p95 %.1f ms max %.1f ms",
            name.take(90), (presents.size - 1) / spanS, spanS, pct(gaps, 0.5), pct(gaps, 0.95), gaps.last(),
        )
    }

    /** The lines of `dumpsys gfxinfo <package>` that say how its own frames went. */
    fun gfxinfoLine(packageName: String, text: String?): String {
        if (text.isNullOrBlank()) return "gfxinfo $packageName: nothing"
        val keep = listOf("Total frames rendered", "Janky frames", "50th percentile", "90th percentile", "95th percentile", "99th percentile", "Number Slow UI thread", "Number Slow bitmap uploads", "Number Slow issue draw commands", "Number Frame deadline missed", "50th gpu percentile", "90th gpu percentile", "95th gpu percentile", "99th gpu percentile")
        val lines = text.lineSequence().map { it.trim() }.filter { l -> keep.any { l.startsWith(it) } }.distinct().take(16).toList()
        return "gfxinfo $packageName: " + if (lines.isEmpty()) "no frame stats" else lines.joinToString("; ")
    }

    /** The temperatures the thermal HAL reports now (`dumpsys thermalservice`), as `name value`. */
    fun thermalLine(text: String?): String {
        if (text.isNullOrBlank()) return "temperatures: nothing"
        val start = text.indexOf("Current temperatures from HAL")
        val section = if (start >= 0) text.substring(start).lineSequence().drop(1).takeWhile { it.trim().startsWith("Temperature{") }.toList() else emptyList()
        val re = Regex("""mValue=([-\d.]+).*?mName=([^,}]+)""")
        val temps = section.mapNotNull { re.find(it)?.let { m -> "${m.groupValues[2].trim()} ${m.groupValues[1]}" } }
        val status = Regex("""Thermal Status: (\d+)""").find(text)?.groupValues?.get(1)
        return "temperatures: " + (if (temps.isEmpty()) "none listed" else temps.joinToString(", ")) + (status?.let { "; thermal status $it" } ?: "")
    }

    /** The busiest [n] rows of `top -b -n 1`, header kept, each row's spaces squeezed. */
    fun topLines(text: String?, n: Int = 12): List<String> {
        if (text.isNullOrBlank()) return listOf("top: nothing")
        val rows = text.lineSequence().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }.toList()
        val header = rows.indexOfFirst { it.startsWith("PID") }
        val summary = rows.filter { it.contains("%cpu") || it.startsWith("Tasks:") }.take(2)
        return summary.map { "top: $it" } + if (header < 0) emptyList() else rows.drop(header).take(n + 1).map { "top: $it" }
    }

    /** The newest video decoders in `dumpsys media.metrics`: codec name, type, size and rate keys, newest last. */
    fun codecLines(text: String?, n: Int = 3): List<String> {
        if (text.isNullOrBlank()) return listOf("codecs: nothing")
        val records = text.lineSequence().filter { it.contains("mediacodec") && it.contains("codec=") }.toList()
        if (records.isEmpty()) return listOf("codecs: no codec records")
        val keys = listOf("codec", "mime", "mode", "encoder", "secure", "hardware", "width", "height", "frame-rate", "operating-rate", "priority", "video-renderer.fps", "freeze-count", "judder-count", "first-render-time")
        return records.takeLast(n).map { r ->
            val fields = keys.mapNotNull { k ->
                Regex("""android\.media\.mediacodec\.${Regex.escape(k)}=([^,:}\s]+)""").find(r)?.let { "$k ${it.groupValues[1]}" }
            }
            "codec: " + if (fields.isEmpty()) r.trim().take(240) else fields.joinToString(", ")
        }
    }

    /** Each display's refresh and render rate from `dumpsys display` (`renderFrameRate`, `refreshRate`), virtual ones included. */
    fun displayRateLines(text: String?, max: Int = 8): List<String> {
        if (text.isNullOrBlank()) return listOf("display rates: nothing")
        val head = Regex("""DisplayInfo\{"([^"]*)", displayId (\d+)""")
        val seen = LinkedHashMap<String, String>()
        for (l in text.lineSequence()) {
            val m = head.find(l) ?: continue
            val id = m.groupValues[2]
            if (id in seen) continue
            val size = Regex("""real (\d+) x (\d+)""").find(l)?.let { "${it.groupValues[1]}x${it.groupValues[2]}" } ?: "?"
            val mode = Regex("""fps=([\d.]+)""").find(l)?.groupValues?.get(1)
            val render = Regex("""renderFrameRate ([\d.]+)""").find(l)?.groupValues?.get(1)
            seen[id] = "display $id \"${m.groupValues[1].take(40)}\" $size" + (mode?.let { ", mode $it Hz" } ?: "") + (render?.let { ", app frames at $it" } ?: "")
            if (seen.size >= max) break
        }
        return if (seen.isEmpty()) listOf("display rates: no DisplayInfo lines") else seen.values.map { "display rate: $it" }
    }

    private fun pct(sorted: List<Double>, q: Double): Double = sorted[((sorted.size - 1) * q).toInt().coerceIn(0, sorted.size - 1)]
}

/**
 * gpuprobe1: when the probe runs. A light read (GPU files, temperatures, busiest threads) on every 5 s timing line while
 * a window's app sends video-like frames, and a full read (adds SurfaceFlinger's composition, YouTube's layer and frame
 * times, the decoder and the display rates) once while smooth as a baseline, then every [SLIDE_EVERY_LINES] lines while
 * the Space slides, at most [MAX_FULL] full reads a session.
 */
class GpuProbeSchedule {
    enum class Read { NONE, LIGHT, FULL }

    private var bad = 0
    private var linesSinceFull = Int.MAX_VALUE / 2
    private var baselineDone = false
    private var full = 0

    /** One timing line. [fastestAppFps]: the most frames a second a visible window's app sent since the last line. */
    fun next(missShare: Double, gpuWaitP90Ms: Double, fastestAppFps: Double): Read {
        linesSinceFull++
        val playing = fastestAppFps >= PLAYING_FPS
        bad = if (missShare > SLIDE_MISS && gpuWaitP90Ms > SLIDE_WAIT_MS) bad + 1 else 0
        if (full < MAX_FULL) {
            if (bad >= 2 && linesSinceFull >= SLIDE_EVERY_LINES) {
                full++
                linesSinceFull = 0
                return Read.FULL
            }
            if (!baselineDone && playing && bad == 0 && missShare < SMOOTH_MISS) {
                baselineDone = true
                full++
                linesSinceFull = 0
                return Read.FULL
            }
        }
        return if (playing || bad > 0) Read.LIGHT else Read.NONE
    }

    companion object {
        const val PLAYING_FPS = 20.0
        const val SLIDE_MISS = 0.5
        const val SLIDE_WAIT_MS = 8.0
        const val SMOOTH_MISS = 0.1
        const val SLIDE_EVERY_LINES = 3
        const val MAX_FULL = 12
    }
}
