package com.CEN4090c.aisight

import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests for ObjectTracker: track confirmation, ID stability, ByteTrack's two-stage
 * matching, lost-track timeout, direction, distance and time to contact.
 *
 * Runs on the JVM with Robolectric, because ObjectTracker uses android.graphics.RectF.
 * Frames are 504 x 896, the size the glasses stream.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ObjectTrackerTest {

    private lateinit var tracker: ObjectTracker

    @Before
    fun setUp() {
        tracker = ObjectTracker() // default settings, focalPx = 640
    }

    // ---- Helpers ----

    private fun det(
        label: String = "person",
        score: Float = 0.9f,
        left: Float = 152f, top: Float = 224f, right: Float = 352f, bottom: Float = 672f,
    ) = DetectedObject(label, score, RectF(left, top, right, bottom), direction = "ahead")

    private fun frame(vararg objects: DetectedObject) =
        FrameDetections(objects.toList(), imageWidth = 504, imageHeight = 896, inferenceMs = 0)

    /** Feeds the same detections twice (100 ms apart) so new tracks get confirmed. */
    private fun confirm(vararg objects: DetectedObject): List<TrackedObject> {
        tracker.update(frame(*objects), 0)
        return tracker.update(frame(*objects), 100)
    }

    // ---- Confirmation and IDs ----

    @Test
    fun newObject_isConfirmedAfterTwoFrames() {
        val result = confirm(det())
        assertEquals(1, result.size)
        assertEquals(1, result[0].id)
        assertEquals("person", result[0].label)
    }

    @Test
    fun movingObject_keepsTheSameId() {
        confirm(det())
        var lastId = -1
        for (i in 1..5) {
            val shift = i * 10f
            val result = tracker.update(
                frame(det(left = 152f + shift, right = 352f + shift)),
                100L + i * 100,
            )
            assertEquals(1, result.size)
            lastId = result[0].id
        }
        assertEquals(1, lastId)
    }

    @Test
    fun separateObjects_getDifferentIds() {
        val result = confirm(
            det(left = 10f, right = 110f, top = 300f, bottom = 600f),
            det(left = 390f, right = 490f, top = 300f, bottom = 600f),
        )
        assertEquals(2, result.size)
        assertEquals(2, result.map { it.id }.toSet().size)
    }

    // ---- ByteTrack two-stage matching ----

    @Test
    fun lowScoreDetection_cannotStartATrack() {
        val result = confirm(det(score = 0.3f))
        assertTrue("scores under 0.5 should never start a track", result.isEmpty())
    }

    @Test
    fun lowScoreDetection_keepsAnExistingTrackAlive() {
        confirm(det(score = 0.9f))
        val result = tracker.update(frame(det(score = 0.3f)), 200)
        assertEquals(1, result.size)
        assertEquals(1, result[0].id)
    }

    @Test
    fun differentLabel_doesNotContinueATrack() {
        confirm(det(label = "person"))
        // A chair in exactly the same place must not take over the person's track
        val chairFrame = tracker.update(frame(det(label = "chair")), 200)
        assertTrue(chairFrame.none { it.label == "person" })
        // The person comes back within the timeout and keeps ID 1
        val back = tracker.update(frame(det(label = "person")), 300)
        assertEquals(1, back.single { it.label == "person" }.id)
    }

    // ---- Lost tracks ----

    @Test
    fun briefOcclusion_keepsTheSameId() {
        confirm(det())
        tracker.update(frame(), 500) // object hidden for one frame
        val result = tracker.update(frame(det()), 600)
        assertEquals(1, result.single().id)
    }

    @Test
    fun trackLostLongerThanOneSecond_getsANewId() {
        confirm(det()) // ID 1, last seen at 100 ms
        tracker.update(frame(), 1300) // 1.2 s unseen: dropped
        tracker.update(frame(det()), 1400)
        val result = tracker.update(frame(det()), 1500)
        assertEquals(2, result.single().id)
    }

    // ---- Direction ----

    @Test
    fun direction_isBasedOnFrameThirds() {
        val result = confirm(
            det(left = 20f, right = 100f, top = 300f, bottom = 600f),  // center x 60: left third
            det(left = 212f, right = 292f, top = 300f, bottom = 600f), // center x 252: middle third
            det(left = 404f, right = 484f, top = 300f, bottom = 600f), // center x 444: right third
        )
        val byCenter = result.sortedBy { it.box.centerX() }.map { it.direction }
        assertEquals(listOf("left", "ahead", "right"), byCenter)
    }

    // ---- Distance ----

    @Test
    fun distance_usesThePinholeModel() {
        // 1.70 m person x 640 px focal / 448 px box height = 2.43 m
        val result = confirm(det(top = 224f, bottom = 672f))
        val distance = result.single().distanceMeters
        assertNotNull(distance)
        assertEquals(2.43f, distance!!, 0.01f)
    }

    @Test
    fun distance_isNullForAnObjectWithNoKnownHeight() {
        val result = confirm(det(label = "cup"))
        assertNull(result.single().distanceMeters)
    }

    @Test
    fun boxTouchingTheFrameEdge_isCutOffWithNoDistance() {
        val result = confirm(det(top = 0f, bottom = 500f))
        assertTrue(result.single().cutOff)
        assertNull(result.single().distanceMeters)
    }

    @Test
    fun calibrateFocalPx_matchesTheFormula() {
        // 448 px box, 2.0 m away, 1.70 m tall: 448 x 2.0 / 1.70 = 527.06 px
        assertEquals(527.06f, ObjectTracker.calibrateFocalPx(448f, 2.0f, 1.70f), 0.01f)
    }

    // ---- Time to contact ----

    @Test
    fun stationaryObject_hasNoTimeToContact() {
        confirm(det())
        val result = tracker.update(frame(det()), 200)
        assertNull(result.single().timeToContactSec)
        assertTrue(!result.single().approaching)
    }

    @Test
    fun growingBox_getsATimeToContact() {
        // Box height grows 30 px every 100 ms (300 px/s) around a fixed center
        var result: List<TrackedObject> = emptyList()
        for (i in 0..6) {
            val h = 200f + 30f * i
            result = tracker.update(
                frame(det(label = "cup", left = 252f - h / 4, right = 252f + h / 4, top = 448f - h / 2, bottom = 448f + h / 2)),
                i * 100L,
            )
        }
        val ttc = result.single().timeToContactSec
        assertNotNull("an object growing this fast is approaching", ttc)
        assertTrue("expected contact within 3 s, got $ttc", ttc!! < 3f)
        assertTrue(result.single().approaching)
    }
}