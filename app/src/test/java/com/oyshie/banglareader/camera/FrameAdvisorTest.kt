package com.oyshie.banglareader.camera

import com.oyshie.banglareader.camera.FrameAdvisor.Advice
import org.junit.Assert.assertEquals
import org.junit.Test

class FrameAdvisorTest {

    /** A 12 x 16 grid with text (value 20) inside the given cell range, paper (2) elsewhere. */
    private fun grid(x0: Int, x1: Int, y0: Int, y1: Int) =
        FloatArray(12 * 16) { i -> if (i % 12 in x0..x1 && i / 12 in y0..y1) 20f else 2f }

    private fun advise(x0: Int, x1: Int, y0: Int, y1: Int, moving: Boolean = false) =
        FrameAdvisor.decide(grid(x0, x1, y0, y1), 12, 16, moving)

    @Test fun wellFramedPageIsGood() = assertEquals(Advice.GOOD, advise(1, 10, 1, 14))
    @Test fun textOnBothSidesMeansTooClose() = assertEquals(Advice.RAISE, advise(0, 11, 2, 13))
    @Test fun textCutAtLeft() = assertEquals(Advice.MOVE_LEFT, advise(0, 9, 2, 13))
    @Test fun textCutAtRight() = assertEquals(Advice.MOVE_RIGHT, advise(2, 11, 2, 13))
    @Test fun textCutAtTop() = assertEquals(Advice.MOVE_FORWARD, advise(1, 10, 0, 12))
    @Test fun textCutAtBottom() = assertEquals(Advice.MOVE_BACK, advise(1, 10, 3, 15))
    @Test fun smallPageMeansTooFar() = assertEquals(Advice.LOWER, advise(4, 7, 5, 9))
    @Test fun nothingSeen() = assertEquals(Advice.NO_PAGE, advise(5, 5, 5, 5))
    @Test fun shakingPhone() = assertEquals(Advice.HOLD_STILL, advise(1, 10, 1, 14, moving = true))

    @Test fun darkFrame() {
        val frame = ByteArray(640 * 480) { 10 }
        assertEquals(Advice.TOO_DARK, FrameAdvisor().analyze(frame, 640, 480, 640, 90))
    }

    /** White or black print, as rows of small strokes, in the middle of the picture. */
    private fun page(paper: Int, ink: Int) = ByteArray(640 * 480) { i ->
        val x = i % 640; val y = i / 640
        val stroke = x in 90..550 && y in 70..410 && y % 16 < 8 && x % 8 < 3
        (if (stroke) ink else paper).toByte()
    }

    @Test fun blackPageWithWhitePrintIsNotTooDark() {
        assertEquals(Advice.GOOD, FrameAdvisor().analyze(page(12, 235), 640, 480, 640, 90))
        assertEquals(Advice.GOOD, FrameAdvisor().analyze(page(235, 12), 640, 480, 640, 90))
    }

    @Test fun printInADarkRoomIsStillTooDark() =
        assertEquals(Advice.TOO_DARK, FrameAdvisor().analyze(page(40, 5), 640, 480, 640, 90))

    @Test fun lampInADarkRoomIsStillTooDark() {
        val frame = ByteArray(640 * 480) { i -> (if (i % 640 in 280..400 && i / 640 in 180..300) 250 else 8).toByte() }
        assertEquals(Advice.TOO_DARK, FrameAdvisor().analyze(frame, 640, 480, 640, 90))
    }

    @Test fun realPhotosNeedTheRightAdvice() {
        // Optional check on the two real photos from the phone, when they are on this computer.
        // Files are raw 8-bit brightness, 1536 x 2048, made from the photos with Python.
        for ((path, expected) in listOf(
            "/home/user/real/u0.gray" to Advice.RAISE,      // left text near edge, right page cut
            "/home/user/real2/u1.gray" to Advice.RAISE,      // left page cut at left edge, strip of right page at right
        )) {
            val f = java.io.File(path)
            if (!f.exists()) continue
            val lum = f.readBytes()
            val img = object { val width = 1536; val height = 2048 }
            val advisor = FrameAdvisor()
            assertEquals(path, expected, advisor.analyze(lum, img.width, img.height, img.width, 0))
        }
    }
}
