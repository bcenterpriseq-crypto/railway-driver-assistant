
package com.kenyarailways.driverassistant;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.kenyarailways.driverassistant.domain.StationDetector;

public class JourneyDatabaseHelper extends SQLiteOpenHelper {

    private static final String DATABASE_NAME =
            "railway_journeys.db";

    // Version 2 adds persistent detector-state storage.
    private static final int DATABASE_VERSION = 2;

    private static final String TABLE_JOURNEYS = "journeys";
    private static final String TABLE_EVENTS = "station_events";
    private static final String TABLE_DETECTOR_STATE =
            "detector_state";

    public JourneyDatabaseHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {

        db.execSQL(
                "CREATE TABLE journeys (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "train TEXT," +
                "so TEXT," +
                "locomotive TEXT," +
                "origin TEXT," +
                "origin_code TEXT," +
                "destination TEXT," +
                "destination_code TEXT," +
                "direction TEXT," +
                "start_time INTEGER," +
                "end_time INTEGER DEFAULT 0," +
                "status TEXT DEFAULT 'ACTIVE')"
        );

        db.execSQL(
                "CREATE TABLE station_events (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "journey_id INTEGER NOT NULL," +
                "event_type TEXT," +
                "station TEXT," +
                "station_code TEXT," +
                "event_time INTEGER," +
                "departure_time INTEGER DEFAULT 0," +
                "waiting_millis INTEGER DEFAULT 0," +
                "private_reason TEXT," +
                "latitude REAL," +
                "longitude REAL," +
                "FOREIGN KEY(journey_id) REFERENCES journeys(id))"
        );

        db.execSQL(
                "CREATE INDEX event_journey_index " +
                "ON station_events(journey_id)"
        );

        createDetectorStateTable(db);
    }

    private void createDetectorStateTable(SQLiteDatabase db) {

        db.execSQL(
                "CREATE TABLE IF NOT EXISTS detector_state (" +
                "journey_id INTEGER PRIMARY KEY," +
                "destination_index INTEGER," +
                "origin_index INTEGER," +
                "next_station_index INTEGER," +
                "direction INTEGER," +
                "origin_detected INTEGER," +
                "origin_departure_confirmed INTEGER," +
                "route_completed INTEGER," +
                "origin_readings INTEGER," +
                "origin_first_time INTEGER," +
                "inside_station_zone INTEGER," +
                "arrival_confirmed INTEGER," +
                "passage_pending INTEGER," +
                "low_speed_start_time INTEGER," +
                "arrival_time INTEGER," +
                "moving_start_time INTEGER," +
                "last_sample_time INTEGER," +
                "current_station_index INTEGER," +
                "FOREIGN KEY(journey_id) REFERENCES journeys(id) " +
                "ON DELETE CASCADE)"
        );
    }

    @Override
    public void onUpgrade(
            SQLiteDatabase db,
            int oldVersion,
            int newVersion) {

        // Preserve all existing journey and station-event records.
        if (oldVersion < 2) {
            createDetectorStateTable(db);
        }
    }

    // -------------------------------------------------
    // JOURNEY CREATION AND RECOVERY
    // -------------------------------------------------

    /**
     * Creates a journey if none is active.
     * Returns the existing active journey ID if one exists.
     */
    public long startJourney(
            String train,
            String so,
            String locomotive,
            String origin,
            String originCode,
            String destination,
            String destinationCode,
            String direction,
            long startTime) {

        SQLiteDatabase db = getWritableDatabase();

        db.beginTransaction();

        try {

            Cursor cursor = db.rawQuery(
                    "SELECT id FROM journeys " +
                    "WHERE status='ACTIVE' " +
                    "ORDER BY id DESC LIMIT 1",
                    null
            );

            try {

                if (cursor.moveToFirst()) {

                    long existingJourneyId =
                            cursor.getLong(0);

                    db.setTransactionSuccessful();

                    return existingJourneyId;
                }

            } finally {
                cursor.close();
            }

            ContentValues values = new ContentValues();

            values.put("train", train);
            values.put("so", so);
            values.put("locomotive", locomotive);
            values.put("origin", origin);
            values.put("origin_code", originCode);
            values.put("destination", destination);
            values.put("destination_code", destinationCode);
            values.put("direction", direction);
            values.put("start_time", startTime);
            values.put("end_time", 0);
            values.put("status", "ACTIVE");

            long newJourneyId = db.insert(
                    TABLE_JOURNEYS,
                    null,
                    values
            );

            if (newJourneyId > 0) {
                db.setTransactionSuccessful();
            }

            return newJourneyId;

        } finally {
            db.endTransaction();
        }
    }

    /**
     * Returns the ID of the current active journey.
     */
    public long getActiveJourneyId() {

        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id FROM journeys " +
                "WHERE status='ACTIVE' " +
                "ORDER BY id DESC LIMIT 1",
                null
        );

