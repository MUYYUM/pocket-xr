package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText

/**
 * 1.2.3 (issue 58: "A 3D video that is already split into two halves plays in Pocket XR as two flat pictures next to each
 * other"): Side by side 3D for a window. Pocket XR already draws every window once for each eye, so with it on the left
 * eye's pass samples the left half of the window's picture and the right eye's the right half, each across the whole
 * window. The window keeps its own place and depth in the room, and the cursor and menus stay as they are.
 *
 * Each half is drawn across the whole window, which is right for the common half width side by side video (two squeezed
 * halves in a 16:9 frame). With one eye pass (the glasses in 2D) the left half shows alone, a plain 2D picture.
 * Remembered per app ([SideBySideStore]), from the trackpad's Menu for the focused window.
 *
 * Unreleased (discussion 303, VITURE Pro: "some YouTube videos are full SBS and look stretched"): a window's
 * 3D button turns it on from the window's own top row ([WindowControls.Control.DEPTH]), and the Menu switches it between
 * half and full side by side ([SbsFormat]).
 */
object SideBySide {
    /**
     * The part of [uv] (u0, v0, u1, v1, the picture's crop) the eye of pass [eyePass] samples, of [eyePasses] passes: its
     * own half across, the whole crop down ([SbsFormat.HALF]) or its middle half down ([SbsFormat.FULL]).
     *
     * Full side by side: each half keeps its own shape. Half the width drawn across the whole window would be twice as
     * wide as it should, so only the middle half of the height is drawn, and the half's shape is the window's again. A
     * full side by side video (32:9) in a 16:9 player has black bars over and under it of exactly that quarter each, so
     * the bars are what is left out.
     */
    fun eyeUv(uv: FloatArray, eyePass: Int, eyePasses: Int, format: SbsFormat = SbsFormat.HALF): FloatArray {
        val mid = (uv[0] + uv[2]) / 2f
        val right = eyePasses > 1 && eyePass == 1
        val (v0, v1) = if (format == SbsFormat.FULL) {
            val quarter = (uv[3] - uv[1]) / 4f
            (uv[1] + quarter) to (uv[3] - quarter)
        } else {
            uv[1] to uv[3]
        }
        return if (right) floatArrayOf(mid, v0, uv[2], v1) else floatArrayOf(uv[0], v0, mid, v1)
    }

    /** The other format, for the Menu's switch. */
    fun other(format: SbsFormat): SbsFormat = if (format == SbsFormat.HALF) SbsFormat.FULL else SbsFormat.HALF

    /** The notice when the format is switched. */
    fun formatNotice(format: SbsFormat): String = when (format) {
        SbsFormat.HALF -> UiText.get("spatial_sbs_half_notice", "Half side by side: each half drawn across the window")
        SbsFormat.FULL -> UiText.get("spatial_sbs_full_notice", "Full side by side: each half keeps its shape")
    }

    val ON_NOTICE: String get() = UiText.get("spatial_sbs_on_notice", "Side by side 3D: each eye sees its half")
    val MONO_NOTICE: String get() = UiText.get("spatial_sbs_mono_notice", "Side by side 3D: switch the glasses to 3D to see depth")
    val SWITCHING_NOTICE: String get() = UiText.get("spatial_sbs_switching_notice", "Side by side 3D: switching the glasses to 3D")
    val OFF_NOTICE: String get() = UiText.get("spatial_sbs_off_notice", "Side by side 3D off")
}

/**
 * Unreleased (discussion 303): how a side by side picture is laid out. [HALF]: two squeezed halves in the frame, the common
 * kind (1.2.3's only one). [FULL]: two halves of their own full shape, a 32:9 picture, letterboxed in a 16:9 player.
 */
enum class SbsFormat { HALF, FULL }

/**
 * 1.2.3 (issue 58): the apps whose windows show [SideBySide], one package a line. Unreleased (discussion 303): a line
 * "package full" is [SbsFormat.FULL]; a plain package is [SbsFormat.HALF], so 1.2.3's text reads as before.
 */
class SideBySideStore(text: String? = null) {
    private val apps = LinkedHashMap<String, SbsFormat>()

    init {
        text?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach { line ->
            val parts = line.split(' ').filter { it.isNotEmpty() }
            apps[parts[0]] = if (parts.getOrNull(1) == FULL_WORD) SbsFormat.FULL else SbsFormat.HALF
        }
    }

    fun isOn(packageName: String): Boolean = packageName in apps

    /** The app's format, or null while Side by side 3D is off for it. */
    fun format(packageName: String): SbsFormat? = apps[packageName]

    /** On keeps the format the app had (half for a new one); off forgets it. */
    fun set(packageName: String, on: Boolean) {
        if (on) apps.getOrPut(packageName) { SbsFormat.HALF } else apps -= packageName
    }

    /** Sets the app's format, turning Side by side 3D on for it. */
    fun setFormat(packageName: String, format: SbsFormat) {
        apps[packageName] = format
    }

    fun encode(): String = apps.entries.joinToString("") { (pkg, f) -> if (f == SbsFormat.FULL) "$pkg $FULL_WORD\n" else "$pkg\n" }

    private companion object {
        const val FULL_WORD = "full"
    }
}
