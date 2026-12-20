package com.unrealvision.core.layout

import com.unrealvision.core.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ScreenLayoutTest {
    private val view = Size(1920, 1080)
    private val focal = 2594.0
    private val gap = Math.toRadians(3.0)

    private fun layout(vararg specs: ScreenSpec, arrangement: Arrangement = Arrangement.ARC) =
        ScreenLayout(specs.toList(), arrangement, view, 40)

    @Test
    fun shapesAndSizesGiveThePixelSize() {
        val layout = layout(ScreenSpec(ScreenShape.WIDE, 100), ScreenSpec(ScreenShape.TALL, 100), ScreenSpec(ScreenShape.ULTRAWIDE, 50))
        assertEquals(Size(1920, 1080), layout.size(0))
        assertEquals(1080, layout.size(1).height)
        assertEquals(606, layout.size(1).width)
        assertEquals(540, layout.size(2).height)
        assertEquals(1260, layout.size(2).width)
    }

    @Test
    fun aRowLiesSideBySideWithGapsAndCentredHeights() {
        val layout = layout(ScreenSpec(), ScreenSpec(ScreenShape.TALL), ScreenSpec())
        assertEquals(1, layout.rows)
        assertEquals(3, layout.columns)
        val second = layout.rect(1)
        assertEquals(1920 + 40, second.left)
        assertEquals(0, second.top)
        assertEquals(layout.rect(2).left, second.right + 40)
        assertEquals(1920 + 40 + 606 + 40 + 1920, layout.canvas.width)
    }

    @Test
    fun twoRowsFillRowByRowAndColumnStacks() {
        val rows = layout(ScreenSpec(), ScreenSpec(), ScreenSpec(), ScreenSpec(), arrangement = Arrangement.TWO_ROWS)
        assertEquals(2, rows.rows)
        assertEquals(2, rows.columns)
        assertEquals(1080 + 40, rows.rect(2).top)
        val column = layout(ScreenSpec(), ScreenSpec(), arrangement = Arrangement.COLUMN)
        assertEquals(1, column.columns)
        assertEquals(1080 + 40, column.rect(1).top)
    }

    @Test
    fun theCursorCrossesToTheNeighbourAtTheSameHeight() {
        val layout = layout(ScreenSpec(), ScreenSpec(ScreenShape.WIDE, 50))
        val first = layout.rect(0)
        val second = layout.rect(1)
        // Leaving the first screen's right edge at mid height enters the second at mid height.
        val (x, y) = layout.transport(0, first.right + 5f, 540f)
        assertTrue(second.contains(x, y))
        assertEquals(second.top + second.height / 2f, y, 1f)
        // Leaving where there is no neighbour keeps it on the screen.
        val (x2, y2) = layout.transport(0, first.left - 30f, 300f)
        assertEquals(first.left.toFloat(), x2, 0.01f)
        assertEquals(300f, y2, 0.01f)
        // Back again from the second to the first.
        val (x3, _) = layout.transport(1, second.left - 10f, second.centerY.toFloat())
        assertTrue(first.contains(x3, 300f))
    }

    @Test
    fun theCursorCrossesBetweenRows() {
        val layout = layout(ScreenSpec(), ScreenSpec(), ScreenSpec(), ScreenSpec(), arrangement = Arrangement.TWO_ROWS)
        val (x, y) = layout.transport(0, 500f, layout.rect(0).bottom + 3f)
        assertEquals(2, layout.screenAt(x, y))
    }

    @Test
    fun anArcIsCentredAndScreensDoNotOverlap() {
        val layout = layout(ScreenSpec(), ScreenSpec(ScreenShape.TALL), ScreenSpec())
        assertEquals(0.0, layout.yaw(1, focal, gap), 1e-9)
        assertEquals(-layout.yaw(0, focal, gap), layout.yaw(2, focal, gap), 1e-9)
        val wide = 2 * kotlin.math.atan(960 / focal)
        val tall = 2 * kotlin.math.atan(303 / focal)
        assertEquals((wide + tall) / 2 + gap, layout.yaw(2, focal, gap) - layout.yaw(1, focal, gap), 1e-9)
        assertEquals(layout.halfSpanX(focal, gap), abs(layout.yaw(0, focal, gap)) + wide / 2, 1e-9)
    }

    @Test
    fun aFlatWallSharesOnePlane() {
        val layout = layout(ScreenSpec(), ScreenSpec(), arrangement = Arrangement.FLAT)
        assertEquals(0.0, layout.planeYaw(0, focal, gap), 1e-9)
        assertEquals(layout.planeOriginX(0), layout.planeOriginX(1), 1e-9)
        assertTrue(layout.yaw(0, focal, gap) < 0 && layout.yaw(1, focal, gap) > 0)
    }

    @Test
    fun specsSurviveTheirTextForm() {
        val specs = listOf(ScreenSpec(ScreenShape.TALL, 80), ScreenSpec(ScreenShape.ULTRAWIDE, 120))
        assertEquals(specs, ScreenSpec.parseList(ScreenSpec.formatList(specs)))
        assertEquals(3, ScreenSpec.fit(specs, 3).size)
        assertEquals(ScreenSpec(ScreenShape.ULTRAWIDE, 120), ScreenSpec.fit(specs, 3)[2])
        assertEquals(listOf(ScreenSpec()), ScreenSpec.fit(emptyList(), 1))
    }

    @Test fun mapUsesActualGapAndForeshortensFlatSideScreens() {
        val specs = Array(3) { ScreenSpec() }
        val arc = layout(*specs)
        for (degrees in listOf(0.0, 3.0, 15.0)) {
            val gapAngle = Math.toRadians(degrees)
            val first = arc.angularBounds(0, focal, gapAngle)
            val second = arc.angularBounds(1, focal, gapAngle)
            assertEquals(degrees, second[0] - first[2], 1e-6)
        }
        val flat = layout(*specs, arrangement = Arrangement.FLAT)
        val left = flat.angularBounds(0, focal, gap)
        val middle = flat.angularBounds(1, focal, gap)
        assertTrue(left[2] < middle[0])
        assertTrue(left[2] - left[0] < middle[2] - middle[0])
    }
}
