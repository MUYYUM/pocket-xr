package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Font
import java.awt.font.FontRenderContext
import java.io.File

/**
 * 1.6.80 (a Play review from a vivo X300 Ultra in Russian, 5 Dec 2026: "the font is broken and goes past the frames'
 * edges"): the Control Center's labels in every language Pocket XR ships, measured with the bundled Inter at the sizes
 * the painter (ControlCenterPainter) draws them, in the room the painter gives them in each control. Before 1.6.80 five
 * Russian labels were wider than their controls and ran into the next one. Every label must now fit after [TextFit], and
 * only by drawing smaller, never cut. Languages Inter has no letters for (Chinese, Japanese, Korean) are drawn by
 * Android's own fonts and are left out here.
 */
class TextFitLocalesTest {
    private val res = listOf(File("../app/src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    private fun font(name: String): Font = File(res, "font/$name").inputStream().use { Font.createFont(Font.TRUETYPE_FONT, it) }

    private val medium by lazy { font("inter_medium.ttf") }
    private val regular by lazy { font("inter_regular.ttf") }
    private val frc = FontRenderContext(null, true, true)

    private fun measureWith(face: Font): (String, Float) -> Float = { s, size -> face.deriveFont(size).getStringBounds(s, frc).width.toFloat() }

    private val stringRe = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

    private fun strings(dir: File): Map<String, String> =
        dir.listFiles { f -> f.extension == "xml" }.orEmpty().flatMap { f ->
            stringRe.findAll(f.readText()).map { m ->
                m.groupValues[1] to m.groupValues[2].replace("\\'", "'").replace("\\\"", "\"").replace("&amp;", "&")
            }.toList()
        }.toMap()

    /** A label's key, face, size and the room the painter gives it in its control. */
    private data class Check(val key: String, val face: Font, val size: Float, val room: Float, val where: String)

    private fun checks(): List<Check> {
        val l = ControlCenterLayout.layout(ControlCenterState(windows = 3))
        fun zone(item: ControlItem) = l.zones.first { it.item == item }
        fun w(z: ControlZone) = z.right - z.left
        val segment = w(zone(ControlItem.Follow(FollowMode.SPACE_LOCKED))) - 12f - 16f
        val tile = w(zone(ControlItem.SpatialMouse)) - 88f - 16f
        val linkTile = w(zone(ControlItem.Wifi)) - 88f - 48f
        val chip = w(l.zones.first { it.item is ControlItem.Arrange }) - 96f - 16f
        val recentre = w(zone(ControlItem.Recentre)) - 32f
        val save = w(zone(ControlItem.SavePreset)) - 32f
        return listOf("spatial_follow_smooth", "spatial_follow_body_anchor", "spatial_follow_space_locked").map { Check(it, medium, 26f, segment, "tracking") } +
            Check("space_cc_6dof_unavailable", regular, 19f, segment, "tracking") +
            listOf("space_cc_spatial_mouse", "space_cc_hand_tracking", "space_cc_cursor_follows_head", "space_cc_snap_windows").map { Check(it, medium, 25f, tile, "quick setting") } +
            listOf("space_wifi", "space_bluetooth").map { Check(it, medium, 25f, linkTile, "quick setting") } +
            ArrangeKind.entries.map { Check(it.name, medium, 25f, chip, "arrange") } +
            Check("space_cc_recenter_view", medium, 25f, recentre, "Recenter") +
            listOf("space_cc_save_windows", "space_cc_save_current").map { Check(it, medium, 25f, save, "Save") }
    }

    /** ArrangeKind's string keys, as PadWindow.kt names them. */
    private val arrangeKeys = mapOf(
        "CENTER" to "spatial_arrange_center", "THEATER" to "spatial_arrange_kind_theater", "SIDE_BY_SIDE" to "spatial_arrange_side_by_side",
        "MAIN_SIDE" to "spatial_arrange_main_side", "STACKED" to "spatial_arrange_stacked", "ACROSS" to "spatial_arrange_kind_across",
        "GRID" to "spatial_arrange_grid", "MAIN_STRIP" to "spatial_arrange_kind_main_strip", "WRAPAROUND" to "spatial_arrange_kind_all_around",
        "ADJUST_ALL" to "spatial_arrange_kind_adjust_all",
    )

    @Test
    fun everyControlCenterLabelFitsItsControlInEveryLanguage() {
        val english = strings(File(res, "values"))
        val dirs = res.listFiles { f -> f.isDirectory && f.name.startsWith("values") }.orEmpty().sortedBy { it.name }
        assertTrue(dirs.any { it.name == "values-ru" })
        val cut = mutableListOf<String>()
        var shrunk = 0
        for (dir in dirs) {
            val lang = strings(dir)
            for (c in checks()) {
                val key = arrangeKeys[c.key] ?: c.key
                val text = lang[key] ?: english[key] ?: continue
                if (c.face.canDisplayUpTo(text) != -1) continue
                val measure = measureWith(c.face)
                val f = TextFit.fit(text, c.size, c.room, measure)
                assertTrue("${dir.name} ${c.where} \"${f.text}\" ${measure(f.text, f.size)} in ${c.room}", measure(f.text, f.size) <= c.room + 0.5f)
                if (f.cut) cut += "${dir.name} ${c.where} \"$text\""
                if (f.size < c.size) {
                    shrunk++
                    println("%s %s \"%s\" drawn at %.1f of %.0f".format(java.util.Locale.ROOT, dir.name, c.where, text, f.size, c.size))
                }
            }
        }
        println("$shrunk labels drawn smaller to fit")
        assertTrue("cut: $cut", cut.isEmpty())
    }

    @Test
    fun theRussianLabelsFromTheReviewWereWiderThanTheirControls() {
        // What 1.6.79 drew: these at full size ran past their control's edge.
        val ru = strings(File(res, "values-ru"))
        val c = checks()
        for (key in listOf("spatial_follow_smooth", "space_cc_spatial_mouse", "space_cc_cursor_follows_head")) {
            val check = c.first { it.key == key }
            val w = measureWith(check.face)(ru.getValue(key), check.size)
            assertTrue("$key $w in ${check.room}", w > check.room)
        }
    }
}
