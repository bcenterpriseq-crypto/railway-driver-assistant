
package com.kenyarailways.driverassistant;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

public class JourneyDatabaseHelper extends SQLiteOpenHelper {

    private static final String DATABASE_NAME =
            "railway_journeys.db";

    // Keep version 1 to preserve the existing database schema.
    private static final int DATABASE_VERSION = 1;

    private static final String TABLE_JOURNEYS = "journeys";
    private static final String TABLE_EVENTS = "station_events";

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
    }

    @Override
    public void onUpgrade(
            SQLiteDatabase db,
            int oldVersion,
            int newVersion) {

        // Do not delete existing journeys.
        // Future database changes must use safe migrations.
    }

    /**
     * Starts a journey only when no active journey exists.
     * If one already exists, returns its ID so it can be resumed.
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
                new String[]{
                        String.valueOf(journeyId)
                }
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
                new String[]{
                        String.valueOf(eventId)
                }
        );

        return updated > 0;
    }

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
                new String[]{
                        String.valueOf(journeyId)
                }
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
