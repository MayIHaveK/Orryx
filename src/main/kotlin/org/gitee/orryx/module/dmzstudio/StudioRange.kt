package org.gitee.orryx.module.dmzstudio

import kotlinx.serialization.Serializable
import kotlin.math.*

/** Authored footprint shared by authoritative queries and the range preview packet. Units are blocks. */
@Serializable
data class StudioRange(
    val shape: String = "CIRCLE",
    val radius: Double = 3.0,
    val width: Double = 4.0,
    val length: Double = 5.0,
    val height: Double = 3.0,
    val angle: Double = 90.0,
    val anchor: String = "CAST",
    val warningTicks: Int = 16,
    val telegraph: Boolean = true,
    val motion: String = "",
    val damage: Double = 20.0,
    val damageFormula: String = "",
    val damageKind: String = "STRIKE",
    val intervalTicks: Int = 0,
    val maxHits: Int = 1,
    val maxTargets: Int = 16,
) {
    fun validate(track: StudioTrack, project: StudioProject) {
        require(shape in setOf("CIRCLE", "RECTANGLE", "SECTOR")) { "判定形状无效" }
        require(listOf(radius, width, length, height).all { it.isFinite() && it in 0.1..16.0 }) { "判定尺寸应为 0.1–16 格" }
        require(angle.isFinite() && angle in 1.0..180.0) { "扇形角度应为 1–180 度" }
        require(anchor in setOf("CAST", "FOLLOW")) { "判定锚点无效" }
        require(warningTicks in 0..track.start) { "预警不能早于工程开始" }
        require(damage.isFinite() && damage in 0.0..1.0e12 && damageKind in setOf("STRIKE", "KI")) { "伤害配置无效" }
        if (damageFormula.isNotEmpty()) StudioDamageFormula.compile(damageFormula)
        require(intervalTicks in 0..1200 && maxHits in 1..16 && maxTargets in 1..32) { "命中预算无效" }
        require(intervalTicks != 0 || maxHits == 1) { "单次窗口只能命中一次" }
        require(track.start + track.duration <= project.duration) { "命中窗口必须在工程内结束" }
        require(track.bone.isEmpty() && track.scale == listOf(1f,1f,1f) && track.rotation[0] == 0f && track.rotation[2] == 0f) { "地面判定使用尺寸与水平朝向，不支持骨骼挂点、俯仰或额外缩放" }
        if (motion.isNotEmpty()) {
            val actor = project.tracks.firstOrNull { it.id == motion && it.kind == StudioTrackKind.ANIMATION }
            require(actor != null && track.start >= actor.start && track.start + track.duration <= actor.start + actor.duration) { "命中窗口须位于关联动作片段内" }
        }
    }

    /** Counterclockwise convex footprint. +Z is forward; the sector spans at most 180 degrees. */
    fun footprint(): List<Point> = when (shape) {
        "RECTANGLE" -> listOf(Point(-width / 2, 0.0), Point(width / 2, 0.0), Point(width / 2, length), Point(-width / 2, length))
        "SECTOR" -> listOf(Point(0.0, 0.0)) + (0..ceil(angle / 360 * 64).toInt()).map { i ->
            val count = ceil(angle / 360 * 64).toInt()
            val a = Math.toRadians(-angle / 2 + angle * i / count)
            Point(sin(a) * radius, cos(a) * radius)
        }
        else -> (0 until 64).map { i -> val a = i * Math.PI * 2 / 64; Point(sin(a) * radius, cos(a) * radius) }
    }
    data class Point(val x: Double, val z: Double)
}

/** One ledger per window per cast, including rejected/evaded attempts; no retries every frame. */
internal class StudioHitLedger(private val maxTargets: Int, private val maxHits: Int, private val interval: Int) {
    private val targets = mutableMapOf<java.util.UUID, Pair<Int, Int>>()
    fun eligible(id: java.util.UUID, tick: Int): Boolean {
        val previous = targets[id] ?: return targets.size < maxTargets
        return previous.first < maxHits && interval > 0 && tick - previous.second >= interval
    }
    fun record(id: java.util.UUID, tick: Int) { val previous=targets[id];targets[id]=(previous?.first?.plus(1)?:1) to tick }
    fun clear() = targets.clear()
}

/** Analytic shape and convex polygon vs axis-aligned entity bounds, including vertical span. No client hit reports. */
internal object StudioRangeCollision {
    data class Bounds(val minX: Double, val minY: Double, val minZ: Double, val maxX: Double, val maxY: Double, val maxZ: Double)

    private sealed interface ShapeMatcher {
        val minX: Double
        val maxX: Double
        val minZ: Double
        val maxZ: Double
        fun intersects2D(target: Bounds): Boolean
    }

