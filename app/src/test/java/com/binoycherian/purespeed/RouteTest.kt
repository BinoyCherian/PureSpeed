package com.binoycherian.purespeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTest {
    @Test
    fun tripsFromTheSameMinuteGetDifferentFileNames() {
        assertEquals(
            listOf("PureSpeed-1970-01-01-0000.gpx", "PureSpeed-1970-01-01-0000-2.gpx", "PureSpeed-1970-01-01-0001.gpx"),
            RouteFormats.gpxFileNames(listOf(0L, 1_000L, 60_000L), java.time.ZoneOffset.UTC)
        )
    }

    @Test
    fun zipHoldsEveryFile() {
        val out = java.io.ByteArrayOutputStream()
        RouteFormats.writeZip(out, sequenceOf("a.gpx" to "one", "b.gpx" to "two"))
        val read = mutableListOf<Pair<String, String>>()
        java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                read += entry.name to zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertEquals(listOf("a.gpx" to "one", "b.gpx" to "two"), read)
    }

    private fun fix(time: Long, speed: Float = 10f) = Fix(51.5 + time / 1e7, -0.12, time, speed)

    private fun point(segment: Long, time: Long, speed: Float = 10f) =
        RoutePoint(segment, 51.5, -0.12, time, speed)

    @Test
    fun continuousDrivingStaysInOneSegment() {
        val recorder = RouteRecorder()
        val points = recorder.record(fix(1000), fix(2000)) + recorder.record(fix(2000), fix(3000))
        assertEquals(listOf(1000L, 2000L, 3000L), points.map { it.timeMillis })
        assertEquals(1, RouteFormats.segments(points).size)
    }

    @Test
    fun aGapStartsANewSegment() {
        val recorder = RouteRecorder()
        val points = recorder.record(fix(1000), fix(2000)) + recorder.record(fix(60_000), fix(61_000))
        assertEquals(2, RouteFormats.segments(points).size)
    }

    @Test
    fun exportKeepsSegmentsSeparate() {
        val gpx = RouteFormats.gpx("A & B", listOf(point(1, 0), point(1, 1000), point(2, 9000)))
        assertEquals(2, Regex("<trkseg>").findAll(gpx).count())
        assertEquals(3, Regex("<trkpt ").findAll(gpx).count())
        assertTrue(gpx.contains("A &amp; B"))
        assertTrue(gpx.contains("<time>1970-01-01T00:00:01Z</time>"))
    }

    @Test
    fun aLineNeedsTwoPoints() {
        assertEquals("""{"type":"FeatureCollection","features":[]}""", RouteFormats.lineGeoJson(listOf(listOf(point(1, 0)))))
    }

    @Test
    fun thinningKeepsTheEndsOfEachSegment() {
        val points = (0L until 100).map { point(if (it < 50) 1 else 2, it) }
        val thinned = RouteFormats.thin(points, limit = 10)
        assertTrue(thinned.size < 30)
        assertTrue(thinned.map { it.timeMillis }.containsAll(listOf(0L, 49L, 50L, 99L)))
    }

    @Test
    fun fastPartsAreNearTheTopSpeedAndSkipWalking() {
        val points = listOf(point(1, 0, 5f), point(1, 1, 29f), point(1, 2, 30f), point(1, 3, 5f))
        assertEquals(listOf(listOf(1L, 2L)), RouteFormats.fastParts(points).map { part -> part.map { it.timeMillis } })
        assertTrue(RouteFormats.fastParts(listOf(point(1, 0, 1f), point(1, 1, 1f))).isEmpty())
    }
}
