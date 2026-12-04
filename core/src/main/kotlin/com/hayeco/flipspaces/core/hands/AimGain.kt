package com.hayeco.flipspaces.core.hands

import com.hayeco.flipspaces.core.spatial.DEG
import com.hayeco.flipspaces.core.spatial.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3 December 2026: the hand cursor's gain. Mike on handjitter2 (GPU, 30 tracked frames a second): "too sensitive right
 * and left, the cursor goes too far", next to the Aura puck's and Quest's hand pointers. The camera ray turns the cursor
 * 1:1 with the hand as the camera sees it, so 10 cm of hand at 0.45 m was about 13 degrees, over a quarter of the 44.8
 * degree view, and a still hand's 0.3 degree jitter moved it as much.
 *
 * The gain works in the room, around a body direction, as Quest's body anchored ray does, not in the head frame: in the
 * head frame a head turn moves the hand across the camera picture, and a gain there would let the cursor turn with the
 * head by the rest. The body's yaw follows the head's only beyond [deadzoneDeg] (as [HandRaySettings.neckDeadzoneDeg]),
 * so looking around inside it leaves the cursor where the hand points. Pitch is scaled about the horizon.
 */
class AimGain(
    var yaw: Float = YAW,
    var pitch: Float = PITCH,
    var deadzoneDeg: Float = DEADZONE_DEG,
) {
    /** The body's yaw in the room, degrees; null until the first aim. */
    var bodyYawDeg: Float? = null
        private set

    /** [room] is the hand's aim in the room, [headYawDeg] the head's yaw then. */
    fun apply(room: Vec3, headYawDeg: Float): Vec3 {
        bodyYawDeg = follow(bodyYawDeg ?: headYawDeg, headYawDeg, deadzoneDeg)
        return map(room)
    }

    /**
     * [room] with the gain around the body as it is now, the body left where it is. A pinch's press goes through this, so
     * it lands where the cursor is drawn (3 December 2026: with the gain on the cursor only, Mike's launcher presses landed
     * about 3 degrees beside the button he pointed at). Unchanged before the first [apply].
     */
    fun map(room: Vec3): Vec3 {
        val body = bodyYawDeg ?: return room
        if (yaw == 1f && pitch == 1f) return room
        val flat = sqrt(room.x * room.x + room.z * room.z)
        val handYaw = atan2(room.x, -room.z) / DEG
        val y = (body + wrap(handYaw - body) * yaw) * DEG
        val p = atan2(room.y, flat) * pitch
        val cp = cos(p)
        return Vec3(sin(y) * cp, sin(p), -cos(y) * cp)
    }

    fun reset() {
        bodyYawDeg = null
    }

    companion object {
        /**
         * 3 December 2026: 1, as [RAY_SCALE] now turns the cursor less than the hand (0.75 and 0.85 in handjitter3, on top
         * of a 1:1 ray, were the first try at what turned out to be the camera's scale).
         */
        const val YAW = 1f
        const val PITCH = 1f
        const val DEADZONE_DEG = 25f

        /**
         * 3 December 2026, measured on Mike's Aura (handjitter4, 74 s, a still hand while the head turned; 442 frame pairs
         * with the head turning over 20 degrees a second): the hand's ray in the head frame moved 1.78 degrees for each
         * degree the head turned, both hands, both halves of the test (scale 0.55 to 0.57). The camera's 68 degree width is
         * too wide, and the camera, about 10 cm in front of the neck, swings sideways as the head turns, so a hand at arm's
         * length crosses the picture faster still. With the ray's angles scaled by 0.56 a still hand's room aim moved 0.85
         * degrees a frame during the turns, not 1.92. Pitch was not measured (the test turned the head side to side);
         * it takes the same scale.
         */
        const val RAY_SCALE = 0.56f

        /**
         * 3 December 2026, a first guess (untested on the glasses): a drag in the Space moves 1.5 times the hand's travel, so
         * a drag moves 0.56 x 1.5 = 0.84 of the hand's camera angle, not 0.56. Reach grows with it.
         */
        const val DRAG_GAIN = 1.5f

        /** How far past the display a hand cursor's pixels go in the Space, so the scaled ray still reaches the view's edges. */
        const val REACH = DRAG_GAIN / RAY_SCALE

        /** [dir] in the head frame with its yaw and pitch from straight ahead scaled by [yawK] and [pitchK]. */
        fun scaleRay(dir: Vec3, yawK: Float = RAY_SCALE, pitchK: Float = RAY_SCALE): Vec3 {
            if (yawK == 1f && pitchK == 1f) return dir
            val flat = sqrt(dir.x * dir.x + dir.z * dir.z)
            val y = atan2(dir.x, -dir.z) * yawK
            val p = atan2(dir.y, flat) * pitchK
            val cp = cos(p)
            return Vec3(sin(y) * cp, sin(p), -cos(y) * cp)
        }

        fun yawOf(dir: Vec3): Float = atan2(dir.x, -dir.z) / DEG

        fun wrap(deg: Float): Float {
            var d = deg % 360f
            if (d > 180f) d -= 360f
            if (d < -180f) d += 360f
            return d
        }

        /** The body's yaw kept within [deadzone] of the head's. */
        fun follow(body: Float, head: Float, deadzone: Float): Float {
            val off = wrap(head - body)
            return when {
                off > deadzone -> wrap(head - deadzone)
                off < -deadzone -> wrap(head + deadzone)
                else -> body
            }
        }
    }
}
