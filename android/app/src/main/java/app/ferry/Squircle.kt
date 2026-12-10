package app.ferry

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.min

/**
 * iOS's continuous ("squircle") corners: the curve eases into the straight edge instead of
 * meeting it at a point, as on iPhone cards, menus and app icons. Uses the curve Apple's
 * rounded rectangles follow, which reaches about 1.53 × the radius along each edge.
 */
class SquircleShape(private val radius: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = min(with(density) { radius.toPx() }, min(size.width, size.height) / 2f / EXTENT)
        if (r <= 0f) return Outline.Rectangle(size.toRect())
        val w = size.width
        val h = size.height
        val path = Path()
        // Each corner: where it is, the direction back along the edge coming in (u), and along the edge going out (v).
        val corners = listOf(
            Triple(Offset(w, 0f), Offset(-1f, 0f), Offset(0f, 1f)),  // top right
            Triple(Offset(w, h), Offset(0f, -1f), Offset(-1f, 0f)),  // bottom right
            Triple(Offset(0f, h), Offset(1f, 0f), Offset(0f, -1f)),  // bottom left
            Triple(Offset(0f, 0f), Offset(0f, 1f), Offset(1f, 0f)),  // top left
        )
        corners.forEachIndexed { index, (corner, u, v) ->
            fun at(a: Float, b: Float) = corner + u * (a * r) + v * (b * r)
            val start = at(EXTENT, 0f)
            if (index == 0) path.moveTo(start.x, start.y) else path.lineTo(start.x, start.y)
            for (segment in CURVE) {
                val c1 = at(segment[0], segment[1])
                val c2 = at(segment[2], segment[3])
                val end = at(segment[4], segment[5])
                path.cubicTo(c1.x, c1.y, c2.x, c2.y, end.x, end.y)
            }
        }
        path.close()
        return Outline.Generic(path)
    }

    override fun equals(other: Any?) = other is SquircleShape && other.radius == radius
    override fun hashCode() = radius.hashCode()

    private companion object {
        const val EXTENT = 1.52866483f
        /** One corner as three cubic segments: control 1, control 2, end (in multiples of the radius). */
        val CURVE = listOf(
            floatArrayOf(1.08849323f, 0f, 0.86840689f, 0f, 0.63149399f, 0.07491100f),
            floatArrayOf(0.37282392f, 0.16905573f, 0.16905573f, 0.37282392f, 0.07491100f, 0.63149399f),
            floatArrayOf(0f, 0.86840689f, 0f, 1.08849323f, 0f, EXTENT),
        )
    }
}

private fun Size.toRect() = androidx.compose.ui.geometry.Rect(Offset.Zero, this)
