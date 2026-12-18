package com.hayeco.flipspaces.core.spatial

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2

/**
 * 1.6.37 (Crr66: "Can the space have a wallpaper? So you have a virtual room"; Mike: "build it and make sure it's extremely
 * well made and designed"): what is drawn behind the windows. The glasses show only light, so black is the real room;
 * a wallpaper covers the room with a scene of Pocket XR's own, or a picture of yours, far away at infinity. It is off
 * ([Scene.NONE]) until chosen, and the windows sit in front of it as always.
 *
 * Unreleased (users: the wallpapers looked "low quality, bland and boring" in the Space; Mike: make them the most
 * stunning ones possible for the Aura): Pocket XR's own scenes are drawn by the phone's GPU at the glasses' own pixels
 * ([Live]), no longer painted on the CPU into one 2048 x 1024 picture round the whole sphere. That picture gave 5.7
 * pixels a degree against the Aura's 32, so every scene was soft, and the scenes were dark enough to vanish into the room
 * through clear lenses. Now each scene is a shader in the app's assets (assets/wallpaper): its soft, still parts are drawn
 * once into a picture, its sharp and moving parts live every frame. Nothing is downloaded and every pixel is still Pocket
 * XR's own. A scene covers the room ([Scene.darkens]), so the lenses are darkened with it where the glasses can.
 */
object Wallpaper {
    /** What is behind the windows. [key] is what is saved; never renamed. */
    enum class Scene(val key: String) {
        /** Nothing: the real room through the glasses (black is see-through). */
        NONE("none"),

        /** A clear night far from town: hills, the Milky Way and stars. */
        NIGHT_SKY("night_sky"),

        /** The last light after sunset over layered hills, a few first stars. */
        DUSK("dusk"),

        /** The northern lights over a snowfield. */
        AURORA("aurora"),

        /** A quiet dark studio: one smooth curve of floor and wall, warm pools of light, a beam from above. For films. */
        STUDIO("studio"),

        /**
         * Unreleased (Mike: "add 1 more extremely well made wallpaper thats much different than the rest"): a banded gas
         * giant with wide rings and a small moon, seen from an airless moon's surface.
         */
        RINGED_PLANET("ringed_planet"),

        /** A picture of yours: a 360 panorama all around, any other picture as a big screen ahead. */
        PICTURE("picture"),
        ;

        /** One of Pocket XR's own scenes, drawn by its shader ([Live]). */
        val painted: Boolean get() = this != NONE && this != PICTURE

        /** The scene's shader in the app's assets (wallpaper/<this>.glsl), null for none and your picture. */
        val shader: String? get() = if (painted) key else null

        /**
         * Unreleased: the scene covers the whole room, so it looks best with the lenses dark: with Darken the lenses on
         * ([Settings.darkenLenses]) the glasses' dimming film goes to its darkest while it shows, where the glasses let
         * Pocket XR set it (the Aura and the One series, over their control link). Your picture too.
         */
        val darkens: Boolean get() = this != NONE

        companion object {
            fun of(key: String?): Scene = entries.firstOrNull { it.key == key } ?: NONE

            /** The order the phone shows them in. */
            val SHOWN = listOf(NONE, NIGHT_SKY, DUSK, AURORA, STUDIO, RINGED_PLANET, PICTURE)
        }
    }

    /**
     * Brightness in percent: the scene's light scaled down to this. Unreleased: full by default (was 70), as the scenes
     * are made for it and the old default dimmed them into the room. Saved under a new key, so everyone starts at full.
     */
    const val MIN_BRIGHTNESS = 10
    const val MAX_BRIGHTNESS = 100
    const val DEFAULT_BRIGHTNESS = 100

