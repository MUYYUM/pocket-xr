package com.hayeco.flipspaces.spatial

import android.opengl.GLES30
import android.opengl.GLUtils
import com.hayeco.flipspaces.core.spatial.Mat4
import com.hayeco.flipspaces.core.spatial.Wallpaper
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 1.6.37: draws the wallpaper ([Wallpaper]) behind everything in each eye's pass, first, as a sky at infinity: only the
 * head's turn moves it (not its position, and not the eye's offset, so both eyes see it at the same place, as far away as
 * it can be). It is one pass over the whole eye: each pixel's direction comes from the inverse of the turn and the
 * projection, so it needs no mesh and has no seams; the per-row pose blends a top and a bottom direction like every
 * other draw.
 *
 * Unreleased: a scene of Pocket XR's own is drawn by its shader ([Wallpaper.Live]) at the glasses' own pixels. Once, its
 * skylines are baked into a strip and its soft parts into a picture round the sphere, a band of rows a frame; then every
 * frame its live pass cuts the skylines, places the stars and moves what moves. Your picture is drawn as before.
 *
 * GL thread only. [WallpaperLoader] reads or decodes off it; [draw] uploads what it made on the next frame.
 */
class WallpaperGl {
    private var sky = 0
    private var texture = 0

    /** A scene of Pocket XR's own: its live program, its baked picture and skyline strip, and how far baking has got. */
    private var liveProg = 0
    private var bakeSkyProg = 0
    private var skyTex = 0
    private var ridgeTex = 0
    private var bakeFbo = 0
    private var bakedRows = 0
    private var bakeStartMs = 0L
    private var noiseTex = 0
    private var startMs = 0L
    private var lUinvTop = -1
    private var lUinvBottom = -1
    private var lUrowBlend = -1
    private var lUgain = -1
    private var lUtime = -1

    // Sky uniforms.
    private var uInvTop = -1
    private var uInvBottom = -1
    private var uRowBlend = -1
    private var uTex = -1
    private var uMode = -1
    private var uGain = -1
    private var uHalf = -1
    private var uAmbient = -1

    /** What is on the GPU now, and what the loader made last; uploaded when they differ. */
    private var shown: WallpaperLoader.Loaded? = null

    /** The wallpaper's line for the log, once a change is drawn. */
    var line: String? = null
        private set

    /** Call from onSurfaceCreated: a new context has none of the old one's programs or textures. */
    fun init() {
        sky = link(SKY_VS, SKY_FS)
        uInvTop = GLES30.glGetUniformLocation(sky, "uInvTop")
        uInvBottom = GLES30.glGetUniformLocation(sky, "uInvBottom")
        uRowBlend = GLES30.glGetUniformLocation(sky, "uRowBlend")
        uTex = GLES30.glGetUniformLocation(sky, "uTex")
        uMode = GLES30.glGetUniformLocation(sky, "uMode")
        uGain = GLES30.glGetUniformLocation(sky, "uGain")
        uHalf = GLES30.glGetUniformLocation(sky, "uHalf")
        uAmbient = GLES30.glGetUniformLocation(sky, "uAmbient")
        texture = 0
        liveProg = 0
        bakeSkyProg = 0
        skyTex = 0
        ridgeTex = 0
        bakeFbo = 0
        noiseTex = 0
        startMs = android.os.SystemClock.uptimeMillis()
        shown = null
    }

