package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.84: the gyro's resting bias against the IMU's temperature, as the glasses' factory calibration lists it
 * (`IMU.device_1.gyro_bias_temp_data`, a list of `{bias: [x, y, z], temp}`), with the temperature the calibration's own
 * single bias was taken at (`bias_temperature`).
 *
 * The fusion subtracts only the change [delta] from the reference temperature, not the whole bias: its own bias
 * (measured at rest, or saved from earlier) already holds the bias at whatever temperature it was measured, so taking
 * the whole table value as well would count it twice. On Mike's Aura the table runs from 24 to 43 deg C and the bias
 * about the vertical axis moves about 0.0006 rad/s over it, about 2 deg a minute of turn the gyro does not make while
 * the glasses warm up.
 */
class GyroTempTable(temps: FloatArray, biases: List<Vec3>, val referenceC: Float) {
    private val t: FloatArray
    private val b: List<Vec3>

    init {
        require(temps.size == biases.size && temps.isNotEmpty())
        val order = temps.indices.sortedBy { temps[it] }
        t = FloatArray(order.size) { temps[order[it]] }
        b = order.map { biases[it] }
    }

    val size: Int get() = t.size
    val minC: Float get() = t.first()
    val maxC: Float get() = t.last()

    /** The table's bias at [tempC], linear between points, held at the end points outside the table. */
    fun biasAt(tempC: Float): Vec3 {
        if (tempC <= t.first()) return b.first()
        if (tempC >= t.last()) return b.last()
        var i = 1
        while (t[i] < tempC) i++
        val span = t[i] - t[i - 1]
        if (span <= 0f) return b[i]
        val f = (tempC - t[i - 1]) / span
        return b[i - 1] + (b[i] - b[i - 1]) * f
    }

    /** How far the bias at [tempC] is from the bias at [referenceC], rad/s. */
    fun delta(tempC: Float): Vec3 = biasAt(tempC) - biasAt(referenceC)

    fun line(): String = String.format(
        java.util.Locale.ROOT, "gyro temperature table %d points %.1f to %.1f C, reference %.1f C", size, minC, maxC, referenceC,
    )

    override fun equals(other: Any?): Boolean = other is GyroTempTable && referenceC == other.referenceC &&
        t.contentEquals(other.t) && b == other.b

    override fun hashCode(): Int = t.contentHashCode() * 31 + referenceC.hashCode()

    companion object {
        /** The coldest and hottest point the table may hold, deg C; a point outside them is not this table. */
        const val MIN_C = -20f
        const val MAX_C = 90f

        /** The largest bias a point may hold, rad/s, as [HeadFusion]'s own limit. */
        const val MAX_BIAS = 0.05f

        /**
         * The table in [imu] (the calibration's `IMU.device_1`), or null when it has fewer than two good points or no
         * reference temperature. With no `bias_temperature`, the table's middle is the reference: the delta is then
         * still right in shape, only its zero is off, and the fusion's own bias absorbs a constant.
         */
        fun parse(imu: Map<*, *>?): GyroTempTable? {
            val rows = imu?.get("gyro_bias_temp_data") as? List<*> ?: return null
            val temps = ArrayList<Float>()
            val biases = ArrayList<Vec3>()
            for (row in rows) {
                val m = row as? Map<*, *> ?: continue
                val temp = (m["temp"] as? Number)?.toFloat() ?: continue
                val v = (m["bias"] as? List<*>)?.mapNotNull { (it as? Number)?.toFloat() } ?: continue
                if (v.size != 3 || !temp.isFinite() || temp < MIN_C || temp > MAX_C) continue
                if (v.any { !it.isFinite() || kotlin.math.abs(it) > MAX_BIAS }) continue
                temps += temp
                biases += Vec3(v[0], v[1], v[2])
            }
            if (temps.size < 2) return null
            val ref = (imu["bias_temperature"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it in MIN_C..MAX_C }
                ?: ((temps.min() + temps.max()) / 2f)
            return GyroTempTable(temps.toFloatArray(), biases, ref)
        }
    }
}

/**
 * 1.6.84: the magnetometer's factory calibration (`IMU.device_1`): hard iron [bias] (`mag_bias`), per-axis [scale]
 * (`scale_mag`), and [toGyro] (`gyro_q_mag`, x y z w) that turns the magnetometer's axes into the gyro's. Which way that
 * quaternion turns (Hamilton or its transpose) is not known from our own data; [HeadFusion] logs how well each reading
 * agrees with gravity so a log can tell.
 */
data class MagCalibration(val bias: Vec3, val scale: Vec3, val toGyro: Quat) {
    /** The calibrated field in the gyro's axes, [transpose] taking the quaternion the other way. */
    fun apply(raw: Vec3, transpose: Boolean = false, withBias: Boolean = true): Vec3 {
        val v = if (withBias) raw - bias else raw
        val s = Vec3(v.x * scale.x, v.y * scale.y, v.z * scale.z)
        return (if (transpose) toGyro.conjugate() else toGyro).rotate(s)
    }

    fun line(): String = String.format(
        java.util.Locale.ROOT, "magnetometer calibration bias %.1f %.1f %.1f, turn %.1f deg", bias.x, bias.y, bias.z,
        toGyro.angleTo(Quat.IDENTITY),
    )

    companion object {
        fun parse(imu: Map<*, *>?): MagCalibration? {
            if (imu == null) return null
            fun vec(key: String): Vec3? = (imu[key] as? List<*>)?.mapNotNull { (it as? Number)?.toFloat() }
                ?.takeIf { it.size == 3 && it.all { v -> v.isFinite() } }?.let { Vec3(it[0], it[1], it[2]) }
            val bias = vec("mag_bias") ?: return null
            val scale = vec("scale_mag")?.takeIf { s -> listOf(s.x, s.y, s.z).all { it in 0.5f..2f } } ?: Vec3(1f, 1f, 1f)
            val q = (imu["gyro_q_mag"] as? List<*>)?.mapNotNull { (it as? Number)?.toFloat() }?.takeIf { it.size == 4 }
                ?.let { Quat(it[3], it[0], it[1], it[2]) }
                ?.takeIf { val n = it.w * it.w + it.x * it.x + it.y * it.y + it.z * it.z; n > 0.8f && n < 1.2f }
                ?.normalized() ?: Quat.IDENTITY
            return MagCalibration(bias, scale, q)
        }
    }
}