    fun brightness(percent: Int): Int = percent.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)

    /** A picture that is not a panorama is a screen ahead this many degrees wide, by default and at most. */
    const val MIN_PICTURE_DEG = 60
    const val MAX_PICTURE_DEG = 160
    const val DEFAULT_PICTURE_DEG = 110

    fun pictureDeg(deg: Int): Int = deg.coerceIn(MIN_PICTURE_DEG, MAX_PICTURE_DEG)

    /**
     * Unreleased (Crr66: a cinema panorama whose middle was the room's left wall): the wallpaper turned around you by this
     * many degrees, so another part of it is in front. Positive brings what was on your right to the front.
     */
    const val MIN_TURN_DEG = -180
    const val MAX_TURN_DEG = 180

    fun turnDeg(deg: Int): Int = deg.coerceIn(MIN_TURN_DEG, MAX_TURN_DEG)

    /**
     * What turns the wallpaper by [deg] ([turnDeg]): the view times this looks at the wallpaper turned, so a direction
     * [deg] degrees to the right of ahead is seen ahead. Null for no turn.
     */
    fun turn(deg: Int): Mat4? {
        val d = turnDeg(deg)
        if (d == 0) return null
        return Mat4.rotation(Quat.axisAngle(Vec3(0f, 1f, 0f), Math.toRadians(d.toDouble()).toFloat()))
    }

    /** A picture whose width is twice its height, within this, is a 360 by 180 degree panorama. */
    private const val PANORAMA_MIN = 1.9f
    private const val PANORAMA_MAX = 2.1f

    fun isPanorama(width: Int, height: Int): Boolean =
        height > 0 && (width.toFloat() / height) in PANORAMA_MIN..PANORAMA_MAX

    /**
     * Where a picture that is not a panorama sits: a curved screen ahead, part of a cylinder around you (like a curved
     * cinema screen seen from its middle), [widthDeg] of arc wide and [heightDeg] from its bottom edge to its top as you
     * look at it straight ahead. The picture keeps its shape on the cylinder: its arc and its height are in its own
     * proportion. Never taller than [MAX_PICTURE_HEIGHT_DEG] (a tall portrait is then narrower instead).
     */
    data class Frame(val widthDeg: Float, val heightDeg: Float)

    const val MAX_PICTURE_HEIGHT_DEG = 120f

    fun frame(width: Int, height: Int, widthDeg: Int): Frame {
        val aspect = if (height > 0) width.toFloat() / height else 1f
        // On a cylinder of radius 1: the arc is 2 x halfW long, the screen 2 x tan(halfH) tall.
        var halfW = Math.toRadians(pictureDeg(widthDeg) / 2.0)
        var halfH = kotlin.math.atan(halfW / aspect)
        val maxHalfH = Math.toRadians(MAX_PICTURE_HEIGHT_DEG / 2.0)
        if (halfH > maxHalfH) {
            halfH = maxHalfH
            halfW = kotlin.math.tan(halfH) * aspect
        }
        return Frame(Math.toDegrees(halfW * 2).toFloat(), Math.toDegrees(halfH * 2).toFloat())
    }

    /** The settings, as saved. */
    data class Settings(
        val scene: Scene = Scene.NONE,
        val brightness: Int = DEFAULT_BRIGHTNESS,
        val pictureDeg: Int = DEFAULT_PICTURE_DEG,
        /** Unreleased: how far the wallpaper is turned ([turnDeg]); 0 keeps it as it was. */
        val turnDeg: Int = 0,
        /** Unreleased: Pocket XR's scenes move gently (the aurora, stars, clouds, dust); off, they hold still. */
        val motion: Boolean = true,
        /** Unreleased: the lenses darkened while a wallpaper shows ([Scene.darkens]), where the glasses can. */
        val darkenLenses: Boolean = true,
    ) {
        val on: Boolean get() = scene != Scene.NONE

        /** Whether the lenses should be darkened for this wallpaper now. */
        val darkens: Boolean get() = darkenLenses && scene.darkens
    }

    /** The log line for [s], with what the picture is when there is one. */
    fun line(s: Settings, picture: String? = null): String = when (s.scene) {
        Scene.NONE -> "wallpaper: none (the room through the glasses)"
        Scene.PICTURE -> "wallpaper: your picture (${picture ?: "none chosen"}), brightness ${s.brightness} %" +
            (if (picture?.contains("panorama") == true) "" else ", ${s.pictureDeg} degrees wide") + darkenLine(s) + turnLine(s)
        else -> "wallpaper: ${s.scene.key}, drawn live by Pocket XR, brightness ${s.brightness} %, motion ${if (s.motion) "on" else "off"}" +
            darkenLine(s) + turnLine(s)
    }

    private fun darkenLine(s: Settings): String = if (s.darkens) ", the lenses darkened where the glasses can" else ", the lenses left as they are"

    private fun turnLine(s: Settings): String = if (s.turnDeg == 0) "" else ", turned ${s.turnDeg} degrees"

    /**
     * Unreleased: what the GPU needs to draw a scene of Pocket XR's own ([Scene.shader]). Each scene's shader gives three
     * functions (see assets/wallpaper/common.glsl): bakeSky, drawn once into a [SKY_W] x [SKY_H] picture round the sphere
     * (the soft, still parts); bakeRidges, drawn once into a [RIDGE_W] x 1 strip (up to four skylines); and live, drawn
     * every frame at the glasses' own pixels (the sharp and moving parts: skylines cut at each pixel, stars, the aurora's
     * rays). The live pass reads its noise from a small 3D texture ([noiseLattice]) instead of working it out from a hash,
     * so it stays cheap enough to run behind the windows on every frame.
     */
    object Live {
        /** The baked picture: 11 pixels a degree, enough for the soft parts (the glasses show about 32). */
        const val SKY_W = 4096
        const val SKY_H = 2048

        /** The skyline strip: 23 samples a degree; the live pass cuts each skyline at the glasses' own pixels. */
        const val RIDGE_W = 8192

        /** Rows of the picture baked a frame, so baking never holds a frame up for long. */
        const val BAKE_ROWS = 128

        /** The noise texture's side: it wraps, as the shaders' lattice does (common.glsl, hashW). */
        const val NOISE = 64

        /**
         * The scenes' clock loops every this many seconds (common.glsl, LOOP), so it never grows past what a float holds
         * exactly; moving things move whole turns and whole noise cells a loop, so nothing jumps where it starts again.
         */
        const val LOOP_S = 4096f

        /** The shader's time at [elapsedMs] since the Space started; 0 (still) with Motion off. */
        fun time(elapsedMs: Long, motion: Boolean): Float =
            if (!motion) 0f else ((elapsedMs % (LOOP_S * 1000f).toLong()) / 1000f).coerceAtLeast(0.001f)

        /**
         * The least light a scene's broad areas have. The glasses show black as the real room, so darker than this would
         * let the room show through and break the place the scene makes. Also the floor for the light round a picture.
         */
        const val FLOOR = 0.022f

        /** 0 to 1 from integer-valued [x], [y] and [z]: the shaders' hash (common.glsl, hash), bit for bit. */
        fun hash(x: Int, y: Int, z: Int): Float {
            var h = x * 374761393 + y * 668265263 + z * 1274126177
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return (h and 0xFFFFFF) / 16777216f
        }

        /** The noise texture: [NOISE] cubed lattice values, x fastest, as the shaders' hashW gives them. */
        fun noiseLattice(): FloatArray {
            val n = NOISE
            val out = FloatArray(n * n * n)
            for (z in 0 until n) for (y in 0 until n) for (x in 0 until n) out[(z * n + y) * n + x] = hash(x, y, z)
            return out
        }

        /** [f] (0 to 1) as an IEEE half float's bits, rounded to nearest. */
        fun half(f: Float): Short {
            if (f <= 0f) return 0
            val bits = java.lang.Float.floatToRawIntBits(f)
            val exp = ((bits ushr 23) and 0xFF) - 127 + 15
            val mant = bits and 0x7FFFFF
            return when {
                exp <= 0 -> (((mant or 0x800000) ushr (14 - exp)) + 1 ushr 1).toShort()
                exp >= 31 -> 0x7C00.toShort()
                else -> (((exp shl 10) or (mant ushr 13)) + ((mant ushr 12) and 1)).toShort()
            }
        }

        /** The equirectangular point (u, v, v 0 at the top) of the unit direction ([x], [y], [z]); x right, y up, z back. */
        fun uv(x: Float, y: Float, z: Float): Pair<Float, Float> {
            val yaw = atan2(x, -z)
            val pitch = asin(y.coerceIn(-1f, 1f))
            return Pair(yaw / (2f * PI.toFloat()) + 0.5f, 0.5f - pitch / PI.toFloat())
        }
    }
}