    private class CircleMatcher(
        private val ox: Double,
        private val oz: Double,
        radius: Double,
    ) : ShapeMatcher {
        private val radiusSq = radius * radius
        override val minX = ox - radius
        override val maxX = ox + radius
        override val minZ = oz - radius
        override val maxZ = oz + radius

        override fun intersects2D(target: Bounds): Boolean {
            val cx = ox.coerceIn(target.minX, target.maxX)
            val cz = oz.coerceIn(target.minZ, target.maxZ)
            val dx = cx - ox
            val dz = cz - oz
            return dx * dx + dz * dz <= radiusSq + 1e-9
        }
    }

    private class ObbMatcher(
        ox: Double,
        oz: Double,
        width: Double,
        length: Double,
        private val c: Double,
        private val s: Double,
    ) : ShapeMatcher {
        private val halfW = width * 0.5
        private val halfL = length * 0.5
        private val cx = ox + s * halfL
        private val cz = oz + c * halfL
        private val absC = abs(c)
        private val absS = abs(s)
        private val extX = absC * halfW + absS * halfL
        private val extZ = absS * halfW + absC * halfL
        override val minX = cx - extX
        override val maxX = cx + extX
        override val minZ = cz - extZ
        override val maxZ = cz + extZ

        override fun intersects2D(target: Bounds): Boolean {
            if (target.maxX < minX - 1e-9 || target.minX > maxX + 1e-9) return false
            if (target.maxZ < minZ - 1e-9 || target.minZ > maxZ + 1e-9) return false
            val tx = (target.minX + target.maxX) * 0.5
            val tz = (target.minZ + target.maxZ) * 0.5
            val hx = (target.maxX - target.minX) * 0.5
            val hz = (target.maxZ - target.minZ) * 0.5
            val dx = tx - cx
            val dz = tz - cz
            if (abs(c * dx - s * dz) > halfW + hx * absC + hz * absS + 1e-9) return false
            if (abs(s * dx + c * dz) > halfL + hx * absS + hz * absC + 1e-9) return false
            return true
        }
    }

    private class SectorMatcher(
        private val ox: Double,
        private val oz: Double,
        private val radius: Double,
        angleDegrees: Double,
        c: Double,
        s: Double,
    ) : ShapeMatcher {
        private val radiusSq = radius * radius
        private val leftDirX: Double
        private val leftDirZ: Double
        private val rightDirX: Double
        private val rightDirZ: Double
        private val leftNormX: Double
        private val leftNormZ: Double
        private val rightNormX: Double
        private val rightNormZ: Double
        override val minX: Double
        override val maxX: Double
        override val minZ: Double
        override val maxZ: Double

        init {
            val halfRad = Math.toRadians(angleDegrees * 0.5)
            val sinH = sin(halfRad)
            val cosH = cos(halfRad)
            rightDirX = c * sinH + s * cosH
            rightDirZ = -s * sinH + c * cosH
            leftDirX = -c * sinH + s * cosH
            leftDirZ = s * sinH + c * cosH
            rightNormX = -c * cosH + s * sinH
            rightNormZ = s * cosH + c * sinH
            leftNormX = c * cosH + s * sinH
            leftNormZ = -s * cosH + c * sinH

            val ltx = ox + radius * leftDirX
            val ltz = oz + radius * leftDirZ
            val rtx = ox + radius * rightDirX
            val rtz = oz + radius * rightDirZ
            var x0 = min(ox, min(ltx, rtx))
            var x1 = max(ox, max(ltx, rtx))
            var z0 = min(oz, min(ltz, rtz))
            var z1 = max(oz, max(ltz, rtz))
            if (leftNormX >= -1e-12 && rightNormX >= -1e-12) x1 = ox + radius
            if (-leftNormX >= -1e-12 && -rightNormX >= -1e-12) x0 = ox - radius
            if (leftNormZ >= -1e-12 && rightNormZ >= -1e-12) z1 = oz + radius
            if (-leftNormZ >= -1e-12 && -rightNormZ >= -1e-12) z0 = oz - radius
            minX = x0
            maxX = x1
            minZ = z0
            maxZ = z1
        }

        override fun intersects2D(target: Bounds): Boolean {
            if (target.maxX < minX - 1e-9 || target.minX > maxX + 1e-9) return false
            if (target.maxZ < minZ - 1e-9 || target.minZ > maxZ + 1e-9) return false
            val cx = ox.coerceIn(target.minX, target.maxX)
            val cz = oz.coerceIn(target.minZ, target.maxZ)
            val cdx = cx - ox
            val cdz = cz - oz
            if (cdx * cdx + cdz * cdz > radiusSq + 1e-9) return false
            if (cdx * leftNormX + cdz * leftNormZ >= -1e-9 && cdx * rightNormX + cdz * rightNormZ >= -1e-9) {
                return true
            }
            return segmentIntersectsAabb(ox, oz, radius * leftDirX, radius * leftDirZ, target)
                || segmentIntersectsAabb(ox, oz, radius * rightDirX, radius * rightDirZ, target)
        }
    }