        long id = -1;

        try {
            if (cursor.moveToFirst()) {
                id = cursor.getLong(0);
            }
        } finally {
            cursor.close();
        }

        return id;
    }

    /**
     * Returns the active journey details.
     *
     * Column order:
     * 0 id
     * 1 train
     * 2 so
     * 3 locomotive
     * 4 origin
     * 5 origin_code
     * 6 destination
     * 7 destination_code
     * 8 direction
     * 9 start_time
     * 10 end_time
     * 11 status
     *
     * The caller must close the returned Cursor.
     */
    public Cursor getActiveJourney() {

        return getReadableDatabase().rawQuery(
                "SELECT id, train, so, locomotive, origin, " +
                "origin_code, destination, destination_code, " +
                "direction, start_time, end_time, status " +
                "FROM journeys WHERE status='ACTIVE' " +
                "ORDER BY id DESC LIMIT 1",
                null
        );
    }

    // -------------------------------------------------
    // DETECTOR STATE PERSISTENCE
    // -------------------------------------------------

    /**
     * Saves the complete StationDetector state
     * against an active journey.
     */
    public boolean saveDetectorState(
            long journeyId,
            StationDetector.State state) {

        if (journeyId <= 0 || state == null) {
            return false;
        }

        SQLiteDatabase db = getWritableDatabase();

        ContentValues values = new ContentValues();

        values.put("journey_id", journeyId);

        values.put("destination_index", state.destinationIndex);
        values.put("origin_index", state.originIndex);
        values.put("next_station_index", state.nextStationIndex);
        values.put("direction", state.direction);

        values.put("origin_detected",
                state.originDetected ? 1 : 0);

        values.put("origin_departure_confirmed",
                state.originDepartureConfirmed ? 1 : 0);

        values.put("route_completed",
                state.routeCompleted ? 1 : 0);

        values.put("origin_readings", state.originReadings);
        values.put("origin_first_time", state.originFirstTime);

        values.put("inside_station_zone",
                state.insideStationZone ? 1 : 0);

        values.put("arrival_confirmed",
                state.arrivalConfirmed ? 1 : 0);

        values.put("passage_pending",
                state.passagePending ? 1 : 0);

        values.put("low_speed_start_time",
                state.lowSpeedStartTime);

        values.put("arrival_time", state.arrivalTime);
        values.put("moving_start_time", state.movingStartTime);
        values.put("last_sample_time", state.lastSampleTime);

        values.put("current_station_index",
                state.currentStationIndex);

        long result = db.insertWithOnConflict(
                TABLE_DETECTOR_STATE,
                null,
                values,
                SQLiteDatabase.CONFLICT_REPLACE
        );

        return result != -1;
    }

    /**
     * Retrieves saved detector state for a journey.
     * Returns null when no state has been saved.
     */
    public StationDetector.State getDetectorState(
            long journeyId) {

        if (journeyId <= 0) {
            return null;
        }

        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT destination_index, origin_index, " +
                "next_station_index, direction, " +
                "origin_detected, origin_departure_confirmed, " +
                "route_completed, origin_readings, " +
                "origin_first_time, inside_station_zone, " +
                "arrival_confirmed, passage_pending, " +
                "low_speed_start_time, arrival_time, " +
                "moving_start_time, last_sample_time, " +
                "current_station_index " +
                "FROM detector_state WHERE journey_id=?",
                new String[]{String.valueOf(journeyId)}
        );

        try {

            if (!cursor.moveToFirst()) {
                return null;
            }

            StationDetector.State state =
                    new StationDetector.State();

            state.destinationIndex = cursor.getInt(0);
            state.originIndex = cursor.getInt(1);
            state.nextStationIndex = cursor.getInt(2);
            state.direction = cursor.getInt(3);

            state.originDetected = cursor.getInt(4) == 1;
            state.originDepartureConfirmed =
                    cursor.getInt(5) == 1;

            state.routeCompleted = cursor.getInt(6) == 1;

            state.originReadings = cursor.getInt(7);
            state.originFirstTime = cursor.getLong(8);

            state.insideStationZone = cursor.getInt(9) == 1;
            state.arrivalConfirmed = cursor.getInt(10) == 1;
            state.passagePending = cursor.getInt(11) == 1;

            state.lowSpeedStartTime = cursor.getLong(12);
            state.arrivalTime = cursor.getLong(13);
            state.movingStartTime = cursor.getLong(14);
            state.lastSampleTime = cursor.getLong(15);

            state.currentStationIndex = cursor.getInt(16);

            return state;

        } finally {
            cursor.close();
        }
    }

    /**
     * Removes saved detector state when no longer needed.
     */
    public boolean deleteDetectorState(long journeyId) {

        if (journeyId <= 0) {
            return false;
        }

        int deleted = getWritableDatabase().delete(
                TABLE_DETECTOR_STATE,
                "journey_id=?",
                new String[]{String.valueOf(journeyId)}
        );

        return deleted > 0;
    }

    // -------------------------------------------------
    // STATION EVENTS
    // -------------------------------------------------

    public long addStationEvent(
            long journeyId,
            String eventType,
            String station,
            String stationCode,
            long eventTime,
            double latitude,
            double longitude) {

        if (journeyId <= 0 || eventTime <= 0) {
            return -1;
        }

        ContentValues values = new ContentValues();

        values.put("journey_id", journeyId);
        values.put("event_type", eventType);
        values.put("station", station);
        values.put("station_code", stationCode);
        values.put("event_time", eventTime);
        values.put("latitude", latitude);
        values.put("longitude", longitude);

        return getWritableDatabase().insert(
                TABLE_EVENTS,
                null,
                values
        );
    }

    public boolean recordDeparture(
            long journeyId,
            String stationCode,
            long arrivalTime,
            long departureTime) {

        if (journeyId <= 0 ||
                stationCode == null ||
                stationCode.trim().isEmpty() ||
                arrivalTime <= 0 ||
                departureTime < arrivalTime) {

            return false;
        }

        ContentValues values = new ContentValues();

        values.put("departure_time", departureTime);
        values.put(
                "waiting_millis",
                departureTime - arrivalTime
        );

        int updated = getWritableDatabase().update(
                TABLE_EVENTS,
                values,
                "journey_id=? AND station_code=? " +
                "AND event_type='STOP ARRIVAL' " +
                "AND event_time=? AND departure_time=0",
                new String[]{
                        String.valueOf(journeyId),
                        stationCode,
                        String.valueOf(arrivalTime)
                }
        );

        return updated > 0;
    }

    // -------------------------------------------------
    // PRIVATE STOP REASONS
    // -------------------------------------------------

    public long getLatestUnnotedArrivalId(long journeyId) {

        if (journeyId <= 0) {
            return -1;
        }

        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id FROM station_events " +
                "WHERE journey_id=? " +
                "AND event_type='STOP ARRIVAL' " +
                "AND (private_reason IS NULL OR private_reason='') " +
                "ORDER BY event_time DESC LIMIT 1",
                new String[]{String.valueOf(journeyId)}
        );

        long id = -1;

        try {
            if (cursor.moveToFirst()) {
                id = cursor.getLong(0);
            }
        } finally {
            cursor.close();
        }

        return id;
    }

    public boolean savePrivateReason(
            long eventId,
            String reason) {

        if (eventId <= 0 ||
                reason == null ||
                reason.trim().isEmpty()) {

            return false;
        }

        ContentValues values = new ContentValues();
        values.put("private_reason", reason.trim());

        int updated = getWritableDatabase().update(
                TABLE_EVENTS,
                values,
                "id=?",
                new String[]{String.valueOf(eventId)}
        );

        return updated > 0;
    }

    // -------------------------------------------------
    // JOURNEY COMPLETION
    // -------------------------------------------------

    public boolean finishJourney(
            long journeyId,
            long endTime) {

        if (journeyId <= 0 || endTime <= 0) {
            return false;
        }

        ContentValues values = new ContentValues();

        values.put("end_time", endTime);
        values.put("status", "COMPLETED");

        int updated = getWritableDatabase().update(
                TABLE_JOURNEYS,
                values,
                "id=? AND status='ACTIVE' AND start_time<=?",
                new String[]{
                        String.valueOf(journeyId),
                        String.valueOf(endTime)
                }
        );

        return updated > 0;
    }

    // -------------------------------------------------
    // JOURNEY HISTORY
    // -------------------------------------------------

    public Cursor getJourneyHistory() {

        return getReadableDatabase().rawQuery(
                "SELECT id, train, so, locomotive, origin, " +
                "destination, start_time, end_time, status " +
                "FROM journeys ORDER BY start_time DESC",
                null
        );
    }

    public Cursor getStationEvents(long journeyId) {

        return getReadableDatabase().rawQuery(
                "SELECT id, event_type, station, station_code, " +
                "event_time, departure_time, waiting_millis, " +
                "private_reason, latitude, longitude " +
                "FROM station_events " +
                "WHERE journey_id=? " +
                "ORDER BY event_time ASC, id ASC",
                new String[]{String.valueOf(journeyId)}
        );
    }

    public Cursor getAllStationEvents() {

        return getReadableDatabase().rawQuery(
                "SELECT id, journey_id, event_type, station, " +
                "station_code, event_time, departure_time, " +
                "waiting_millis, private_reason, latitude, longitude " +
                "FROM station_events " +
                "ORDER BY event_time DESC",
                null
        );
    }

    public long getJourneyDuration(
            long startTime,
            long endTime) {

        if (startTime <= 0 || endTime < startTime) {
            return 0;
        }

        return endTime - startTime;
    }
}
