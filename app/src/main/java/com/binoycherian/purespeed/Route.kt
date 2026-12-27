package com.binoycherian.purespeed

import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One saved position. Points with the same [segment] are joined by a line; segments are not. */
internal data class RoutePoint(
    val segment: Long,
    val latitude: Double,
    val longitude: Double,
    val timeMillis: Long,
    val speedMps: Float
)

internal data class Fix(val latitude: Double, val longitude: Double, val timeMillis: Long, val speedMps: Float)

/**
 * Turns counted distance segments into route points. A gap (pause, lost signal, app not visible)
 * starts a new segment, so the map never draws a straight line across it.
 */
internal class RouteRecorder {
    private var lastTimeMillis: Long? = null
    private var segment = 0L

    fun record(previous: Fix, current: Fix): List<RoutePoint> {
        val points = mutableListOf<RoutePoint>()
        if (previous.timeMillis != lastTimeMillis) {
            segment = previous.timeMillis
            points += previous.toPoint()
        }
        points += current.toPoint()
        lastTimeMillis = current.timeMillis
        return points
    }

    fun reset() {
        lastTimeMillis = null
    }

    private fun Fix.toPoint() = RoutePoint(segment, latitude, longitude, timeMillis, speedMps)
}

/** Drawing and export formats for a route. */
internal object RouteFormats {
    fun segments(points: List<RoutePoint>): List<List<RoutePoint>> =
        points.groupBy { it.segment }.values.toList()

    /** Keeps long trips light to draw while keeping both ends of every segment. */
    fun thin(points: List<RoutePoint>, limit: Int = 3000): List<RoutePoint> {
        if (points.size <= limit) return points
        val step = (points.size + limit - 1) / limit
        return points.filterIndexed { i, point ->
            i % step == 0 || i == points.lastIndex ||
                points[i - 1].segment != point.segment || points[i + 1].segment != point.segment
        }
    }

    /** Parts of the route driven at 90% or more of its highest speed. Empty for walking-pace trips. */
    fun fastParts(points: List<RoutePoint>): List<List<RoutePoint>> {
        val top = points.maxOfOrNull { it.speedMps } ?: return emptyList()
        if (top < 5f) return emptyList()
        val parts = mutableListOf<List<RoutePoint>>()
        var run = mutableListOf<RoutePoint>()
        fun finish() {
            if (run.size > 1) parts += run
            run = mutableListOf()
        }
        for (point in points) {
            if (run.isNotEmpty() && run.last().segment != point.segment) finish()
            if (point.speedMps >= top * 0.9f) run += point else finish()
        }
        finish()
        return parts
    }

    fun lineGeoJson(lines: List<List<RoutePoint>>): String =
        lines.filter { it.size > 1 }.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { line ->
            line.joinToString(",", """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""", "]}}") {
                "[${it.longitude},${it.latitude}]"
            }
        }

    fun pointGeoJson(point: RoutePoint?): String {
        if (point == null) return """{"type":"FeatureCollection","features":[]}"""
        return """{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[${point.longitude},${point.latitude}]}}"""
    }

    /** GPX file names by date and time; trips in the same minute get a number. */
    fun gpxFileNames(timesMillis: List<Long>, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val format = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.US).withZone(zone)
        val used = mutableMapOf<String, Int>()
        return timesMillis.map { time ->
            val stem = "PureSpeed-" + format.format(Instant.ofEpochMilli(time))
            val number = (used[stem] ?: 0) + 1
            used[stem] = number
            if (number == 1) "$stem.gpx" else "$stem-$number.gpx"
        }
    }

    fun writeZip(out: OutputStream, files: Sequence<Pair<String, String>>) {
        ZipOutputStream(out).use { zip ->
            for ((name, text) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    fun gpx(name: String, points: List<RoutePoint>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"Pure Speed\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        append("<trk><name>").append(name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")).append("</name>\n")
        for (segment in segments(points)) {
            append("<trkseg>\n")
            for (p in segment) {
                append(String.format(Locale.US, "<trkpt lat=\"%.7f\" lon=\"%.7f\">", p.latitude, p.longitude))
                append("<time>").append(Instant.ofEpochMilli(p.timeMillis)).append("</time></trkpt>\n")
            }
            append("</trkseg>\n")
        }
        append("</trk>\n</gpx>\n")
    }
}