    /**
     * One eye's wallpaper, before its windows. [projection] is the eye's (cropped as it is placed), [view] and
     * [viewBottom] the head's at the top and bottom row (null: one pose for the whole eye).
     */
    fun draw(projection: Mat4, view: Mat4, viewBottom: Mat4?, turn: Mat4? = null) {
        val loaded = WallpaperLoader.loaded
        if (loaded !== shown) upload(loaded)
        val l = shown ?: return
        if (l is WallpaperLoader.Loaded.None) return
        // Unreleased (Crr66): the wallpaper turned around you ([Wallpaper.turn]).
        val top = projection * turnOnly(view).let { if (turn == null) it else it * turn }
        val bottom = viewBottom?.let { b -> projection * turnOnly(b).let { if (turn == null) it else it * turn } }
        if (l is WallpaperLoader.Loaded.Painted) {
            drawLive(l, top, bottom)
            return
        }
        if (texture == 0) return
        GLES30.glUseProgram(sky)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(uTex, 0)
        GLES30.glUniformMatrix4fv(uInvTop, 1, false, top.inverse().m, 0)
        GLES30.glUniformMatrix4fv(uInvBottom, 1, false, (bottom ?: top).inverse().m, 0)
        GLES30.glUniform1f(uRowBlend, if (bottom != null) 1f else 0f)
        GLES30.glUniform1f(uGain, l.gain)
        if (l is WallpaperLoader.Loaded.Picture) {
            GLES30.glUniform1i(uMode, if (l.panorama) MODE_PANORAMA else MODE_FRAMED)
            GLES30.glUniform2f(uHalf, Math.toRadians(l.frame.widthDeg / 2.0).toFloat(), Math.toRadians(l.frame.heightDeg / 2.0).toFloat())
            GLES30.glUniform3f(uAmbient, l.ambient[0], l.ambient[1], l.ambient[2])
        }
        // Premultiplied blending everywhere: an opaque pixel (alpha 1) simply replaces what the clear left.
        GlKit.drawQuad()
    }

    /** A scene of Pocket XR's own: a band of its picture baked if it is not done yet, else its live pass over the eye. */
    private fun drawLive(l: WallpaperLoader.Loaded.Painted, top: Mat4, bottom: Mat4?) {
        if (liveProg == 0) return
        if (bakedRows < Wallpaper.Live.SKY_H) {
            bakeBand()
            return
        }
        GLES30.glUseProgram(liveProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, noiseTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ridgeTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, skyTex)
        GLES30.glUniformMatrix4fv(lUinvTop, 1, false, top.inverse().m, 0)
        GLES30.glUniformMatrix4fv(lUinvBottom, 1, false, (bottom ?: top).inverse().m, 0)
        GLES30.glUniform1f(lUrowBlend, if (bottom != null) 1f else 0f)
        GLES30.glUniform1f(lUgain, l.gain)
        GLES30.glUniform1f(lUtime, Wallpaper.Live.time(android.os.SystemClock.uptimeMillis() - startMs, l.motion))
        GlKit.drawQuad()
    }

