
package com.kenyarailways.driverassistant;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;

import com.kenyarailways.driverassistant.domain.Station;
import com.kenyarailways.driverassistant.domain.StationDetector;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class RouteLocationService extends Service
        implements LocationListener {

    public static final String ACTION_LOCATION =
            "com.kenyarailways.driverassistant.LOCATION";

    public static final String ACTION_EVENT =
            "com.kenyarailways.driverassistant.STATION_EVENT";

    public static final String ACTION_START_JOURNEY =
            "com.kenyarailways.driverassistant.START_JOURNEY";

    public static final String ACTION_SAVE_PRIVATE_REASON =
            "com.kenyarailways.driverassistant.SAVE_PRIVATE_REASON";

    public static final String ACTION_STOP =
            "com.kenyarailways.driverassistant.STOP";

    public static final String EXTRA_TRAIN = "train";
    public static final String EXTRA_SO = "so";
    public static final String EXTRA_LOCOMOTIVE = "locomotive";
    public static final String EXTRA_DESTINATION_INDEX =
            "destination_index";

    public static final String EXTRA_EVENT = "event";
    public static final String EXTRA_STATION = "station";
    public static final String EXTRA_STATION_CODE = "station_code";
    public static final String EXTRA_STATION_INDEX = "station_index";
    public static final String EXTRA_EVENT_TIME = "event_time";
    public static final String EXTRA_ARRIVAL_TIME = "arrival_time";
    public static final String EXTRA_EVENT_ID = "event_id";
    public static final String EXTRA_JOURNEY_ID = "journey_id";

    private static final int NOTIFICATION_ID = 3101;
    private static final String CHANNEL_ID = "driver_tracking";
    private static final String PREFS = "driver_assistant_new";

    private static final long GPS_INTERVAL_MS = 2000L;
    private static final float MAX_ACCURACY_M = 60f;

    private static final String PENDING_PREFIX = "pending_detector_";

    private LocationManager manager;
    private JourneyDatabaseHelper database;
    private StationDetector detector;

    private long journeyId = -1;

    private int destinationIndex = -1;
    private int originIndex = -1;

    private boolean tracking = false;
    private boolean journeyReady = false;

    private final List<Station> route = Arrays.asList(
            new Station("Nakuru", "NRO",
                    -0.2834967, 36.0776333),
            new Station("Menengai", "MNG",
                    -0.2046750, 35.9650750),
            new Station("Visoi", "VSO",
                    -0.1089067, 35.7987583),
            new Station("Sabatia", "SBT",
                    -0.0279683, 35.7445383),
            new Station("Maji Mazuri", "MZR",
                    -0.0118517, 35.6935067),
            new Station("Makutano", "MTN",
                    -0.0618800, 35.6538783),
            new Station("Equator", "EQA",
                    -0.0004050, 35.5696150),
            new Station("Timboroa", "TMB",
                    0.0642633, 35.5419550),
            new Station("Tumeiyo", "TUM",
                    0.2265783, 35.5292983),
            new Station("Kipkabus", "KPB",
                    0.2989817, 35.5006400),
            new Station("Kaptagat", "KPG",
                    0.3714700, 35.4701383),
            new Station("Plateau", "PLT",
                    0.4356383, 35.3656233),
            new Station("Eldoret", "ELD",
                    0.5239033, 35.2723067)
    );

    @Override
    public void onCreate() {
        super.onCreate();

        manager = (LocationManager)
                getSystemService(LOCATION_SERVICE);

        database = new JourneyDatabaseHelper(this);

        detector = new StationDetector(route);

        createChannel();
    }

    @Override
    public int onStartCommand(
            Intent intent,
            int flags,
            int startId) {

        if (intent != null &&
                ACTION_STOP.equals(intent.getAction())) {

            stopSelf();
            return START_NOT_STICKY;
        }

        startForegroundTrackingNotification();

        SharedPreferences prefs =
                getSharedPreferences(PREFS, MODE_PRIVATE);

        if (intent != null &&
                intent.hasExtra(EXTRA_DESTINATION_INDEX)) {

            int selectedDestination =
                    intent.getIntExtra(
                            EXTRA_DESTINATION_INDEX,
                            -1
                    );

            if (selectedDestination >= 0 &&
                    selectedDestination < route.size()) {

                prefs.edit()
                        .putInt(
                                "destination_index",
                                selectedDestination
                        )
                        .apply();

                destinationIndex = selectedDestination;
            }
        }

        // Recover an active database journey first.
        restoreActiveJourney();

        // If no active journey exists, recover pending
        // station detection from local preferences.
        if (!journeyReady && journeyId <= 0) {

            boolean restoredPending =
                    restorePendingDetectorState();

            int savedDestination =
                    prefs.getInt("destination_index", -1);

            if (savedDestination >= 0 &&
                    savedDestination < route.size()) {

                destinationIndex = savedDestination;

                if (detector.getDestinationIndex()
                        != savedDestination) {

                    detector.setDestination(savedDestination);
                    savePendingDetectorState();
                }

            } else if (!restoredPending) {

                updateNotification(
                        "Select destination in the app"
                );
            }

            if (restoredPending &&
                    detector.saveState().originDetected) {

                Station origin =
                        route.get(detector.getOriginIndex());

                sendEvent(
                        "ORIGIN_DETECTED",
                        origin,
                        detector.getOriginIndex(),
                        System.currentTimeMillis(),
                        0,
                        -1
                );
            }
        }

        if (intent != null &&
                ACTION_START_JOURNEY.equals(intent.getAction())) {

            startJourneyFromIntent(intent);
        }

        if (intent != null &&
                ACTION_SAVE_PRIVATE_REASON.equals(
                        intent.getAction())) {

            savePrivateReasonFromIntent(intent);
        }

        startGpsTracking();

        return START_STICKY;
    }

    // -------------------------------------------------
    // DESTINATION
    // -------------------------------------------------

    private void configureDestination(int index) {

        if (index < 0 || index >= route.size()) {
            return;
        }

        if (journeyReady) {
            return;
        }

        destinationIndex = index;

        if (detector == null) {
            detector = new StationDetector(route);
        }

        if (detector.getDestinationIndex() != index) {
            detector.setDestination(index);
        }

        getSharedPreferences(PREFS, MODE_PRIVATE)
                .edit()
                .putInt("destination_index", index)
                .apply();

        savePendingDetectorState();
    }

    private int findStationIndex(String code) {

        if (code == null) {
            return -1;
        }

        for (int i = 0; i < route.size(); i++) {

            if (route.get(i).getCode()
                    .equalsIgnoreCase(code)) {
                return i;
            }
        }

        return -1;
    }

    // -------------------------------------------------
    // PENDING DETECTOR STATE
    // -------------------------------------------------

    /*
     * This state is saved before a journey exists.
     * It prevents losing origin detection when the app
     * closes before the driver enters journey details.
     */

    private void savePendingDetectorState() {

        if (detector == null || journeyReady) {
            return;
        }

        StationDetector.State s = detector.saveState();

        SharedPreferences.Editor e =
                getSharedPreferences(PREFS, MODE_PRIVATE)
                        .edit();

        e.putInt(PENDING_PREFIX + "destination", s.destinationIndex);
        e.putInt(PENDING_PREFIX + "origin", s.originIndex);
        e.putInt(PENDING_PREFIX + "next", s.nextStationIndex);
        e.putInt(PENDING_PREFIX + "direction", s.direction);

        e.putBoolean(PENDING_PREFIX + "origin_detected",
                s.originDetected);

        e.putBoolean(PENDING_PREFIX + "origin_departed",
                s.originDepartureConfirmed);

        e.putBoolean(PENDING_PREFIX + "completed",
                s.routeCompleted);

        e.putInt(PENDING_PREFIX + "origin_readings",
                s.originReadings);

        e.putLong(PENDING_PREFIX + "origin_first",
                s.originFirstTime);

        e.putBoolean(PENDING_PREFIX + "inside_zone",
                s.insideStationZone);

        e.putBoolean(PENDING_PREFIX + "arrival_confirmed",
                s.arrivalConfirmed);

        e.putBoolean(PENDING_PREFIX + "passage_pending",
                s.passagePending);

        e.putLong(PENDING_PREFIX + "low_speed",
                s.lowSpeedStartTime);

        e.putLong(PENDING_PREFIX + "arrival_time",
                s.arrivalTime);

        e.putLong(PENDING_PREFIX + "moving",
                s.movingStartTime);

        e.putLong(PENDING_PREFIX + "last_sample",
                s.lastSampleTime);

        e.putInt(PENDING_PREFIX + "current_station",
                s.currentStationIndex);

        e.putBoolean(PENDING_PREFIX + "valid", true);

        e.apply();
    }

    private boolean restorePendingDetectorState() {

        SharedPreferences p =
                getSharedPreferences(PREFS, MODE_PRIVATE);

        if (!p.getBoolean(PENDING_PREFIX + "valid", false)) {
            return false;
        }

        StationDetector.State s =
                new StationDetector.State();

        s.destinationIndex =
                p.getInt(PENDING_PREFIX + "destination", -1);

        s.originIndex =
                p.getInt(PENDING_PREFIX + "origin", -1);

        s.nextStationIndex =
                p.getInt(PENDING_PREFIX + "next", -1);

        s.direction =
                p.getInt(PENDING_PREFIX + "direction", 0);

        s.originDetected =
                p.getBoolean(PENDING_PREFIX + "origin_detected", false);

        s.originDepartureConfirmed =
                p.getBoolean(PENDING_PREFIX + "origin_departed", false);

        s.routeCompleted =
                p.getBoolean(PENDING_PREFIX + "completed", false);

        s.originReadings =
                p.getInt(PENDING_PREFIX + "origin_readings", 0);

        s.originFirstTime =
                p.getLong(PENDING_PREFIX + "origin_first", 0);

        s.insideStationZone =
                p.getBoolean(PENDING_PREFIX + "inside_zone", false);

        s.arrivalConfirmed =
                p.getBoolean(PENDING_PREFIX + "arrival_confirmed", false);

        s.passagePending =
                p.getBoolean(PENDING_PREFIX + "passage_pending", false);

        s.lowSpeedStartTime =
                p.getLong(PENDING_PREFIX + "low_speed", 0);

        s.arrivalTime =
                p.getLong(PENDING_PREFIX + "arrival_time", 0);

        s.movingStartTime =
                p.getLong(PENDING_PREFIX + "moving", 0);

        s.lastSampleTime =
                p.getLong(PENDING_PREFIX + "last_sample", 0);

        s.currentStationIndex =
                p.getInt(PENDING_PREFIX + "current_station", -1);

        if (detector == null) {
            detector = new StationDetector(route);
        }

        if (!detector.restoreState(s)) {
            clearPendingDetectorState();
            return false;
        }

        destinationIndex = s.destinationIndex;
        originIndex = s.originIndex;

        return true;
    }

    private void clearPendingDetectorState() {

        SharedPreferences.Editor e =
                getSharedPreferences(PREFS, MODE_PRIVATE)
                        .edit();

        e.remove(PENDING_PREFIX + "valid");
        e.remove(PENDING_PREFIX + "destination");
        e.remove(PENDING_PREFIX + "origin");
        e.remove(PENDING_PREFIX + "next");
        e.remove(PENDING_PREFIX + "direction");
        e.remove(PENDING_PREFIX + "origin_detected");
        e.remove(PENDING_PREFIX + "origin_departed");
        e.remove(PENDING_PREFIX + "completed");
        e.remove(PENDING_PREFIX + "origin_readings");
        e.remove(PENDING_PREFIX + "origin_first");
        e.remove(PENDING_PREFIX + "inside_zone");
        e.remove(PENDING_PREFIX + "arrival_confirmed");
        e.remove(PENDING_PREFIX + "passage_pending");
        e.remove(PENDING_PREFIX + "low_speed");
        e.remove(PENDING_PREFIX + "arrival_time");
        e.remove(PENDING_PREFIX + "moving");
        e.remove(PENDING_PREFIX + "last_sample");
        e.remove(PENDING_PREFIX + "current_station");

        e.apply();
    }

    // -------------------------------------------------
    // ACTIVE JOURNEY RECOVERY
    // -------------------------------------------------

    private void restoreActiveJourney() {

        if (database == null) {
            return;
        }

        Cursor cursor = database.getActiveJourney();

        try {

            if (!cursor.moveToFirst()) {

                journeyId = -1;
                journeyReady = false;
                return;
            }

            journeyId = cursor.getLong(0);

            String originCode = cursor.getString(5);
            String destinationCode = cursor.getString(7);

            originIndex = findStationIndex(originCode);
            destinationIndex = findStationIndex(destinationCode);

            if (originIndex < 0 ||
                    destinationIndex < 0 ||
                    originIndex == destinationIndex) {

                journeyReady = false;

                updateNotification(
                        "Active journey has invalid route details"
                );

                return;
            }

            if (detector == null) {
                detector = new StationDetector(route);
            }

            StationDetector.State savedState =
                    database.getDetectorState(journeyId);

            if (savedState != null &&
                    detector.restoreState(savedState)) {

                journeyReady = true;

                destinationIndex =
                        detector.getDestinationIndex();

                originIndex =
                        detector.getOriginIndex();

                clearPendingDetectorState();

                updateNotification(
                        "Active journey restored - GPS recording"
                );

                return;
            }

            /*
             * If detector state is missing, reconstruct the
             * last known route position from saved station events.
             */
            if (reconstructDetectorStateFromHistory()) {

                journeyReady = true;

                database.saveDetectorState(
                        journeyId,
                        detector.saveState()
                );

                clearPendingDetectorState();

                updateNotification(
                        "Journey recovered from saved station history"
                );

                return;
            }

            journeyReady = false;

            updateNotification(
                    "Active journey found; recovery needs attention"
            );

        } finally {
            cursor.close();
        }
    }

    private boolean reconstructDetectorStateFromHistory() {

        Cursor events = null;

        try {

            events = database.getStationEvents(journeyId);

            if (events == null) {
                return false;
            }

            StationDetector.State s =
                    new StationDetector.State();

            s.destinationIndex = destinationIndex;
            s.originIndex = originIndex;
            s.direction = destinationIndex > originIndex ? 1 : -1;

            s.originDetected = true;

            boolean hasEvent = false;

            long latestTime = -1;

            String latestType = null;
            int latestStationIndex = -1;
            long latestArrivalTime = 0;
            long latestDepartureTime = 0;

            while (events.moveToNext()) {

                String type = events.getString(1);
                String code = events.getString(3);
                long eventTime = events.getLong(4);
                long departureTime = events.getLong(5);

                int stationIndex = findStationIndex(code);

                if (stationIndex < 0) {
                    continue;
                }

                if (eventTime >= latestTime) {

                    latestTime = eventTime;
                    latestType = type;
                    latestStationIndex = stationIndex;
                    latestArrivalTime = eventTime;
                    latestDepartureTime = departureTime;

                    hasEvent = true;
                }
            }

            if (!hasEvent) {
                return false;
            }

            if ("STARTING STATION".equals(latestType)) {

                s.originDepartureConfirmed = false;
                s.nextStationIndex = originIndex;

            } else if ("ORIGIN DEPARTURE".equals(latestType)) {

                s.originDepartureConfirmed = true;
                s.nextStationIndex =
                        originIndex + s.direction;

            } else if ("STOP ARRIVAL".equals(latestType)) {

                s.originDepartureConfirmed = true;

                if (latestDepartureTime > 0) {

                    s.nextStationIndex =
                            latestStationIndex + s.direction;

                } else {

                    s.nextStationIndex = latestStationIndex;
                    s.insideStationZone = true;
                    s.arrivalConfirmed = true;
                    s.arrivalTime = latestArrivalTime;
                    s.currentStationIndex = latestStationIndex;
                }

            } else if ("PASSAGE".equals(latestType)) {

                s.originDepartureConfirmed = true;

                s.nextStationIndex =
                        latestStationIndex + s.direction;

            } else {

                return false;
            }

            if (s.nextStationIndex < 0 ||
                    s.nextStationIndex >= route.size()) {

                return false;
            }

            if (!detector.restoreState(s)) {
                return false;
            }

            return true;

        } catch (Exception e) {

            return false;

        } finally {

            if (events != null) {
                events.close();
            }
        }
    }

    // -------------------------------------------------
    // START JOURNEY
    // -------------------------------------------------

    private void startJourneyFromIntent(Intent intent) {

        if (detector == null) {
            detector = new StationDetector(route);
        }

        StationDetector.State state = detector.saveState();

        if (!state.originDetected) {

            sendEvent(
                    "JOURNEY_START_FAILED",
                    null,
                    -1,
                    System.currentTimeMillis(),
                    0,
                    -1
            );

            return;
        }

        String train = cleanValue(
                intent.getStringExtra(EXTRA_TRAIN)
        );

        String so = cleanValue(
                intent.getStringExtra(EXTRA_SO)
        );

        String locomotive = cleanValue(
                intent.getStringExtra(EXTRA_LOCOMOTIVE)
        );

        if (train.isEmpty() ||
                so.isEmpty() ||
                locomotive.isEmpty()) {

            sendEvent(
                    "JOURNEY_DETAILS_REQUIRED",
                    null,
                    -1,
                    System.currentTimeMillis(),
                    0,
                    -1
            );

            return;
        }

        originIndex = detector.getOriginIndex();
        destinationIndex = detector.getDestinationIndex();

        if (originIndex < 0 ||
                destinationIndex < 0 ||
                originIndex == destinationIndex) {
            return;
        }

        Station origin = route.get(originIndex);
        Station destination = route.get(destinationIndex);

        String direction =
                origin.getCode() + " → " + destination.getCode();

        long existingId = database.getActiveJourneyId();

        if (existingId > 0) {

            Cursor active = database.getActiveJourney();

            try {

                if (!active.moveToFirst()) {
                    return;
                }

                String savedTrain = cleanValue(active.getString(1));
                String savedSo = cleanValue(active.getString(2));
                String savedLoco = cleanValue(active.getString(3));

                boolean sameJourney =
                        savedTrain.equalsIgnoreCase(train) &&
                        savedSo.equalsIgnoreCase(so) &&
                        savedLoco.equalsIgnoreCase(locomotive) &&
                        origin.getCode().equalsIgnoreCase(
                                active.getString(5)) &&
                        destination.getCode().equalsIgnoreCase(
                                active.getString(7));

                if (!sameJourney) {

                    sendEvent(
                            "JOURNEY_START_FAILED",
                            null,
                            -1,
                            System.currentTimeMillis(),
                            0,
                            existingId
                    );

                    updateNotification(
                            "Another journey is already active"
                    );

                    return;
                }

                journeyId = existingId;

            } finally {
                active.close();
            }

        } else {

            journeyId = database.startJourney(
                    train,
                    so,
                    locomotive,
                    origin.getName(),
                    origin.getCode(),
                    destination.getName(),
                    destination.getCode(),
                    direction,
                    System.currentTimeMillis()
            );
        }

        if (journeyId <= 0) {
            journeyReady = false;
            return;
        }

        journeyReady = true;

        if (existingId <= 0) {

            long eventId = database.addStationEvent(
                    journeyId,
                    "STARTING STATION",
                    origin.getName(),
                    origin.getCode(),
                    System.currentTimeMillis(),
                    0,
                    0
            );

            if (eventId <= 0) {
                journeyReady = false;
                return;
            }
        }

        database.saveDetectorState(
                journeyId,
                detector.saveState()
        );

        clearPendingDetectorState();

        sendEvent(
                "JOURNEY_STARTED",
                origin,
                originIndex,
                System.currentTimeMillis(),
                0,
                journeyId
        );

        updateNotification(
                "Recording journey " + train + " - " + locomotive
        );
    }

    private String cleanValue(String value) {

        return value == null ? "" : value.trim();
    }

    // -------------------------------------------------
    // FOREGROUND GPS SERVICE
    // -------------------------------------------------

    private void startForegroundTrackingNotification() {

        Notification n =
                notification("Starting GPS tracking");

        if (Build.VERSION.SDK_INT >= 29) {

            startForeground(
                    NOTIFICATION_ID,
                    n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            );

        } else {

            startForeground(NOTIFICATION_ID, n);
        }
    }

    private void startGpsTracking() {

        if (manager == null) {
            updateNotification("Location service unavailable");
            return;
        }

        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {

            tracking = false;

            updateNotification(
                    "Precise location permission required"
            );

            return;
        }

        try {

            if (!manager.isProviderEnabled(
                    LocationManager.GPS_PROVIDER)) {

                tracking = false;
                updateNotification("GPS is switched off");
                return;
            }

            manager.removeUpdates(this);

            manager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    GPS_INTERVAL_MS,
                    0f,
                    this,
                    Looper.getMainLooper()
            );

            tracking = true;

            updateNotification(
                    journeyReady
                            ? "Journey recording active"
                            : "GPS active - waiting for starting station"
            );

        } catch (SecurityException e) {

            tracking = false;
            updateNotification("GPS permission unavailable");

        } catch (Exception e) {

            tracking = false;
            updateNotification("Unable to start GPS tracking");
        }
    }

    // -------------------------------------------------
    // LOCATION PROCESSING
    // -------------------------------------------------

    @Override
    public void onLocationChanged(Location location) {

        if (location == null || !tracking) {
            return;
        }

        float accuracy = location.hasAccuracy()
                ? location.getAccuracy()
                : 9999f;

        float speed = location.hasSpeed()
                ? location.getSpeed() * 3.6f
                : -1f;

        long time = location.getTime();

        Intent locationIntent = new Intent(ACTION_LOCATION);

        locationIntent.setPackage(getPackageName());

        locationIntent.putExtra("lat", location.getLatitude());
        locationIntent.putExtra("lon", location.getLongitude());
        locationIntent.putExtra("accuracy", accuracy);
        locationIntent.putExtra("speed", speed);
        locationIntent.putExtra("time", time);

        sendBroadcast(locationIntent);

        if (accuracy <= 0 ||
                accuracy > MAX_ACCURACY_M ||
                speed < 0 ||
                speed > 180 ||
                time <= 0) {

            updateNotification(
                    "Waiting for accurate GPS and speed readings"
            );

            return;
        }

        if (detector == null) {
            detector = new StationDetector(route);
        }

        if (detector.getDestinationIndex() < 0) {

            SharedPreferences prefs =
                    getSharedPreferences(PREFS, MODE_PRIVATE);

            int savedDestination =
                    prefs.getInt("destination_index", -1);

            if (savedDestination < 0 ||
                    savedDestination >= route.size()) {

                updateNotification(
                        "Select destination in the app"
                );

                return;
            }

            configureDestination(savedDestination);
        }

        StationDetector.Result result =
                detector.process(
                        location.getLatitude(),
                        location.getLongitude(),
                        speed,
                        time
                );

        processDetectorResult(result, location, time);

        /*
         * Persist every valid detector reading.
         * Active journeys use the database.
         * Pre-journey detection uses local preferences.
         */
        if (journeyReady && journeyId > 0) {

            database.saveDetectorState(
                    journeyId,
                    detector.saveState()
            );

        } else {

            savePendingDetectorState();
        }

        updateNotification(
                String.format(
                        Locale.getDefault(),
                        "GPS %.0f m | %.1f km/h",
                        accuracy,
                        speed
                )
        );
    }

    // -------------------------------------------------
    // DETECTOR EVENTS
    // -------------------------------------------------

    private void processDetectorResult(
            StationDetector.Result result,
            Location location,
            long time
    ) {

        if (result == null) {
            return;
        }

        Station station = result.station;

        switch (result.event) {

            case ORIGIN_DETECTED:

                originIndex = result.stationIndex;

                // Save immediately, before asking for details.
                savePendingDetectorState();

                sendEvent(
                        "ORIGIN_DETECTED",
                        station,
                        result.stationIndex,
                        time,
                        0,
                        -1
                );

                break;

            case STOP_CONFIRMED:

                recordArrival(result, location);

                break;

            case PASSAGE:

                recordPassage(result, location, time);

                break;

            case DEPARTURE_CONFIRMED:

                recordDeparture(result, location, time);

                break;

            default:
                break;
        }
    }

    // -------------------------------------------------
    // ARRIVAL
    // -------------------------------------------------

    private void recordArrival(
            StationDetector.Result result,
            Location location
    ) {

        if (!journeyReady || journeyId <= 0) {
            return;
        }

        Station station = result.station;

        if (station == null || result.arrivalTime <= 0) {
            return;
        }

        long eventId = findExistingEvent(
                "STOP ARRIVAL",
                station.getCode(),
                result.arrivalTime
        );

        if (eventId <= 0) {

            eventId = database.addStationEvent(
                    journeyId,
                    "STOP ARRIVAL",
                    station.getName(),
                    station.getCode(),
                    result.arrivalTime,
                    location.getLatitude(),
                    location.getLongitude()
            );
        }

        if (eventId <= 0) {
            updateNotification("Could not save station arrival");
            return;
        }

        database.saveDetectorState(
                journeyId,
                detector.saveState()
        );

        sendEvent(
                "STOP_CONFIRMED",
                station,
                result.stationIndex,
                result.arrivalTime,
                result.arrivalTime,
                journeyId
        );

        if (result.stationIndex == destinationIndex) {

            database.finishJourney(
                    journeyId,
                    result.arrivalTime
            );

            long completedId = journeyId;

            journeyReady = false;

            database.deleteDetectorState(completedId);

            sendEvent(
                    "JOURNEY_COMPLETED",
                    station,
                    result.stationIndex,
                    result.arrivalTime,
                    result.arrivalTime,
                    completedId
            );

            journeyId = -1;

            /*
             * Prepare the detector for a future journey.
             * The selected destination is retained.
             */
            detector.resetDetection();

            savePendingDetectorState();

            originIndex = -1;
        }
    }

    // -------------------------------------------------
    // PASSAGE
    // -------------------------------------------------

    private void recordPassage(
            StationDetector.Result result,
            Location location,
            long time
    ) {

        if (!journeyReady || journeyId <= 0) {
            return;
        }

        Station station = result.station;

        if (station == null) {
            return;
        }

        /*
         * Prevent duplicate passage records even when GPS
         * timestamps differ slightly.
         */
        if (!hasRecentEvent(
                "PASSAGE",
                station.getCode(),
                time,
                120000L)) {

            long eventId = database.addStationEvent(
                    journeyId,
                    "PASSAGE",
                    station.getName(),
                    station.getCode(),
                    time,
                    location.getLatitude(),
                    location.getLongitude()
            );

            if (eventId <= 0) {
                return;
            }
        }

        sendEvent(
                "PASSAGE",
                station,
                result.stationIndex,
                time,
                0,
                journeyId
        );
    }

    // -------------------------------------------------
    // DEPARTURE
    // -------------------------------------------------

    private void recordDeparture(
            StationDetector.Result result,
            Location location,
            long time
    ) {

        if (!journeyReady || journeyId <= 0) {
            return;
        }

        Station station = result.station;

        if (station == null) {
            return;
        }

        if (result.stationIndex == originIndex) {

            if (!hasRecentEvent(
                    "ORIGIN DEPARTURE",
                    station.getCode(),
                    time,
                    120000L)) {

                database.addStationEvent(
                        journeyId,
                        "ORIGIN DEPARTURE",
                        station.getName(),
                        station.getCode(),
                        time,
                        location.getLatitude(),
                        location.getLongitude()
                );
            }

        } else if (result.arrivalTime > 0) {

            database.recordDeparture(
                    journeyId,
                    station.getCode(),
                    result.arrivalTime,
                    time
            );
        }

        database.saveDetectorState(
                journeyId,
                detector.saveState()
        );

        sendEvent(
                "DEPARTURE_CONFIRMED",
                station,
                result.stationIndex,
                time,
                result.arrivalTime,
                journeyId
        );
    }

    // -------------------------------------------------
    // DUPLICATE CHECKS
    // -------------------------------------------------

    private long findExistingEvent(
            String eventType,
            String stationCode,
            long eventTime
    ) {

        if (journeyId <= 0) {
            return -1;
        }

        Cursor cursor = null;

        try {

            cursor = database.getReadableDatabase().rawQuery(
                    "SELECT id FROM station_events " +
                    "WHERE journey_id=? " +
                    "AND event_type=? " +
                    "AND station_code=? " +
                    "AND event_time=? LIMIT 1",
                    new String[]{
                            String.valueOf(journeyId),
                            eventType,
                            stationCode,
                            String.valueOf(eventTime)
                    }
            );

            if (cursor.moveToFirst()) {
                return cursor.getLong(0);
            }

        } catch (Exception ignored) {

            return -1;

        } finally {

            if (cursor != null) {
                cursor.close();
            }
        }

        return -1;
    }

    private boolean hasRecentEvent(
            String eventType,
            String stationCode,
            long eventTime,
            long windowMs
    ) {

        if (journeyId <= 0) {
            return false;
        }

        Cursor cursor = null;

        try {

            cursor = database.getReadableDatabase().rawQuery(
                    "SELECT id FROM station_events " +
                    "WHERE journey_id=? " +
                    "AND event_type=? " +
                    "AND station_code=? " +
                    "AND ABS(event_time-?)<=? LIMIT 1",
                    new String[]{
                            String.valueOf(journeyId),
                            eventType,
                            stationCode,
                            String.valueOf(eventTime),
                            String.valueOf(windowMs)
                    }
            );

            return cursor.moveToFirst();

        } catch (Exception ignored) {

            return false;

        } finally {

            if (cursor != null) {
                cursor.close();
            }
        }
    }

    // -------------------------------------------------
    // PRIVATE STOP REASON
    // -------------------------------------------------

    private void savePrivateReasonFromIntent(Intent intent) {

        long eventId =
                intent.getLongExtra(EXTRA_EVENT_ID, -1);

        String reason =
                intent.getStringExtra("reason");

        if (eventId <= 0 ||
                reason == null ||
                reason.trim().isEmpty()) {
            return;
        }

        boolean saved =
                database.savePrivateReason(eventId, reason);

        sendEvent(
                saved
                        ? "PRIVATE_REASON_SAVED"
                        : "PRIVATE_REASON_SAVE_FAILED",
                null,
                -1,
                System.currentTimeMillis(),
                0,
                journeyId
        );
    }

    // -------------------------------------------------
    // EVENT BROADCAST
    // -------------------------------------------------

    private void sendEvent(
            String event,
            Station station,
            int stationIndex,
            long eventTime,
            long arrivalTime,
            long id
    ) {

        Intent intent = new Intent(ACTION_EVENT);

        intent.setPackage(getPackageName());

        intent.putExtra(EXTRA_EVENT, event);
        intent.putExtra(EXTRA_STATION_INDEX, stationIndex);
        intent.putExtra(EXTRA_EVENT_TIME, eventTime);
        intent.putExtra(EXTRA_ARRIVAL_TIME, arrivalTime);
        intent.putExtra(EXTRA_JOURNEY_ID, id);

        if (station != null) {

            intent.putExtra(
                    EXTRA_STATION,
                    station.getName()
            );

            intent.putExtra(
                    EXTRA_STATION_CODE,
                    station.getCode()
            );
        }

        if ("STOP_CONFIRMED".equals(event)) {

            long eventId = findExistingEvent(
                    "STOP ARRIVAL",
                    station == null ? "" : station.getCode(),
                    arrivalTime
            );

            intent.putExtra(EXTRA_EVENT_ID, eventId);
        }

        sendBroadcast(intent);
    }

    // -------------------------------------------------
    // LOCATION PROVIDER EVENTS
    // -------------------------------------------------

    @Override
    public void onProviderDisabled(String provider) {

        if (LocationManager.GPS_PROVIDER.equals(provider)) {

            tracking = false;
            updateNotification("GPS switched off");
        }
    }

    @Override
    public void onProviderEnabled(String provider) {

        if (LocationManager.GPS_PROVIDER.equals(provider)) {
            startGpsTracking();
        }
    }

    @Override
    public void onStatusChanged(
            String provider,
            int status,
            Bundle extras) {
    }

    // -------------------------------------------------
    // NOTIFICATIONS
    // -------------------------------------------------

    private void createChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            NotificationChannel channel =
                    new NotificationChannel(
                            CHANNEL_ID,
                            "Railway location tracking",
                            NotificationManager.IMPORTANCE_LOW
                    );

            channel.setDescription(
                    "GPS tracking and offline journey recording"
            );

            NotificationManager nm =
                    (NotificationManager)
                            getSystemService(NOTIFICATION_SERVICE);

            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
    }

    private Notification notification(String message) {

        Intent stopIntent =
                new Intent(this, RouteLocationService.class);

        stopIntent.setAction(ACTION_STOP);

        PendingIntent stopPendingIntent =
                PendingIntent.getService(
                        this,
                        1,
                        stopIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT |
                                PendingIntent.FLAG_IMMUTABLE
                );

        Notification.Builder builder;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            builder = new Notification.Builder(this, CHANNEL_ID);

        } else {

            builder = new Notification.Builder(this);
        }

        return builder
                .setContentTitle("Railway Driver Assistant")
                .setContentText(message)
                .setSmallIcon(
                        android.R.drawable.ic_menu_mylocation
                )
                .setOngoing(true)
                .addAction(
                        android.R.drawable.ic_media_pause,
                        "Stop",
                        stopPendingIntent
                )
                .build();
    }

    private void updateNotification(String message) {

        NotificationManager nm =
                (NotificationManager)
                        getSystemService(NOTIFICATION_SERVICE);

        if (nm != null) {
            nm.notify(
                    NOTIFICATION_ID,
                    notification(message)
            );
        }
    }

    // -------------------------------------------------
    // SHUTDOWN
    // -------------------------------------------------

    @Override
    public void onDestroy() {

        tracking = false;

        if (manager != null) {
            manager.removeUpdates(this);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }

        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
