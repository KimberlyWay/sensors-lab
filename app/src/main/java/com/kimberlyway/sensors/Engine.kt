package com.kimberlyway.sensors

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Обработка сигналов. Не зависит от Android, поэтому проверяется юнит-тестами. */
class Engine(private val ex: Exercise, private val sensitivity: Double = 1.0) {

    var count = 0; private set
    var finished = false; private set
    var calibrated = false; private set
    var durationSec = 0.0; private set

    private var holdSec = 0.0        // время в позе
    private var stableSec = 0.0      // из него без тряски
    private var maxAngle = 0.0
    private var maxJumpCm = 0.0
    private var maxDepthCm = 0.0

    // глубина приседа: от покоя до покоя и между нижними точками соседних повторений
    private val restDepths = ArrayList<Double>()
    private val repDepths = ArrayList<Double>()
    private val winT = ArrayList<Long>()
    private val winA = ArrayList<Double>()
    private var seekPeak = false
    private var peakT = 0L
    private var peak = 0.0

    // чем выше чувствительность, тем ниже порог
    private val threshold = ex.threshold / sensitivity

    // калибровка: телефон неподвижен
    private var calibStart = -1L
    private val calibSum = DoubleArray(3)
    private var calibN = 0
    private var g0 = 9.81
    private val base = DoubleArray(3)

    private var startT = 0L
    private var lastT = 0L
    private var smooth = 0.0               // сглаженное вертикальное ускорение
    private val dir = DoubleArray(3)       // сглаженное направление тяжести
    private var armed = false
    private var lastRepT = -100_000L
    private val repTimes = ArrayList<Long>()
    private var fallStart = -1L
    private val motion = MotionIntegrator()

    // бег
    private var runStart = -1L
    private var startFix: Fix? = null
    private var lastFix: Fix? = null
    private var lastDist = 0.0
    var distance = 0.0; private set

    private class Fix(val lat: Double, val lon: Double, val t: Long)

    fun onAccel(t: Long, x: Double, y: Double, z: Double) {
        if (finished) return
        val norm = sqrt(x * x + y * y + z * z)
        if (!calibrated) {
            calibrate(t, x, y, z)
            return
        }
        val dt = ((t - lastT) / 1000.0).coerceIn(0.0, 0.2)
        lastT = t
        val v = norm - g0
        smooth += (v - smooth) * dt / (dt + 0.08)
        val k = dt / (dt + 0.35)
        dir[0] += (x - dir[0]) * k
        dir[1] += (y - dir[1]) * k
        dir[2] += (z - dir[2]) * k

        if (ex.mode != Mode.RUN) durationSec = (t - startT) / 1000.0

        when (ex.mode) {
            Mode.BOUNCE -> {
                bounce(t)
                if (ex.withDepth) depth(t, v)
            }
            Mode.TILT -> tilt(t)
            Mode.JUMP -> jump(t, norm)
            Mode.POSE -> if (angle() > threshold) holdSec += dt
            Mode.BRIDGE -> {
                val a = angle()
                if (a > threshold) {
                    holdSec += dt
                    if (abs(v) < 0.4) stableSec += dt
                    maxAngle = max(maxAngle, a)
                }
            }
            Mode.REACH -> maxDepthCm = max(maxDepthCm, motion.add(t, v) * 100)
            Mode.RUN -> run(t)
        }

        if (ex.limitSec > 0 && durationSec >= ex.limitSec) {
            durationSec = ex.limitSec.toDouble()
            finished = true
        }
    }

    private fun calibrate(t: Long, x: Double, y: Double, z: Double) {
        if (calibStart < 0) calibStart = t
        calibSum[0] += x; calibSum[1] += y; calibSum[2] += z
        calibN++
        if (t - calibStart < CALIBRATION_MS) return
        for (i in 0..2) {
            base[i] = calibSum[i] / calibN
            dir[i] = base[i]
        }
        g0 = sqrt(base.sumOf { it * it })
        startT = t
        lastT = t
        calibrated = true
    }

