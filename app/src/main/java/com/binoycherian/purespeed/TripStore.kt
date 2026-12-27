package com.binoycherian.purespeed

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors

internal data class SavedTrip(
    val id: Long,
    val savedAtMillis: Long,
    val distanceMeters: Float,
    val maxSpeedMps: Float,
    val activeSeconds: Float
)

/**
 * Trips and route points, stored only on this phone. The unsaved current trip uses [CURRENT].
 * All work runs in order on one background thread; results arrive on the main thread.
 */
internal class TripStore(context: Context) : SQLiteOpenHelper(context, NAME, null, 1) {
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

    fun loadPoints(tripId: Long, result: (List<RoutePoint>) -> Unit) = run { db ->
        val points = mutableListOf<RoutePoint>()
        db.rawQuery(
            "SELECT segment, latitude, longitude, time, speed FROM points WHERE trip_id = ? ORDER BY id",
            arrayOf(tripId.toString())
        ).use {
            while (it.moveToNext()) {
                points += RoutePoint(it.getLong(0), it.getDouble(1), it.getDouble(2), it.getLong(3), it.getFloat(4))
            }
        }
        main.post { result(points) }
    }

    fun listTrips(result: (List<SavedTrip>) -> Unit) = run { db ->
        val trips = mutableListOf<SavedTrip>()
        db.rawQuery("SELECT id, saved_at, distance, max_speed, active_seconds FROM trips ORDER BY saved_at DESC", null).use {
            while (it.moveToNext()) {
                trips += SavedTrip(it.getLong(0), it.getLong(1), it.getFloat(2), it.getFloat(3), it.getFloat(4))
            }
        }
        main.post { result(trips) }
    }

    /** Moves the current route into a new saved trip. */
    fun saveCurrent(distanceMeters: Float, maxSpeedMps: Float, activeSeconds: Float) = run { db ->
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
        } finally {
            db.endTransaction()
        }
    }

    fun clearCurrent() = run { db -> db.delete("points", "trip_id = $CURRENT", null) }

    fun deleteTrip(id: Long, done: () -> Unit = {}) = run { db ->
        db.delete("points", "trip_id = ?", arrayOf(id.toString()))
        db.delete("trips", "id = ?", arrayOf(id.toString()))
        main.post(done)
    }

    fun deleteAll(done: () -> Unit = {}) = run { db ->
        db.delete("points", null, null)
        db.delete("trips", null, null)
        main.post(done)
    }

    companion object {
        const val NAME = "trips.db"
        const val CURRENT = 0L
    }
}
