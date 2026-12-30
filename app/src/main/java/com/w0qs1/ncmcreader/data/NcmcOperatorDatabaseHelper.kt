package com.w0qs1.ncmcreader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import androidx.core.content.edit
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale

data class TransitLine(
    val name: String,
    val colour: String? // e.g. "0072BC"
)

data class ResolvedStation(
    val operatorName: String,
    val transitMode: String,
    val stationName: String,
    val lines: List<TransitLine> = emptyList(),
    val timezone: String = "IST"
)

class NcmcOperatorDatabaseHelper(private val context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    companion object {
        private const val TAG = "NCMC_OP_DB"
        private val installLock = Any()
        private const val DATABASE_NAME = "ncmc.db"
        private const val DATABASE_VERSION = 5
        private const val PREFS_NAME = "ncmc_op_db_prefs"
        private const val KEY_ETAG = "db_etag"
        private const val DB_GITHUB_URL = "https://raw.githubusercontent.com/w0qs1/NCMC_IDs/main/data/ncmc.db"
    }

    init {
        // Startup, widget and scan helpers may share the same database file.
        synchronized(installLock) { copyDatabaseFromAssetsIfPresent() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        val createOperators = """
            CREATE TABLE IF NOT EXISTS operators (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                mode TEXT NOT NULL,
                timezone TEXT NOT NULL DEFAULT 'IST',
                fare_unit INTEGER NOT NULL DEFAULT 10 CHECK (fare_unit IN (10, 100))
            )
        """.trimIndent()

        val createStations = """
            CREATE TABLE IF NOT EXISTS stations (
                id INTEGER PRIMARY KEY,
                operator_id TEXT NOT NULL,
                reader_id TEXT,
                stop_name TEXT NOT NULL DEFAULT '',
                comments TEXT NOT NULL DEFAULT '',
                UNIQUE (operator_id, reader_id),
                FOREIGN KEY (operator_id) REFERENCES operators (id)
            )
        """.trimIndent()

        val createIndex = "CREATE INDEX IF NOT EXISTS idx_stations_operator ON stations (operator_id);"

        val createLines = """
            CREATE TABLE IF NOT EXISTS lines (
                id INTEGER PRIMARY KEY,
                operator_id TEXT NOT NULL,
                name TEXT NOT NULL COLLATE NOCASE,
                colour TEXT,
                UNIQUE (operator_id, name),
                FOREIGN KEY (operator_id) REFERENCES operators (id)
            )
        """.trimIndent()

        val createStationLines = """
            CREATE TABLE IF NOT EXISTS station_lines (
                station_id INTEGER NOT NULL,
                line_id INTEGER NOT NULL,
                PRIMARY KEY (station_id, line_id),
                FOREIGN KEY (station_id) REFERENCES stations (id) ON DELETE CASCADE,
                FOREIGN KEY (line_id) REFERENCES lines (id) ON DELETE CASCADE
            )
        """.trimIndent()

        val createStationLinesIndex = "CREATE INDEX IF NOT EXISTS idx_station_lines_line ON station_lines (line_id);"

        db.execSQL(createOperators)
        db.execSQL(createStations)
        db.execSQL(createIndex)
        db.execSQL(createLines)
        db.execSQL(createStationLines)
        db.execSQL(createStationLinesIndex)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // The bundled DB normally replaces an older copy before opening it.
        // Without the asset, retain the existing data and treat units as unknown.
        // Unknown units use the default for scans and never reprice saved history.
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE operators ADD COLUMN timezone TEXT NOT NULL DEFAULT 'IST'")
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE operators ADD COLUMN fare_unit INTEGER CHECK (fare_unit IN (10, 100))")
        }
    }

    private fun copyDatabaseFromAssetsIfPresent() {
        val dbFile = context.getDatabasePath(DATABASE_NAME)
        var needsCopy = (!dbFile.exists()) || (dbFile.length() == 0L)
        if (!needsCopy) {
            try {
                SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    if (db.version < DATABASE_VERSION) {
                        needsCopy = true
                    }
                }
            } catch (_: Exception) {
                needsCopy = true
            }
        }

        if (needsCopy) {
            try {
                if (context.assets.open(DATABASE_NAME).use(::installDatabase)) {
                    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Asset $DATABASE_NAME copy failed: ${e.message}")
            }
        }
    }

    // Check a candidate before replacing the working copy. Older downloads
    // must not silently remove fare units during a staggered rollout.
    internal fun installDatabase(source: InputStream): Boolean {
        val dbFile = context.getDatabasePath(DATABASE_NAME)
        dbFile.parentFile?.mkdirs()
        val candidate = File.createTempFile(DATABASE_NAME, ".tmp", dbFile.parentFile)
        try {
            candidate.outputStream().use { source.copyTo(it) }
            SQLiteDatabase.openDatabase(candidate.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                if (db.version != DATABASE_VERSION) return false
                db.rawQuery("SELECT id, timezone, fare_unit FROM operators LIMIT 1", null).use {
                    if (!it.moveToFirst()) return false
                }
            }
            synchronized(installLock) {
                close()
                if (!candidate.renameTo(dbFile)) return false
                File(dbFile.path + "-wal").delete()
                File(dbFile.path + "-journal").delete()
                return true
            }
        } finally {
            candidate.delete()
        }
    }

    /** Read once per scan or history update, including operators without a station match. */
    internal fun readFareUnits(): OperatorFareUnits {
        val units = mutableMapOf<Int, Int>()
        try {
            readableDatabase.rawQuery("SELECT id, fare_unit FROM operators", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0).toIntOrNull(16) ?: continue
                    units[id] = cursor.getInt(1)
                }
            }
        } catch (_: Exception) {
            Log.d(TAG, "Operator fare data unavailable. Using the default unit.")
        }
        return OperatorFareUnits(units)
    }

    /**
     * Asynchronously checks GitHub for an updated version of ncmc.db.
     * If updated (HTTP 200 with new ETag), downloads and atomically updates local database.
     */
    fun checkForRemoteUpdate(onUpdated: (() -> Unit)? = null) {
        Thread {
            try {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val savedEtag = prefs.getString(KEY_ETAG, "") ?: ""

                val url = URI(DB_GITHUB_URL).toURL()
                val connection = url.openConnection() as HttpURLConnection
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 10000
                connection.readTimeout = 10000
                connection.requestMethod = "GET"

                if (savedEtag.isNotEmpty()) {
                    connection.setRequestProperty("If-None-Match", savedEtag)
                }

                val responseCode = connection.responseCode
                if (responseCode == HttpURLConnection.HTTP_OK) {
                    val newEtag = connection.getHeaderField("ETag") ?: ""
                    if (connection.inputStream.use(::installDatabase)) {
                        prefs.edit { putString(KEY_ETAG, newEtag) }
                        Log.d(TAG, "Successfully updated $DATABASE_NAME from GitHub")
                        onUpdated?.invoke()
                    }
                } else if (responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    Log.d(TAG, "$DATABASE_NAME is already up to date with GitHub.")
                } else {
                    Log.d(TAG, "GitHub check returned HTTP $responseCode")
                }
            } catch (e: Exception) {
                Log.d(TAG, "Runtime update check for $DATABASE_NAME skipped/failed: ${e.message}")
            }
        }.start()
    }

    /** Use the same reader ID and legacy name fallback on every history surface. */
    fun resolveTrip(item: TicketHistoryItem): ResolvedStation? {
        val byId = if (item.hasReaderIds()) {
            resolveStation(item.acquirerId, item.operatorId, item.terminalId)
        } else null
        if (byId != null && (byId.lines.isNotEmpty() || !byId.stationName.startsWith("Unknown "))) {
            return byId
        }
        return resolveStationByName(item.stationOrLocation) ?: byId
    }

    /**
     * Resolves operator and station name using exact match or wildcard match (fewest '?' winning).
     */
    fun resolveStation(acquirerId: Int, operatorId: Int, terminalId: Int): ResolvedStation? {
        val db = try {
            readableDatabase
        } catch (e: Exception) {
            Log.e(TAG, "Error opening operator database: ${e.message}")
            return null
        }

        val opHex = String.format(Locale.US, "%02X%04X", acquirerId, operatorId)
        val termHex = String.format(Locale.US, "%06X", terminalId)

        // Query stations with wildcard matching where fewest '?' wildcards win
        val stationQuery = """
            SELECT s.id, s.stop_name, o.name, o.mode, o.timezone,
                   (length(s.reader_id) - length(replace(s.reader_id, '?', ''))) AS wildcard_count
            FROM stations s
            JOIN operators o ON o.id = s.operator_id
            WHERE s.operator_id = ?
              AND ? GLOB s.reader_id
            ORDER BY wildcard_count ASC
            LIMIT 1
        """.trimIndent()

        try {
            val cursor = db.rawQuery(stationQuery, arrayOf(opHex, termHex))
            if (cursor.moveToFirst()) {
                val stationId = cursor.getLong(0)
                val stopName = cursor.getString(1)
                val opName = cursor.getString(2)
                val mode = cursor.getString(3)
                var timezone = "IST"
                try {
                    val tzIdx = cursor.getColumnIndex("timezone")
                    if (tzIdx != -1) {
                        val tz = cursor.getString(tzIdx)
                        if (tz != null && tz.uppercase(Locale.US) == "UTC") {
                            timezone = "UTC"
                        }
                    }
                } catch (_: Exception) {}
                cursor.close()

                val linesList = mutableListOf<TransitLine>()
                if (stationId > 0) {
                    val lineQuery = """
                        SELECT l.name, l.colour
                        FROM station_lines sl
                        JOIN lines l ON l.id = sl.line_id
                        WHERE sl.station_id = ?
                        ORDER BY sl.rowid
                    """.trimIndent()
                    try {
                        val lineCursor = db.rawQuery(lineQuery, arrayOf(stationId.toString()))
                        while (lineCursor.moveToNext()) {
                            val lineName = lineCursor.getString(0)
                            val lineColour = lineCursor.getString(1)
                            linesList.add(TransitLine(lineName, lineColour))
                        }
                        lineCursor.close()
                    } catch (_: Exception) {
                        Log.d(TAG, "Query error resolving lines for station $stationId")
                    }
                }

                val finalStationName = stopName.ifBlank { "Unknown 0x$termHex" }
                val resolved = ResolvedStation(opName, mode, finalStationName, linesList, timezone)
                Log.d(TAG, "resolveStation ($opHex / $termHex) -> Op: $opName, Station: $finalStationName, TZ: $timezone, Lines: ${linesList.map { "${it.name} (#${it.colour})" }}")
                return resolved
            }
            cursor.close()

            // If station not matched, try finding operator name
            val opQuery = "SELECT name, mode, timezone FROM operators WHERE id = ?"
            val opCursor = db.rawQuery(opQuery, arrayOf(opHex))
            if (opCursor.moveToFirst()) {
                val opName = opCursor.getString(0)
                val mode = opCursor.getString(1)
                var timezone = "IST"
                try {
                    val tzIdx = opCursor.getColumnIndex("timezone")
                    if (tzIdx != -1) {
                        val tz = opCursor.getString(tzIdx)
                        if (tz != null && tz.uppercase(Locale.US) == "UTC") {
                            timezone = "UTC"
                        }
                    }
                } catch (_: Exception) {}
                opCursor.close()
                val resolved = ResolvedStation(opName, mode, "Unknown 0x$termHex", emptyList(), timezone)
                Log.d(TAG, "resolveStation ($opHex / $termHex) -> Op only: $opName, TZ: $timezone, Station: Unknown 0x$termHex")
                return resolved
            }
            opCursor.close()
        } catch (_: Exception) {
            Log.d(TAG, "Query error resolving station for $opHex / $termHex")
        }

        return null
    }

    /**
     * Resolves station and line information by station name (fallback for legacy records without terminal IDs).
     */
    fun resolveStationByName(stationName: String): ResolvedStation? {
        val db = try {
            readableDatabase
        } catch (_: Exception) {
            return null
        }

        val cleanName = if (stationName.contains(" - ")) {
            stationName.substringAfter(" - ").trim()
        } else {
            stationName.trim()
        }

        if (cleanName.isBlank() || cleanName.startsWith("Terminal #") || cleanName.startsWith("Unknown #")) return null

        val query = """
            SELECT s.id, s.stop_name, o.name, o.mode, o.timezone
            FROM stations s
            JOIN operators o ON o.id = s.operator_id
            WHERE s.stop_name COLLATE NOCASE = ?
            LIMIT 1
        """.trimIndent()

        try {
            val cursor = db.rawQuery(query, arrayOf(cleanName))
            if (cursor.moveToFirst()) {
                val stationId = cursor.getLong(0)
                val stopName = cursor.getString(1)
                val opName = cursor.getString(2)
                val mode = cursor.getString(3)
                var timezone = "IST"
                try {
                    val tzIdx = cursor.getColumnIndex("timezone")
                    if (tzIdx != -1) {
                        val tz = cursor.getString(tzIdx)
                        if (tz != null && tz.uppercase(Locale.US) == "UTC") {
                            timezone = "UTC"
                        }
                    }
                } catch (_: Exception) {}
                cursor.close()

                val linesList = mutableListOf<TransitLine>()
                if (stationId > 0) {
                    val lineQuery = """
                        SELECT l.name, l.colour
                        FROM station_lines sl
                        JOIN lines l ON l.id = sl.line_id
                        WHERE sl.station_id = ?
                        ORDER BY sl.rowid
                    """.trimIndent()
                    try {
                        val lineCursor = db.rawQuery(lineQuery, arrayOf(stationId.toString()))
                        while (lineCursor.moveToNext()) {
                            val lineName = lineCursor.getString(0)
                            val lineColour = lineCursor.getString(1)
                            linesList.add(TransitLine(lineName, lineColour))
                        }
                        lineCursor.close()
                    } catch (_: Exception) {}
                }
                val resolved = ResolvedStation(opName, mode, stopName, linesList, timezone)
                Log.d(TAG, "resolveStationByName ($cleanName) -> Op: $opName, Station: $stopName, TZ: $timezone, Lines: ${linesList.map { "${it.name} (#${it.colour})" }}")
                return resolved
            }
            cursor.close()
        } catch (_: Exception) {}

        return null
    }

    /**
     * Gets the timezone ('IST' or 'UTC') for a given operator.
     */
    fun getOperatorTimezone(acquirerId: Int, operatorId: Int): String {
        val db = try {
            readableDatabase
        } catch (_: Exception) {
            return "IST"
        }
        val opHex = String.format(Locale.US, "%02X%04X", acquirerId, operatorId)
        val query = "SELECT timezone FROM operators WHERE id = ?"
        try {
            val cursor = db.rawQuery(query, arrayOf(opHex))
            if (cursor.moveToFirst()) {
                val tzIdx = cursor.getColumnIndex("timezone")
                if (tzIdx != -1) {
                    val tz = cursor.getString(tzIdx)
                    cursor.close()
                    if (tz != null && tz.uppercase(Locale.US) == "UTC") {
                        return "UTC"
                    }
                }
            }
            cursor.close()
        } catch (_: Exception) {}
        return "IST"
    }
}