    /**
     * The next [Wallpaper.Live.BAKE_ROWS] rows of the scene's picture, drawn into it with its own framebuffer; the eye's
     * framebuffer, viewport, blending and scissor are put back as they were.
     */
    private fun bakeBand() {
        val fb = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_DRAW_FRAMEBUFFER_BINDING, it, 0) }[0]
        val vp = IntArray(4).also { GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, it, 0) }
        val blend = GLES30.glIsEnabled(GLES30.GL_BLEND)
        val scissor = GLES30.glIsEnabled(GLES30.GL_SCISSOR_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bakeFbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, skyTex, 0)
        GLES30.glUseProgram(bakeSkyProg)
        // The picture being drawn is bound to no unit the bake reads; the skylines are.
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, noiseTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ridgeTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        val rows = minOf(Wallpaper.Live.BAKE_ROWS, Wallpaper.Live.SKY_H - bakedRows)
        GLES30.glViewport(0, bakedRows, Wallpaper.Live.SKY_W, rows)
        GlKit.drawQuad()
        bakedRows += rows
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb)
        GLES30.glViewport(vp[0], vp[1], vp[2], vp[3])
        if (blend) GLES30.glEnable(GLES30.GL_BLEND)
        if (scissor) GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        if (bakedRows >= Wallpaper.Live.SKY_H) {
            val err = GLES30.glGetError()
            line = shown?.line + "; baked ${Wallpaper.Live.SKY_W}x${Wallpaper.Live.SKY_H} in ${android.os.SystemClock.uptimeMillis() - bakeStartMs} ms" +
                if (err != GLES30.GL_NO_ERROR) ", GL error 0x${Integer.toHexString(err)}" else ""
        }
    }

    private fun upload(l: WallpaperLoader.Loaded?) {
        // Only the brightness or the picture's width changed (a slider moving): the same pixels stay on the GPU.
        if ((texture != 0 || liveProg != 0) && samePixels(shown, l)) {
            shown = l
            line = l?.line
            return
        }
        if (texture != 0) GlKit.deleteTexture(texture)
        texture = 0
        freeLive()
        shown = l
        if (l == null || l is WallpaperLoader.Loaded.None) {
            line = l?.line
            return
        }
        if (l is WallpaperLoader.Loaded.Painted) {
            line = makeLive(l)
            return
        }
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        texture = ids[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        when (l) {
            is WallpaperLoader.Loaded.Painted -> Unit
            is WallpaperLoader.Loaded.Picture -> {
                // OpenGL ES 3 promises only 2048 pixels a side; most phones take 8192 or more.
                val max = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
                val big = maxOf(l.bitmap.width, l.bitmap.height)
                val bmp = if (max in 1 until big) {
                    val k = max.toFloat() / big
                    android.graphics.Bitmap.createScaledBitmap(l.bitmap, (l.bitmap.width * k).toInt(), (l.bitmap.height * k).toInt(), true)
                } else {
                    l.bitmap
                }
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
                if (bmp !== l.bitmap) bmp.recycle()
                // A picture can be finer than the glasses' pixels (a narrow screen of a big photo): mipmaps, and
                // the panorama's seam taken care of in the shader.
                GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, if (l.panorama) GLES30.GL_REPEAT else GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
                if (GlKit.maxAnisotropy > 1f) GLES30.glTexParameterf(GLES30.GL_TEXTURE_2D, GlKit.TEXTURE_MAX_ANISOTROPY_EXT, minOf(4f, GlKit.maxAnisotropy))
            }
            is WallpaperLoader.Loaded.None -> Unit
        }
        val err = GLES30.glGetError()
        line = if (err == GLES30.GL_NO_ERROR) l.line else "${l.line}; not drawn: GL error 0x${Integer.toHexString(err)}"
        if (err != GLES30.GL_NO_ERROR) {
            GlKit.deleteTexture(texture)
            texture = 0
        }
    }

    /**
     * [l]'s programs and textures: the live and bake programs compiled, the noise texture (once a context), the skyline
     * strip baked at once, the picture made empty for [bakeBand] to fill. Returns the log line; on any failure the room
     * shows instead, and the line says why.
     */
    private fun makeLive(l: WallpaperLoader.Loaded.Painted): String {
        val src = l.sources
        val start = android.os.SystemClock.uptimeMillis()
        return try {
            liveProg = link(src.liveVertex, src.live)
            bakeSkyProg = link(src.bakeVertex, src.bakeSky)
            val ridgeProg = link(src.bakeVertex, src.bakeRidges)
            for (p in listOf(liveProg, bakeSkyProg, ridgeProg)) {
                GLES30.glUseProgram(p)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "uSky"), 0)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "uRidges"), 1)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(p, "uNoise"), 2)
                GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uTime"), 0f)
            }
            GLES30.glUseProgram(bakeSkyProg)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(bakeSkyProg, "uSize"), Wallpaper.Live.SKY_W.toFloat(), Wallpaper.Live.SKY_H.toFloat())
            GLES30.glUseProgram(ridgeProg)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(ridgeProg, "uSize"), Wallpaper.Live.RIDGE_W.toFloat(), 1f)
            lUinvTop = GLES30.glGetUniformLocation(liveProg, "uInvTop")
            lUinvBottom = GLES30.glGetUniformLocation(liveProg, "uInvBottom")
            lUrowBlend = GLES30.glGetUniformLocation(liveProg, "uRowBlend")
            lUgain = GLES30.glGetUniformLocation(liveProg, "uGain")
            lUtime = GLES30.glGetUniformLocation(liveProg, "uTime")
            if (noiseTex == 0) noiseTex = makeNoise()
            ridgeTex = floatTarget(Wallpaper.Live.RIDGE_W, 1)
            skyTex = floatTarget(Wallpaper.Live.SKY_W, Wallpaper.Live.SKY_H)
            bakeFbo = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
            // The skylines now (8192 pixels); the picture a band a frame from the next draw on.
            val fb = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_DRAW_FRAMEBUFFER_BINDING, it, 0) }[0]
            val vp = IntArray(4).also { GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, it, 0) }
            val blend = GLES30.glIsEnabled(GLES30.GL_BLEND)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bakeFbo)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, ridgeTex, 0)
            val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            if (status == GLES30.GL_FRAMEBUFFER_COMPLETE) {
                GLES30.glUseProgram(ridgeProg)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, noiseTex)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glViewport(0, 0, Wallpaper.Live.RIDGE_W, 1)
                GlKit.drawQuad()
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb)
            GLES30.glViewport(vp[0], vp[1], vp[2], vp[3])
            if (blend) GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glDeleteProgram(ridgeProg)
            check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) { "this GPU cannot draw into half float pictures (framebuffer status 0x${Integer.toHexString(status)})" }
            val err = GLES30.glGetError()
            check(err == GLES30.GL_NO_ERROR) { "GL error 0x${Integer.toHexString(err)}" }
            bakedRows = 0
            bakeStartMs = android.os.SystemClock.uptimeMillis()
            "${l.line}; compiled in ${bakeStartMs - start} ms, baking"
        } catch (e: Exception) {
            freeLive()
            "${l.line}; not drawn, the room shows instead: ${e.message}"
        }
    }

    /** An empty half float picture [w] by [h], filtered and wrapping left to right, to bake into. */
    private fun floatTarget(w: Int, h: Int): Int {
        val id = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA16F, w, h)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return id
    }

    /** The noise texture ([Wallpaper.Live.noiseLattice]): 64 cubed half floats, filtered, wrapping every way. */
    private fun makeNoise(): Int {
        val n = Wallpaper.Live.NOISE
        val lattice = Wallpaper.Live.noiseLattice()
        val buf = ByteBuffer.allocateDirect(lattice.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
        for (v in lattice) buf.put(Wallpaper.Live.half(v))
        buf.position(0)
        val id = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, id)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 2)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_R16F, n, n, n, 0, GLES30.GL_RED, GLES30.GL_HALF_FLOAT, buf)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        for (p in listOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_TEXTURE_WRAP_R)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, p, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        return id
    }

    /** The scene's programs, textures and framebuffer gone (the noise texture stays for the next scene). */
    private fun freeLive() {
        for (p in listOf(liveProg, bakeSkyProg)) if (p != 0) GLES30.glDeleteProgram(p)
        liveProg = 0
        bakeSkyProg = 0
        for (t in listOf(skyTex, ridgeTex)) if (t != 0) GlKit.deleteTexture(t)
        skyTex = 0
        ridgeTex = 0
        if (bakeFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(bakeFbo), 0)
        bakeFbo = 0
        bakedRows = 0
    }

    private fun samePixels(a: WallpaperLoader.Loaded?, b: WallpaperLoader.Loaded?): Boolean = when {
        a is WallpaperLoader.Loaded.Painted && b is WallpaperLoader.Loaded.Painted -> a.sources === b.sources
        a is WallpaperLoader.Loaded.Picture && b is WallpaperLoader.Loaded.Picture -> a.bitmap === b.bitmap
        else -> false
    }

    /** [view] without its position: the wallpaper is at infinity, so only the head's turn moves it. */
    private fun turnOnly(view: Mat4): Mat4 = Mat4(view.m.copyOf().also { it[12] = 0f; it[13] = 0f; it[14] = 0f })

    private fun link(vs: String, fs: String): Int {
        val v = compile(GLES30.GL_VERTEX_SHADER, vs)
        val f = compile(GLES30.GL_FRAGMENT_SHADER, fs)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, v)
        GLES30.glAttachShader(p, f)
        GLES30.glBindAttribLocation(p, 0, "aPos")
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "wallpaper program: ${GLES30.glGetProgramInfoLog(p)}" }
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "wallpaper shader: ${GLES30.glGetShaderInfoLog(s)}" }
        return s
    }

    companion object {
        const val MODE_PANORAMA = 1
        const val MODE_FRAMED = 2

        /**
         * The quad (8 strips, -0.5 to 0.5) stretched over the whole eye. Each corner's direction through the inverse
         * turn and projection: it is linear across the screen (the projection's w is the same at every pixel for a
         * fixed depth), so the interpolated direction is exact.
         */
        private const val SKY_VS = """#version 300 es
uniform mat4 uInvTop;
uniform mat4 uInvBottom;
uniform float uRowBlend;
layout(location = 0) in vec2 aPos;
out vec3 vTop;
out vec3 vBottom;
out float vRow;
void main() {
    vec2 ndc = aPos * 2.0;
    vec4 a = uInvTop * vec4(ndc, 1.0, 1.0);
    vec4 b = uInvBottom * vec4(ndc, 1.0, 1.0);
    vTop = a.xyz / a.w;
    vBottom = b.xyz / b.w;
    vRow = clamp((1.0 - ndc.y) * 0.5, 0.0, 1.0) * uRowBlend;
    gl_Position = vec4(ndc, 0.0, 1.0);
}
"""

        /**
         * Painted: the scene's picture (wrapping left to right). Panorama: the same with the photo, its mipmaps chosen
         * from derivatives that do not jump where the picture wraps. Framed: the photo as a curved screen ahead (part of a cylinder around you), its edge
         * smoothed over a few hundredths of a degree, and around it the photo's own colour, darker, glowing near the
         * edge so the picture seems to light the space. A little noise breaks the 8 bit steps of the glasses' panels.
         */
        private const val SKY_FS = """#version 300 es
precision highp float;
uniform sampler2D uTex;
uniform int uMode;
uniform float uGain;
uniform vec2 uHalf;
uniform vec3 uAmbient;
in vec3 vTop;
in vec3 vBottom;
in float vRow;
out vec4 fragColor;
const float PI = 3.14159265;
void main() {
    vec3 d = normalize(mix(vTop, vBottom, vRow));
    float yaw = atan(d.x, -d.z);
    float pitch = asin(clamp(d.y, -1.0, 1.0));
    vec3 c;
    if (uMode == 2) {
        // On a cylinder around you: across, the arc; up, the height where the direction meets it.
        float up = d.y / max(length(d.xz), 1e-4);
        vec2 uv = vec2(yaw / (2.0 * uHalf.x) + 0.5, 0.5 - up / (2.0 * tan(uHalf.y)));
        float e = max(abs(yaw) - uHalf.x, abs(pitch) - uHalf.y);
        vec3 pic = texture(uTex, clamp(uv, 0.0, 1.0)).rgb;
        float inside = 1.0 - smoothstep(-0.0015, 0.0015, e);
        vec3 around = uAmbient * (0.3 + 0.7 * exp(-max(e, 0.0) * 4.0));
        c = mix(around, pic, inside);
    } else {
        vec2 uv = vec2(yaw / (2.0 * PI) + 0.5, 0.5 - pitch / PI);
        if (uMode == 1) {
            vec2 uv2 = vec2(fract(uv.x + 0.5), uv.y);
            vec2 dx = dFdx(uv);
            vec2 dy = dFdy(uv);
            vec2 dx2 = dFdx(uv2);
            vec2 dy2 = dFdy(uv2);
            if (abs(dx2.x) < abs(dx.x)) dx.x = dx2.x;
            if (abs(dy2.x) < abs(dy.x)) dy.x = dy2.x;
            c = textureGrad(uTex, uv, dx, dy).rgb;
        } else {
            c = texture(uTex, uv).rgb;
        }
    }
    float n = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    fragColor = vec4(max(c * uGain + (n - 0.5) / 255.0, 0.0), 1.0);
}
"""
    }
}