    /** Угол между текущим и исходным направлением силы тяжести, градусы. */
    private fun angle(): Double {
        val dot = dir[0] * base[0] + dir[1] * base[1] + dir[2] * base[2]
        val len = sqrt(dir.sumOf { it * it }) * g0
        if (len < 1e-6) return 0.0
        return Math.toDegrees(acos((dot / len).coerceIn(-1.0, 1.0)))
    }

    private fun addRep(t: Long) {
        if (t - lastRepT < ex.minGapMs) return
        lastRepT = t
        repTimes.add(t)
        count++
    }

    // гистерезис: сначала заметный минус, потом заметный плюс = одно повторение
    private fun bounce(t: Long) {
        if (smooth < -threshold * 0.7) armed = true
        if (armed && smooth > threshold) {
            armed = false
            addRep(t)
        }
    }

    private fun depth(t: Long, v: Double) {
        val rest = motion.add(t, v) * 100
        if (rest >= MIN_DEPTH_CM) restDepths.add(rest)
        winT.add(t)
        winA.add(v)
        if (lastRepT == t) {
            seekPeak = true
            peakT = t
            peak = smooth
        }
        if (seekPeak) {
            if (smooth > peak) {
                peak = smooth
                peakT = t
            }
            if (smooth < 0) {
                // пик ускорения - нижняя точка, скорость там равна нулю (фильтр отстаёт на 80 мс)
                seekPeak = false
                val n = winT.indexOfLast { it <= peakT - 80 } + 1
                if (n > 2) {
                    val d = MotionIntegrator.displacement(winT.subList(0, n), winA.subList(0, n)) * 100
                    if (d in MIN_DEPTH_CM..250.0) repDepths.add(d)
                    winT.subList(0, n - 1).clear()
                    winA.subList(0, n - 1).clear()
                }
            }
        }
        if (winT.size > 1500) {
            winT.removeAt(0)
            winA.removeAt(0)
        }
    }

    /** Медиана по тому способу, который сработал для большинства повторений. */
    private fun depthCm(): Double {
        val list = if (restDepths.isNotEmpty() && restDepths.size * 2 >= count) restDepths else repDepths
        return if (list.isEmpty()) 0.0 else list.sorted()[list.size / 2]
    }

    private fun tilt(t: Long) {
        val a = angle()
        maxAngle = max(maxAngle, a)
        if (a > threshold) armed = true
        if (armed && a < threshold * 0.5) {
            armed = false
            addRep(t)
        }
    }

    // в полёте акселерометр показывает почти ноль; h = g * t^2 / 8
    private fun jump(t: Long, norm: Double) {
        if (norm < 3.5 * sensitivity) {
            if (fallStart < 0) fallStart = t
        } else if (fallStart >= 0) {
            val flight = (t - fallStart) / 1000.0
            fallStart = -1
            if (flight in 0.15..1.0 && t - lastRepT >= ex.minGapMs) {
                addRep(t)
                maxJumpCm = max(maxJumpCm, 9.81 * flight * flight / 8 * 100)
            }
        }
    }

    private fun run(t: Long) {
        if (runStart < 0) {
            if (abs(smooth) > 2.0) runStart = t else return
        }
        durationSec = (t - runStart) / 1000.0
        bounce(t)
        // без GPS дистанция оценивается по шагам
        if (startFix == null) {
            distance = count * STRIDE_M
            if (distance >= RUN_M) finished = true
        }
    }

    fun onLocation(t: Long, lat: Double, lon: Double, accuracy: Double) {
        if (finished || ex.mode != Mode.RUN || accuracy > 15) return
        if (runStart < 0) {
            startFix = Fix(lat, lon, t)
            lastFix = startFix
            return
        }
        val start = startFix ?: return
        val d = meters(start.lat, start.lon, lat, lon)
        distance = d
        if (d >= RUN_M) {
            // интерполяция момента пересечения 30 м между двумя точками GPS
            val prevT = max(lastFix?.t ?: runStart, runStart)
            val part = if (d > lastDist) (RUN_M - lastDist) / (d - lastDist) else 1.0
            durationSec = (prevT + (t - prevT) * part.coerceIn(0.0, 1.0) - runStart) / 1000.0
            finished = true
        }
        lastDist = d
        lastFix = Fix(lat, lon, t)
    }

