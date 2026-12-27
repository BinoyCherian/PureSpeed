package com.binoycherian.purespeed

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

internal data class SavedTrip(
    val id: Long,
    val savedAtMillis: Long,
    val distanceMeters: Float,
    val maxSpeedMps: Float,
    val activeSeconds: Float,
    val pointCount: Int = 0
)

/**
 * Trips and route points, stored only on this phone. The unsaved current trip uses [CURRENT].
 * All work runs in order on one background thread; results arrive on the main thread.
 */
internal class TripStore(private val context: Context) : SQLiteOpenHelper(context, NAME, null, 1) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT, saved_at INTEGER NOT NULL, " +
                "distance REAL NOT NULL, max_speed REAL NOT NULL, active_seconds REAL NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE points (id INTEGER PRIMARY KEY AUTOINCREMENT, trip_id INTEGER NOT NULL, " +
                "segment INTEGER NOT NULL, latitude REAL NOT NULL, longitude REAL NOT NULL, " +
                "time INTEGER NOT NULL, speed REAL NOT NULL)"
        )
        db.execSQL("CREATE INDEX points_trip ON points (trip_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun run(work: (SQLiteDatabase) -> Unit) {
        worker.execute {
            // A full disk or damaged file must not crash the speedometer.
            try {
                work(writableDatabase)
            } catch (e: RuntimeException) {
                Log.w("PureSpeed", "Trip storage failed", e)
            }
        }
    }

    fun addPoints(points: List<RoutePoint>) = run { db ->
        for (p in points) {
            db.insert("points", null, ContentValues().apply {
                put("trip_id", CURRENT)
                put("segment", p.segment)
                put("latitude", p.latitude)
                put("longitude", p.longitude)
                put("time", p.timeMillis)
                put("speed", p.speedMps)
            })
        }
    }

    /** Where GPX and ZIP files are written for sharing. */
    val exportFolder: File get() = File(context.cacheDir, "exports")

    fun loadPoints(tripId: Long, result: (List<RoutePoint>) -> Unit) = run { db ->
        val points = readPoints(db, tripId)
        main.post { result(points) }
    }

    private fun readPoints(db: SQLiteDatabase, tripId: Long): List<RoutePoint> {
        val points = mutableListOf<RoutePoint>()
        db.rawQuery(
            "SELECT segment, latitude, longitude, time, speed FROM points WHERE trip_id = ? ORDER BY id",
            arrayOf(tripId.toString())
        ).use {
            while (it.moveToNext()) {
                points += RoutePoint(it.getLong(0), it.getDouble(1), it.getDouble(2), it.getLong(3), it.getFloat(4))
            }
        }
        return points
    }

    fun listTrips(result: (List<SavedTrip>) -> Unit) = run { db ->
        val trips = mutableListOf<SavedTrip>()
        trips += readTrips(db)
        main.post { result(trips) }
    }

    private fun readTrips(db: SQLiteDatabase): List<SavedTrip> {
        val trips = mutableListOf<SavedTrip>()
        db.rawQuery(
            "SELECT id, saved_at, distance, max_speed, active_seconds, " +
                "(SELECT COUNT(*) FROM points WHERE trip_id = trips.id) FROM trips ORDER BY saved_at DESC", null
        ).use {
            while (it.moveToNext()) {
                trips += SavedTrip(it.getLong(0), it.getLong(1), it.getFloat(2), it.getFloat(3), it.getFloat(4), it.getInt(5))
            }
        }
        return trips
    }

    /**
     * Writes one ZIP holding a GPX file for every saved trip that has a route.
     * [result] receives null if there was nothing to write or writing failed.
     */
    fun exportAll(name: (SavedTrip) -> String, result: (File?) -> Unit) = run { db ->
        var file: File? = null
        try {
            val trips = readTrips(db).filter { it.pointCount > 0 }
            if (trips.isNotEmpty()) {
                exportFolder.deleteRecursively()
                exportFolder.mkdirs()
                val target = File(exportFolder, "PureSpeed-trips.zip")
                val names = RouteFormats.gpxFileNames(trips.map { it.savedAtMillis })
                target.outputStream().use { out ->
                    // One trip is read at a time, so many long trips do not fill the memory.
                    RouteFormats.writeZip(out, trips.indices.asSequence().map { i ->
                        names[i] to RouteFormats.gpx(name(trips[i]), readPoints(db, trips[i].id))
                    })
                }
                file = target
            }
        } catch (e: IOException) {
            Log.w("PureSpeed", "Export failed", e)
        } finally {
            main.post { result(file) }
        }
    }

    /** Moves the current route into a new saved trip. */
    fun saveCurrent(distanceMeters: Float, maxSpeedMps: Float, activeSeconds: Float, done: (Long) -> Unit) = run { db ->
        val savedAt = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val id = db.insertOrThrow("trips", null, ContentValues().apply {
                put("saved_at", savedAt)
                put("distance", distanceMeters)
                put("max_speed", maxSpeedMps)
                put("active_seconds", activeSeconds)
            })
            db.update("points", ContentValues().apply { put("trip_id", id) }, "trip_id = $CURRENT", null)
            db.setTransactionSuccessful()
            main.post { done(id) }
        } finally {
            db.endTransaction()
        }
    }

    /** Turns a saved trip back into the current one. */
    fun reopen(id: Long) = run { db ->
        db.beginTransaction()
        try {
            db.update("points", ContentValues().apply { put("trip_id", CURRENT) }, "trip_id = ?", arrayOf(id.toString()))
            db.delete("trips", "id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clearCurrent() = run { db -> db.delete("points", "trip_id = $CURRENT", null) }

    fun deleteTrip(id: Long, done: () -> Unit = {}) = run { db ->
        db.delete("points", "trip_id = ?", arrayOf(id.toString()))
        db.delete("trips", "id = ?", arrayOf(id.toString()))
        exportFolder.deleteRecursively()
        main.post(done)
    }

    fun deleteAll(done: () -> Unit = {}) = run { db ->
        db.delete("points", null, null)
        db.delete("trips", null, null)
        exportFolder.deleteRecursively()
        main.post(done)
    }

    companion object {
        const val NAME = "trips.db"
        const val CURRENT = 0L
    }
}