    private class PolygonMatcher(points: List<StudioRange.Point>) : ShapeMatcher {
        private data class Axis(val x: Double, val z: Double, val low: Double, val high: Double)
        private val axes: List<Axis>
        override val minX = points.minOf { it.x }
        override val maxX = points.maxOf { it.x }
        override val minZ = points.minOf { it.z }
        override val maxZ = points.maxOf { it.z }

        init {
            val directions = listOf(1.0 to 0.0, 0.0 to 1.0) + points.indices.map { i ->
                val p = points[i]; val q = points[(i + 1) % points.size]; (q.z - p.z) to (p.x - q.x)
            }
            axes = directions.filter { (x, z) -> x * x + z * z > 1e-16 }.map { (x, z) ->
                Axis(x, z, points.minOf { it.x * x + it.z * z }, points.maxOf { it.x * x + it.z * z })
            }
        }

        override fun intersects2D(target: Bounds): Boolean {
            val x = (target.minX + target.maxX) * 0.5
            val z = (target.minZ + target.maxZ) * 0.5
            val hx = (target.maxX - target.minX) * 0.5
            val hz = (target.maxZ - target.minZ) * 0.5
            for (axis in axes) {
                val center = x * axis.x + z * axis.z
                val radius = hx * abs(axis.x) + hz * abs(axis.z)
                if (center + radius < axis.low - 1e-9 || center - radius > axis.high + 1e-9) return false
            }
            return true
        }
    }

    private fun segmentIntersectsAabb(
        ox: Double,
        oz: Double,
        dx: Double,
        dz: Double,
        target: Bounds,
    ): Boolean {
        var tMin = 0.0
        var tMax = 1.0
        if (abs(dx) < 1e-12) {
            if (ox < target.minX - 1e-9 || ox > target.maxX + 1e-9) return false
        } else {
            val inv = 1.0 / dx
            var t1 = (target.minX - 1e-9 - ox) * inv
            var t2 = (target.maxX + 1e-9 - ox) * inv
            if (t1 > t2) { val tmp = t1; t1 = t2; t2 = tmp }
            if (t1 > tMin) tMin = t1
            if (t2 < tMax) tMax = t2
            if (tMin > tMax) return false
        }
        if (abs(dz) < 1e-12) {
            if (oz < target.minZ - 1e-9 || oz > target.maxZ + 1e-9) return false
        } else {
            val inv = 1.0 / dz
            var t1 = (target.minZ - 1e-9 - oz) * inv
            var t2 = (target.maxZ + 1e-9 - oz) * inv
            if (t1 > t2) { val tmp = t1; t1 = t2; t2 = tmp }
            if (t1 > tMin) tMin = t1
            if (t2 < tMax) tMax = t2
            if (tMin > tMax) return false
        }
        return tMin <= tMax
    }

    class Prepared private constructor(
        private val matcher: ShapeMatcher,
        private val baseY: Double,
        private val height: Double,
    ) {
        constructor(points: List<StudioRange.Point>, baseY: Double, height: Double) :
            this(PolygonMatcher(points), baseY, height)

        val minX: Double get() = matcher.minX
        val maxX: Double get() = matcher.maxX
        val minZ: Double get() = matcher.minZ
        val maxZ: Double get() = matcher.maxZ

        fun intersects(target: Bounds): Boolean {
            if (target.maxY < baseY || target.minY > baseY + height) return false
            return matcher.intersects2D(target)
        }

        internal companion object {
            fun analytic(
                range: StudioRange,
                originX: Double,
                baseY: Double,
                originZ: Double,
                cosYaw: Double,
                sinYaw: Double,
            ): Prepared {
                val matcher: ShapeMatcher = when (range.shape) {
                    "RECTANGLE" -> ObbMatcher(originX, originZ, range.width, range.length, cosYaw, sinYaw)
                    "SECTOR" -> SectorMatcher(originX, originZ, range.radius, range.angle, cosYaw, sinYaw)
                    else -> CircleMatcher(originX, originZ, range.radius)
                }
                return Prepared(matcher, baseY, range.height)
            }
        }
    }

    fun prepare(
        range: StudioRange,
        originX: Double,
        baseY: Double,
        originZ: Double,
        cosYaw: Double,
        sinYaw: Double,
    ): Prepared = Prepared.analytic(range, originX, baseY, originZ, cosYaw, sinYaw)

    fun intersects(points: List<StudioRange.Point>, baseY: Double, height: Double, target: Bounds) =
        Prepared(points, baseY, height).intersects(target)
}