    /** Равномерность темпа: 100% - все повторения через равные промежутки. */
    private fun evenness(): Double {
        if (repTimes.size < 3) return 0.0
        val gaps = repTimes.zipWithNext { a, b -> (b - a).toDouble() }
        val mean = gaps.average()
        val sd = sqrt(gaps.sumOf { (it - mean) * (it - mean) } / gaps.size)
        return max(0.0, 100 * (1 - sd / mean))
    }

    /** Показатели тренировки: название -> значение. */
    fun metrics(): LinkedHashMap<String, Double> {
        val m = LinkedHashMap<String, Double>()
        when (ex.mode) {
            Mode.BOUNCE -> {
                m["Повторения"] = count.toDouble()
                if (ex.withDepth) m["Глубина, см"] = depthCm()
                if (ex.withTempo) m["Темп, в мин"] =
                    if (durationSec > 0) count * 60 / durationSec else 0.0
            }
            Mode.TILT -> {
                m["Повторения"] = count.toDouble()
                m["Макс. угол, °"] = maxAngle
                if (ex.withQuality) m["Равномерность, %"] = evenness()
            }
            Mode.JUMP -> {
                m["Прыжки"] = count.toDouble()
                m["Макс. высота, см"] = maxJumpCm
            }
            Mode.POSE -> m["В позе, с"] = holdSec
            Mode.BRIDGE -> {
                m["Удержание, с"] = holdSec
                m["Макс. угол, °"] = maxAngle
                m["Устойчивость, %"] = if (holdSec > 0) min(100.0, 100 * stableSec / holdSec) else 0.0
            }
            Mode.REACH -> m["Высота, см"] = maxDepthCm
            Mode.RUN -> {
                m["Время, с"] = durationSec
                m["Дистанция, м"] = distance
            }
        }
        return m
    }

    companion object {
        const val CALIBRATION_MS = 1500L
        const val MIN_DEPTH_CM = 8.0
        const val RUN_M = 30.0
        const val STRIDE_M = 1.2

        fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
            return 2 * 6_371_000 * asin(sqrt(a))
        }
    }
}

/**
 * Перемещение по вертикали двойным интегрированием. Дрейф убирается тем, что
 * в начале и в конце движения скорость равна нулю (ZUPT).
 */
class MotionIntegrator {
    private val times = ArrayList<Long>()
    private val acc = ArrayList<Double>()
    private var quietSince = -1L

    /** Возвращает перемещение (м) в момент окончания движения, иначе 0. */
    fun add(t: Long, a: Double): Double {
        val quiet = abs(a) < 0.3
        if (times.isEmpty() && quiet) return 0.0
        times.add(t)
        acc.add(a)
        if (!quiet) quietSince = -1 else if (quietSince < 0) quietSince = t
        val stopped = quietSince >= 0 && t - quietSince >= 350
        val tooLong = t - times.first() > 8000
        if (!stopped && !tooLong) return 0.0
        val result = if (tooLong) 0.0 else displacement(times, acc)
        times.clear()
        acc.clear()
        quietSince = -1
        return if (result <= 2.5) result else 0.0
    }

    companion object {
        fun displacement(times: List<Long>, acc: List<Double>): Double {
            val v = DoubleArray(times.size)
            for (i in 1 until times.size) {
                v[i] = v[i - 1] + (acc[i] + acc[i - 1]) / 2 * (times[i] - times[i - 1]) / 1000.0
            }
            val total = (times.last() - times.first()).toDouble()
            if (total <= 0) return 0.0
            var x = 0.0
            var best = 0.0
            var prev = 0.0
            for (i in 1 until times.size) {
                val fixed = v[i] - v.last() * (times[i] - times.first()) / total
                x += (fixed + prev) / 2 * (times[i] - times[i - 1]) / 1000.0
                prev = fixed
                best = max(best, abs(x))
            }
            return best
        }
    }
}
