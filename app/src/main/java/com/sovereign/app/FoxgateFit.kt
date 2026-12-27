package com.sovereign.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * FoxgateFit places an arranged Foxgate layout on a real screen, in dp.
 *
 * [PowerMenuLayouts.positions] gives the shape. This maps it onto the space that is
 * really free (under Fox Teleport's portal, above the Safe Mode Ward bar), moves buttons
 * apart where they would touch, and picks a side for every name, so no button or name
 * ends up covered. If the portal leaves too little room, the portal goes, not a button.
 */
internal object FoxgateFit {
    const val WARD_BOTTOM = 56f
    const val WARD_HEIGHT = 64f
    private const val SIDE = 46f
    private const val GAP = 6f
    private const val LOOP_SHAPE = 0.64f    // height for its width
    private const val LOOP_MIDDLE = 0.42f

    data class Circle(val x: Float, val y: Float, val r: Float)
    data class Box(val l: Float, val t: Float, val r: Float, val b: Float)

    /** [top] and [bottom] bound the button centres; [scale] is how much everything shrank to fit. */
    data class Result(
        val buttons: List<Circle>,
        val names: List<Box>,
        val fox: Circle,
        val portal: FoxTeleport.Room?,
        val left: Float,
        val right: Float,
        val top: Float,
        val bottom: Float,
        val scale: Float,
        val trouble: Float,
        /** The Infinity Loop's height, as a share of the space between [top] and [bottom]. */
        val loop: Float
    )

    /** [names] are the measured (width, height) of the button names, in menu order. */
    fun fit(id: String, names: List<Pair<Float, Float>>, w: Float, h: Float, teleport: Boolean): Result {
        if (teleport) {
            val room = FoxTeleport.roomOnTop(w, h)
            val r = shrinkToFit(id, names, w, h, room)
            if (r.trouble == 0f) return r
        }
        return shrinkToFit(id, names, w, h, null)
    }

    private fun shrinkToFit(id: String, names: List<Pair<Float, Float>>, w: Float, h: Float, room: FoxTeleport.Room?): Result {
        var best: Result? = null
        for (k in floatArrayOf(1f, 0.94f, 0.88f, 0.82f, 0.76f, 0.70f, 0.64f)) {
            val r = attempt(id, names, w, h, room, k)
            if (r.trouble == 0f) return r
            if (best == null || r.trouble < best.trouble) best = r
        }
        return best!!
    }

    private fun attempt(id: String, names: List<Pair<Float, Float>>, w: Float, h: Float, room: FoxTeleport.Room?, k: Float): Result {
        val n = names.size
        val size = (if (n >= 7) 60f else 66f) * k
        val ward = h - WARD_BOTTOM - WARD_HEIGHT
        val portal = room?.let { Circle(w / 2f, it.centerY, it.ring / 2f * 1.04f) }
        // These carry their names beside or above the last button, so it may sit lower.
        val sideNames = id == "side_rail" || id == "cascade" || id == "twin_pillars"
        val nameH = if (sideNames) 0f else (names.maxOfOrNull { it.second } ?: 0f) + 2f
        val top = (if (portal != null) portal.y + portal.r + GAP else 40f) + size / 2f
        val bottom = max(top, ward - 8f - size / 2f - nameH)
        fun mapX(f: Float) = SIDE + f * (w - 2 * SIDE)
        fun mapY(f: Float) = top + f * (bottom - top)

        // The Infinity Loop lies on its side at any screen size, instead of stretching to fill it.
        val loop = min(0.8f, LOOP_SHAPE * (w - 2 * SIDE) / max(1f, bottom - top))
        val spots = PowerMenuLayouts.positions(id, n, loop)
        val x = FloatArray(n) { mapX(spots[it].x) }
        val y = FloatArray(n) { mapY(spots[it].y) }
        val r = FloatArray(n) { spots[it].s * size / 2f }
        val seat = PowerMenuLayouts.foxAnchor(id)
        val fox = Circle(mapX(seat.first), mapY(seat.second), PowerMenuLayouts.foxSize(id) * k / 2f)

        // Buttons that would touch each other, or the fox, move apart.
        for (round in 0 until 160) {
            var moved = false
            for (i in 0 until n) {
                for (j in i + 1 until n) {
                    val dx = x[j] - x[i]
                    // Exactly on top of each other (where the Infinity Loop crosses): part them up and down.
                    val dy = if (abs(dx) + abs(y[j] - y[i]) < 0.5f) 0.5f else y[j] - y[i]
                    val d = hypot(dx, dy).coerceAtLeast(0.01f)
                    val need = r[i] + r[j] + GAP
                    if (d < need) {
                        val p = (need - d) / 2f / d
                        x[i] -= dx * p; y[i] -= dy * p; x[j] += dx * p; y[j] += dy * p
                        moved = true
                    }
                }
                val dx = x[i] - fox.x
                val dy = y[i] - fox.y
                val d = hypot(dx, dy).coerceAtLeast(0.01f)
                val need = r[i] + fox.r + GAP
                if (d < need) {
                    val p = (need - d) / d
                    x[i] += dx * p; y[i] += dy * p
                    moved = true
                }
                x[i] = x[i].coerceIn(SIDE - 8f, w - SIDE + 8f)
                y[i] = y[i].coerceIn(top, max(top, ward - 8f - r[i]))
            }
            if (!moved) break
        }
        val buttons = List(n) { Circle(x[it], y[it], r[it]) }
        val round = buttons + fox + listOfNotNull(portal)

        // Every name: below, above, right or left of its button, whichever covers nothing.
        fun name(i: Int, side: Int): Box {
            val c = buttons[i]
            val (nw, nh) = names[i]
            // Near the edge a name slides inwards instead of running off the screen.
            val left = (c.x - nw / 2f).coerceIn(4f, max(4f, w - 4f - nw))
            return when (side) {
                0 -> Box(left, c.y + c.r + 1f, left + nw, c.y + c.r + 1f + nh)
                1 -> Box(left, c.y - c.r - 1f - nh, left + nw, c.y - c.r - 1f)
                2 -> Box(c.x + c.r + 2f, c.y - nh / 2f, c.x + c.r + 2f + nw, c.y + nh / 2f)
                else -> Box(c.x - c.r - 2f - nw, c.y - nh / 2f, c.x - c.r - 2f, c.y + nh / 2f)
            }
        }
        val choices = List(n) { i ->
            val order = when {
                id == "side_rail" -> intArrayOf(3, 0, 1, 2)
                id == "cascade" -> intArrayOf(2, 3, 0, 1)
                id == "infinity" && y[i] < mapY(LOOP_MIDDLE) - 4f -> intArrayOf(1, 0, 2, 3)
                else -> intArrayOf(0, 1, 2, 3)
            }
            order.mapIndexed { q, side ->
                val b = name(i, side)
                var cost = max(0f, 4f - b.l) + max(0f, b.r - (w - 4f)) + max(0f, b.b - (ward - 4f)) + max(0f, 4f - b.t)
                round.forEachIndexed { m, c -> if (m != i) cost += depth(b, c) }
                Triple(cost * 20f, q * 0.05f, b)
            }.sortedBy { it.first + it.second }
        }
        var bestCost = Float.MAX_VALUE
        var bestTrouble = 0f
        var bestNames: List<Box> = List(n) { choices[it][0].third }
        val picked = ArrayList<Box>(n)
        fun pick(i: Int, cost: Float, trouble: Float) {
            if (cost >= bestCost) return
            if (i == n) {
                bestCost = cost; bestTrouble = trouble; bestNames = picked.toList()
                return
            }
            for ((bad, taste, b) in choices[i]) {
                var clash = bad
                for (o in picked) clash += overlap(b, o)
                picked.add(b)
                pick(i + 1, cost + clash + taste, trouble + clash)
                picked.removeAt(picked.size - 1)
            }
        }
        pick(0, 0f, 0f)

        var trouble = bestTrouble
        for (i in 0 until n) {
            for (j in i + 1 until n) trouble += touch(buttons[i], buttons[j])
            trouble += touch(buttons[i], fox)
            if (portal != null) trouble += touch(buttons[i], portal)
        }
        return Result(buttons, bestNames, fox, room, SIDE, w - SIDE, top, bottom, k, if (trouble < 0.5f) 0f else trouble, loop)
    }

    /** How far two circles run into each other. */
    fun touch(a: Circle, b: Circle): Float = max(0f, a.r + b.r - hypot(a.x - b.x, a.y - b.y))

    /** How far a box runs into a circle. */
    fun depth(b: Box, c: Circle): Float {
        val dx = max(max(b.l - c.x, 0f), c.x - b.r)
        val dy = max(max(b.t - c.y, 0f), c.y - b.b)
        return max(0f, c.r + 1f - hypot(dx, dy))
    }

    /** The area two boxes share, counting a 1 dp gap between them. */
    fun overlap(a: Box, b: Box): Float {
        val x = min(a.r, b.r) - max(a.l, b.l) + 1f
        val y = min(a.b, b.b) - max(a.t, b.t) + 1f
        return if (x > 0f && y > 0f) x * y else 0f
    }

    /**
     * The Infinity Loop at [turn] radians, in the same 0..1 space as the button positions.
     * [tall] is the loop's height there. 0 is the far right, half a turn the far left.
     */
    fun infinity(turn: Double, tall: Float): Pair<Float, Float> {
        val d = 1.0 + sin(turn) * sin(turn)
        // sin * cos / d peaks at 1 / (2 * sqrt(2)), so this spans exactly [tall].
        return (0.5 + 0.5 * cos(turn) / d).toFloat() to (LOOP_MIDDLE + tall * sqrt(2.0) * sin(turn) * cos(turn) / d).toFloat()
    }

    /**
     * Where the buttons sit on the Infinity Loop: the same on both loops, read left loop
     * then right loop, top to bottom, with an odd one on the crossing between them.
     */
    fun loopTurns(count: Int): List<Double> {
        val each = count / 2
        // Up to this turn from the loop's far end; the top of a loop is at about 0.615.
        val reach = when { each <= 1 -> 0.0; each == 2 -> 0.5; each == 3 -> 0.68; else -> 0.95 }
        val side = List(each) { if (each == 1) 0.0 else reach - 2 * reach * it / (each - 1) }
        return side.map { PI - it } + (if (count % 2 == 1) listOf(PI / 2) else emptyList()) + side.map { -it }
    }

    /** A point on an oval that fills [rx] by [ry] around the middle, [deg] clockwise from the right. */
    fun oval(deg: Double, rx: Float = 0.5f, ry: Float = 0.5f, s: Float = 1f): FoxgateBtnPos {
        val a = deg * PI / 180.0
        return FoxgateBtnPos(0.5f + rx * cos(a).toFloat(), 0.5f + ry * sin(a).toFloat(), s)
    }

    /** How far [t] (0..1) is from the middle, 0..1. */
    fun fromMiddle(t: Float): Float = abs(2f * t - 1f)
}
