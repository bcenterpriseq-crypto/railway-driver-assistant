package com.kenyarailways.driverassistant;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_LOCATION = 44;

    private static final float ARRIVAL_RADIUS_M = 300f;
    private static final float EXIT_RADIUS_M = 400f;
    private static final float ORIGIN_RADIUS_M = 500f;
    private static final float MAX_ACCURACY_M = 60f;
    private static final float MAX_GPS_SPEED_KMH = 180f;

    private static final long STOP_CONFIRM_MS = 30000L;
    private static final long DEPARTURE_CONFIRM_MS = 10000L;

    private static final String PREFS = "driver_assistant_v4";

    private static final String TRANSLOGIC_URL =
        "http://197.248.185.37/Translogic2/translogicII/vRelPainelGrafico.asp?IDUP=RVR&CODUP=RVR&CODCLASSETREM=&IDUPDEST=0&CODUPDEST=&IDIOMA=en-US";

    private final Station[] route = {
        new Station("Nakuru", "NRO", -0.2834967, 36.0776333),
        new Station("Menengai", "MNG", -0.2046750, 35.9650750),
        new Station("Visoi", "VSO", -0.1089067, 35.7987583),
        new Station("Sabatia", "SBT", -0.0279683, 35.7445383),
        new Station("Maji Mazuri", "MZR", -0.0118517, 35.6935067),
        new Station("Makutano", "MTN", -0.0618800, 35.6538783),
        new Station("Equator", "EQA", -0.0004050, 35.5696150),
        new Station("Timboroa", "TMB", 0.0642633, 35.5419550),
        new Station("Tumeiyo", "TUM", 0.2265783, 35.5292983),
        new Station("Kipkabus", "KPB", 0.2989817, 35.5006400),
        new Station("Kaptagat", "KPG", 0.3714700, 35.4701383),
        new Station("Plateau", "PLT", 0.4356383, 35.3656233),
        new Station("Eldoret", "ELD", 0.5239033, 35.2723067)
    };

    private SharedPreferences prefs;
    private RationTracker ration;

    // SQLite database
    private JourneyDatabaseHelper database;
    private long activeJourneyId = -1;

    private TextView locoView, trainView, directionView, speedView;
    private TextView restrictionView, nextView, distanceView;
    private TextView averageView, dutyView, statusView, gpsView;

    private boolean tracking = false;
    private boolean receiverRegistered = false;
    private boolean reverse = false;

    private int originIndex = -1;
    private int destinationIndex = -1;

    private Station[] active;
    private int nextIndex = 1;

    private String locoNo = "";
    private String trainNo = "";
    private String soNo = "";
    private String trainLength = "";
    private String speedRestriction = "Not entered";

    private Location previousLocation;
    private double movingDistanceKm = 0;
    private double movingSeconds = 0;
    private long dutyStart = 0;

    private int originCandidateIndex = -1;
    private int originCandidateCount = 0;

    private int candidateIndex = -1;
    private long candidateEntryTime = 0;
    private long lowSpeedStart = 0;
    private long movingStart = 0;
    private float closestDistanceM = Float.MAX_VALUE;
    private boolean stoppedAtCandidate = false;
    private long stationArrivalTime = 0;
    private long pendingArrivalEventId = -1;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable clockRunnable = new Runnable() {
        @Override
        public void run() {
            updateDutyClock();
            handler.postDelayed(this, 1000);
        }
    };

    private static class Station {
        final String name;
        final String code;
        final double lat;
        final double lon;

        Station(String name, String code, double lat, double lon) {
            this.name = name;
            this.code = code;
            this.lat = lat;
            this.lon = lon;
        }
    }

    private interface TextResult {
        void onResult(String value);
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        ration = new RationTracker(prefs);

        // Open the local SQLite database and recover any active journey.
        database = new JourneyDatabaseHelper(this);
        activeJourneyId = database.getActiveJourneyId();

        loadSavedDetails();
        loadRoute();
        restorePendingStation();

        buildDashboard();

        tracking = prefs.getBoolean("tracking", false);

        statusView.setText(
            tracking ? "STATUS: TRACKING SAVED — CHECK GPS SERVICE"
                     : "STATUS: NOT TRACKING"
        );

        IntentFilter filter =
            new IntentFilter(RouteLocationService.ACTION_LOCATION);

        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(
                receiver,
                filter,
                Context.RECEIVER_NOT_EXPORTED
            );
        } else {
            registerReceiver(receiver, filter);
        }

        receiverRegistered = true;

        handler.post(clockRunnable);

        if (trainNo.isEmpty() || locoNo.isEmpty() || soNo.isEmpty()
                || destinationIndex < 0) {
            handler.postDelayed(this::startSetup, 500);
        }

        refreshDashboard();
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (RouteLocationService.ACTION_LOCATION.equals(intent.getAction())) {
                onGps(intent);
            }
        }
    };

    private void loadSavedDetails() {
        trainNo = prefs.getString("train_number", "");
        soNo = prefs.getString("so_number", "");
        locoNo = prefs.getString("loco", "");
        trainLength = prefs.getString("length", "");

        speedRestriction =
            prefs.getString("speed_restriction", "Not entered");

        dutyStart = prefs.getLong("duty_start", 0);

        originIndex = prefs.getInt("origin_index", -1);
        destinationIndex = prefs.getInt("destination_index", -1);
    }

    private void loadRoute() {
        originIndex = prefs.getInt("origin_index", -1);
        destinationIndex = prefs.getInt("destination_index", -1);

        active = null;
        nextIndex = prefs.getInt("next_index", 1);

        if (originIndex < 0 || originIndex >= route.length
                || destinationIndex < 0
                || destinationIndex >= route.length
                || originIndex == destinationIndex) {
            originIndex = -1;
            return;
        }

        reverse = destinationIndex < originIndex;

        int count = Math.abs(destinationIndex - originIndex) + 1;
        active = new Station[count];

        for (int i = 0; i < count; i++) {
            int routeIndex = reverse
                ? originIndex - i
                : originIndex + i;

            active[i] = route[routeIndex];
        }

        if (nextIndex < 1 || nextIndex > active.length) {
            nextIndex = 1;
        }
    }

    private void buildDashboard() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(18, 14, 18, 18);
        root.setBackgroundColor(Color.rgb(241, 245, 249));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);

        TextView title = addInfo(root, "RAILWAY DRIVER ASSISTANT");
        title.setTextSize(22);
        title.setGravity(Gravity.CENTER);
        title.setTextColor(Color.rgb(20, 45, 75));
        title.setTypeface(null, Typeface.BOLD);

        locoView = addInfo(root, "LOCOMOTIVE: --");
        trainView = addInfo(root, "TRAIN: --   SO: --");
        directionView = addInfo(root, "DIRECTION: Awaiting GPS origin");

        speedView = addInfo(root, "CURRENT GPS SPEED: -- km/h");
        speedView.setTextSize(28);
        speedView.setGravity(Gravity.CENTER);
        speedView.setTypeface(null, Typeface.BOLD);
        speedView.setTextColor(Color.WHITE);
        speedView.setBackgroundColor(Color.rgb(20, 45, 75));

        restrictionView = addInfo(root, "SPEED RESTRICTION: Not entered");
        nextView = addInfo(root, "NEXT STATION: Waiting for GPS origin");

        distanceView = addInfo(root, "-- km");
        distanceView.setTextSize(32);
        distanceView.setGravity(Gravity.CENTER);
        distanceView.setTypeface(null, Typeface.BOLD);
        distanceView.setBackgroundColor(Color.WHITE);

        averageView = addInfo(root, "AVERAGE MOVING SPEED: 0.0 km/h");
        dutyView = addInfo(root, "ON-DUTY TIME: Not started");
        gpsView = addInfo(root, "GPS: Waiting for fix");
        statusView = addInfo(root, "STATUS: NOT TRACKING");

        addButton(root, "JOURNEY SETUP", v -> startSetup());
        addButton(root, "START GPS TRACKING", v -> startJourney());
        addButton(root, "MENU / OTHER CONTROLS", v -> showMenu());

        TextView warning = addInfo(
            root,
            "GPS station detection is an estimate, not a signalling or " +
            "train-protection system. Check records when safe. " +
            "Do not operate the phone while driving."
        );

        warning.setTextSize(12);

        setContentView(scroll);
    }

    private TextView addInfo(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(16);
        t.setTextColor(Color.rgb(35, 45, 55));
        t.setPadding(8, 10, 8, 10);
        parent.addView(t);
        return t;
    }

    private void addButton(
        LinearLayout parent,
        String text,
        android.view.View.OnClickListener listener
    ) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(listener);
        parent.addView(b);
    }

    private String val(String s) {
        return s == null || s.trim().isEmpty() ? "--" : s.trim();
    }

    private String directionText() {
        if (originIndex < 0 || destinationIndex < 0) {
            return "Awaiting GPS origin";
        }

        return reverse ? "ELD → NRO" : "NRO → ELD";
    }

    private void refreshDashboard() {
        if (locoView == null) return;

        locoView.setText("LOCOMOTIVE: " + val(locoNo));
        trainView.setText(
            "TRAIN: " + val(trainNo) + "   SO: " + val(soNo)
        );

        directionView.setText("DIRECTION: " + directionText());

        restrictionView.setText(
            "SPEED RESTRICTION: " + speedRestriction
        );

        updateNextStation();
        updateDutyClock();
    }

    // ---------------- JOURNEY SETUP ----------------

    private void startSetup() {
        askText("1. LOCOMOTIVE NUMBER", locoNo, v -> {
            if (v.isEmpty()) {
                toast("Enter locomotive number.");
                return;
            }

            locoNo = v;
            saveDetails();

            askText("2. TRAIN NUMBER", trainNo, v2 -> {
                if (v2.isEmpty()) {
                    toast("Enter train number.");
                    return;
                }

                trainNo = v2;
                saveDetails();

                askText("3. SO NUMBER", soNo, v3 -> {
                    if (v3.isEmpty()) {
                        toast("Enter SO number.");
                        return;
                    }

                    soNo = v3;
                    saveDetails();

                    askText(
                        "4. TRAIN LENGTH IN METRES (OPTIONAL)",
                        trainLength,
                        v4 -> {
                            trainLength = v4;
                            saveDetails();
                            chooseDestination();
                        }
                    );
                });
            });
        });
    }

    private void askText(
        String title,
        String old,
        TextResult callback
    ) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(old);

        new AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton(
                "NEXT",
                (d, w) -> callback.onResult(
                    input.getText().toString().trim()
                )
            )
            .setNegativeButton("CANCEL", null)
            .show();
    }

    private void chooseDestination() {
        String[] names = new String[route.length];

        for (int i = 0; i < route.length; i++) {
            names[i] = route[i].name + " (" + route[i].code + ")";
        }

        new AlertDialog.Builder(this)
            .setTitle("SELECT FINAL DESTINATION")
            .setItems(names, (dialog, which) -> {
                // Do not silently abandon an active database journey.
                if (activeJourneyId > 0) {
                    new AlertDialog.Builder(this)
                        .setTitle("ACTIVE JOURNEY")
                        .setMessage(
                            "There is an active journey in the database. " +
                            "Finish that journey before setting up another one."
                        )
                        .setPositiveButton("OK", null)
                        .show();
                    return;
                }

                destinationIndex = which;
                originIndex = -1;
                active = null;
                nextIndex = 1;

                resetDetectionState();

                prefs.edit()
                    .remove("origin_index")
                    .putInt("destination_index", destinationIndex)
                    .putInt("next_index", 1)
                    .apply();

                refreshDashboard();

                new AlertDialog.Builder(this)
                    .setTitle("DESTINATION SAVED")
                    .setMessage(
                        "Final destination: " + route[destinationIndex].name +
                        "\n\nYour starting station will be detected automatically " +
                        "when GPS identifies your location near a recognised station."
                    )
                    .setPositiveButton("CONTINUE", (d, w) -> askDutyStart())
                    .show();
            })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    private void askDutyStart() {
        new AlertDialog.Builder(this)
            .setTitle("DUTY")
            .setMessage("Start your duty clock now?")
            .setPositiveButton("START DUTY", (d, w) -> {
                startDuty();
                refreshDashboard();
            })
            .setNegativeButton("NOT NOW", (d, w) -> refreshDashboard())
            .show();
    }

    private void saveDetails() {
        prefs.edit()
            .putString("train_number", trainNo)
            .putString("so_number", soNo)
            .putString("loco", locoNo)
            .putString("length", trainLength)
            .apply();

        refreshDashboard();
    }

    // ---------------- DUTY CLOCK ----------------

    private void startDuty() {
        if (dutyStart != 0) {
            toast("Duty clock is already running.");
            return;
        }

        dutyStart = System.currentTimeMillis();

        prefs.edit()
            .putLong("duty_start", dutyStart)
            .putString("duty_train", trainNo)
            .putString("duty_so", soNo)
            .putString("duty_loco", locoNo)
            .apply();

        updateDutyClock();
    }

    private void endDuty() {
        if (dutyStart == 0) {
            toast("Duty has not started.");
            return;
        }

        long end = System.currentTimeMillis();

        String record =
            "Duty: " + fmt(dutyStart) + " to " + fmt(end) +
            "\nTrain: " + trainNo + " | SO: " + soNo +
            "\nLocomotive: " + locoNo +
            "\nTotal hours: " +
            String.format(
                Locale.getDefault(),
                "%.2f",
                (end - dutyStart) / 3600000.0
            );

        String old = prefs.getString("duty_history", "");

        prefs.edit()
            .putString("duty_history", record + "\n\n" + old)
            .remove("duty_start")
            .apply();

        dutyStart = 0;
        updateDutyClock();

        new AlertDialog.Builder(this)
            .setTitle("DUTY COMPLETED")
            .setMessage(record)
            .setPositiveButton("OK", null)
            .show();
    }

    private void updateDutyClock() {
        if (dutyView == null) return;

        if (dutyStart == 0) {
            dutyView.setText("ON-DUTY TIME: Not started");
            return;
        }

        long seconds =
            Math.max(0, System.currentTimeMillis() - dutyStart) / 1000;

        dutyView.setText(
            String.format(
                Locale.getDefault(),
                "ON-DUTY TIME: %02d:%02d:%02d",
                seconds / 3600,
                (seconds / 60) % 60,
                seconds % 60
            )
        );
    }

    private String fmt(long time) {
        return new SimpleDateFormat(
            "dd/MM/yyyy HH:mm:ss",
            Locale.getDefault()
        ).format(new Date(time));
    }

    // ---------------- GPS SERVICE ----------------

    private void startJourney() {
        if (trainNo.isEmpty() || soNo.isEmpty() || locoNo.isEmpty()) {
            toast("Complete journey setup first.");
            startSetup();
            return;
        }

        if (destinationIndex < 0 || destinationIndex >= route.length) {
            toast("Select your final destination first.");
            chooseDestination();
            return;
        }

        if (Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                new String[] {
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                },
                REQ_LOCATION
            );

            return;
        }

        tracking = true;
        previousLocation = null;

        prefs.edit().putBoolean("tracking", true).apply();

        Intent service = new Intent(this, RouteLocationService.class);

        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(service);
        } else {
            startService(service);
        }

        statusView.setText(
            originIndex < 0
                ? "STATUS: GPS ACTIVE — DETECTING STARTING STATION"
                : "STATUS: GPS TRACKING ACTIVE"
        );

        toast("GPS tracking started. Waiting for GPS station detection.");
    }

    private void stopTracking() {
        tracking = false;

        prefs.edit().putBoolean("tracking", false).apply();

        stopService(new Intent(this, RouteLocationService.class));

        statusView.setText("STATUS: TRACKING STOPPED");
    }

    @Override
    public void onRequestPermissionsResult(
        int requestCode,
        String[] permissions,
        int[] results
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, results);

        if (requestCode == REQ_LOCATION &&
            results.length > 0 &&
            results[0] == PackageManager.PERMISSION_GRANTED) {

            startJourney();

        } else {
            toast("Location permission is required.");
        }
    }

    private void onGps(Intent intent) {
        if (!tracking) return;

        double lat = intent.getDoubleExtra("lat", 0);
        double lon = intent.getDoubleExtra("lon", 0);

        float accuracy = intent.getFloatExtra("accuracy", 9999);
        float speed = intent.getFloatExtra("speed", 0);

        long time = intent.getLongExtra(
            "time",
            System.currentTimeMillis()
        );

        updateSpeedDisplay(speed);

        gpsView.setText(
            String.format(
                Locale.getDefault(),
                "GPS ACCURACY: %.0f m",
                accuracy
            )
        );

        if (accuracy > MAX_ACCURACY_M ||
            speed < 0 ||
            speed > MAX_GPS_SPEED_KMH) {
            return;
        }

        Location current = new Location("gps");
        current.setLatitude(lat);
        current.setLongitude(lon);
        current.setTime(time);

        if (previousLocation != null) {
            long seconds =
                (time - previousLocation.getTime()) / 1000;

            float[] dist = new float[1];

            Location.distanceBetween(
                previousLocation.getLatitude(),
                previousLocation.getLongitude(),
                lat,
                lon,
                dist
            );

            double km = dist[0] / 1000.0;

            double maxKm =
                0.15 + (MAX_GPS_SPEED_KMH *
                Math.max(0, seconds) / 3600.0);

            if (seconds >= 1 &&
                seconds <= 15 &&
                km <= maxKm &&
                speed > 2) {

                movingDistanceKm += km;
                movingSeconds += seconds;
            }
        }

        previousLocation = current;

        double average =
            movingSeconds > 0
                ? movingDistanceKm / (movingSeconds / 3600.0)
                : 0;

        averageView.setText(
            String.format(
                Locale.getDefault(),
                "AVERAGE MOVING SPEED: %.1f km/h",
                average
            )
        );

        if (originIndex < 0) {
            detectOrigin(lat, lon, speed);
            return;
        }

        detectStation(lat, lon, accuracy, speed, time);
    }

    private void updateSpeedDisplay(float speed) {
        speedView.setText(
            String.format(
                Locale.getDefault(),
                "CURRENT SPEED: %.1f km/h",
                speed
            )
        );

        try {
            String number = speedRestriction.replaceAll("[^0-9.]", "");
            float limit = Float.parseFloat(number);

            if (speed > limit) {
                speedView.setTextColor(Color.RED);
            } else {
                speedView.setTextColor(Color.rgb(0, 180, 80));
            }

        } catch (Exception e) {
            speedView.setTextColor(Color.WHITE);
        }
    }

    // ---------------- AUTOMATIC ORIGIN DETECTION ----------------

    private void detectOrigin(double lat, double lon, float speed) {
        if (destinationIndex < 0) return;

        int nearestIndex = -1;
        float nearestDistance = Float.MAX_VALUE;

        for (int i = 0; i < route.length; i++) {
            float distance = distanceTo(route[i], lat, lon);

            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearestIndex = i;
            }
        }

        if (nearestIndex < 0 ||
            nearestDistance > ORIGIN_RADIUS_M ||
            speed > 8.0f) {

            originCandidateIndex = -1;
            originCandidateCount = 0;

            nextView.setText("NEXT STATION: WAITING FOR STARTING STATION");
            distanceView.setText("-- km");
            directionView.setText("DIRECTION: DETECTING GPS ORIGIN");

            return;
        }

        if (nearestIndex == destinationIndex) {
            nextView.setText(
                "GPS AT DESTINATION — SELECT A DIFFERENT DESTINATION"
            );
            return;
        }

        if (nearestIndex == originCandidateIndex) {
            originCandidateCount++;
        } else {
            originCandidateIndex = nearestIndex;
            originCandidateCount = 1;
        }

        nextView.setText(
            "DETECTING START: " +
            route[nearestIndex].name +
            " (" + route[nearestIndex].code + ")"
        );

        distanceView.setText(
            String.format(
                Locale.getDefault(),
                "%.0f m",
                nearestDistance
            )
        );

        if (originCandidateCount >= 3) {
            activateDetectedOrigin(nearestIndex);
        }
    }

    private void activateDetectedOrigin(int detectedIndex) {
        if (detectedIndex == destinationIndex) return;

        originIndex = detectedIndex;
        reverse = destinationIndex < originIndex;

        int count = Math.abs(destinationIndex - originIndex) + 1;
        active = new Station[count];

        for (int i = 0; i < count; i++) {
            int index = reverse
                ? originIndex - i
                : originIndex + i;

            active[i] = route[index];
        }

        nextIndex = 1;
        resetDetectionState();

        prefs.edit()
            .putInt("origin_index", originIndex)
            .putInt("destination_index", destinationIndex)
            .putInt("next_index", nextIndex)
            .apply();

        originCandidateIndex = -1;
        originCandidateCount = 0;

        // Create a new database journey only if one is not already active.
        if (activeJourneyId <= 0) {
            activeJourneyId = database.startJourney(
                trainNo,
                soNo,
                locoNo,
                route[originIndex].name,
                route[originIndex].code,
                route[destinationIndex].name,
                route[destinationIndex].code,
                directionText(),
                System.currentTimeMillis()
            );
        }

        addStationEvent(
            "JOURNEY START",
            route[originIndex],
            System.currentTimeMillis(),
            0,
            "",
            route[originIndex].lat,
            route[originIndex].lon
        );

        statusView.setText("STATUS: JOURNEY ROUTE ACTIVATED");

        toast(
            "Starting station detected: " +
            route[originIndex].name +
            ". Destination: " +
            route[destinationIndex].name
        );

        refreshDashboard();
    }

    // ---------------- STATION DETECTION ----------------

    private float distanceTo(Station station, double lat, double lon) {
        float[] result = new float[1];
        Location.distanceBetween(
            lat,
            lon,
            station.lat,
            station.lon,
            result
        );
        return result[0];
    }

    private void detectStation(
        double lat,
        double lon,
        float accuracy,
        float speed,
        long time
    ) {
        if (active == null || nextIndex >= active.length) {
            nextView.setText("ROUTE COMPLETED");
            distanceView.setText("0.0 km");
            return;
        }

        Station target = active[nextIndex];
        float distance = distanceTo(target, lat, lon);

        updateDistanceDisplay(distance);

        nextView.setText(
            "NEXT STATION: " + target.name + " (" + target.code + ")"
        );

        // If a stop has already been confirmed, wait for a confirmed departure.
        if (stoppedAtCandidate && candidateIndex == nextIndex) {
            if (distance > EXIT_RADIUS_M && speed >= 8.0f) {
                if (movingStart == 0) movingStart = time;

                if (time - movingStart >= DEPARTURE_CONFIRM_MS) {
                    completeStationDeparture(target, time, lat, lon);
                }
            } else {
                movingStart = 0;
            }
            return;
        }

        // Entering the station's detection area starts a candidate observation.
        if (distance <= ARRIVAL_RADIUS_M) {
            if (candidateIndex != nextIndex) {
                candidateIndex = nextIndex;
                candidateEntryTime = time;
                closestDistanceM = distance;
                lowSpeedStart = 0;
                movingStart = 0;
            }

            if (distance < closestDistanceM) {
                closestDistanceM = distance;
            }

            if (speed <= 8.0f) {
                if (lowSpeedStart == 0) lowSpeedStart = time;

                if (time - lowSpeedStart >= STOP_CONFIRM_MS) {
                    confirmStationArrival(target, time, lat, lon);
                    return;
                }
            } else {
                lowSpeedStart = 0;
            }

            statusView.setText(
                speed <= 8.0f
                    ? "STATUS: VERIFYING STOP AT " + target.code
                    : "STATUS: PASSING " + target.code
            );
            return;
        }

        // A candidate that is passed without a confirmed stop is logged as passage.
        if (candidateIndex == nextIndex && !stoppedAtCandidate) {
            if (distance > EXIT_RADIUS_M) {
                if (speed >= 8.0f) {
                    if (movingStart == 0) movingStart = time;

                    if (time - movingStart >= DEPARTURE_CONFIRM_MS) {
                        recordStationPassage(target, time, lat, lon);
                    }
                } else {
                    movingStart = 0;
                }
            }
            return;
        }

        // Do not create a candidate while the train is still far from the station.
        statusView.setText("STATUS: GPS TRACKING ACTIVE");
    }

    private void updateDistanceDisplay(float distanceMetres) {
        double km = distanceMetres / 1000.0;

        distanceView.setText(
            String.format(Locale.getDefault(), "%.1f km", km)
        );

        if (km > 5.0) {
            distanceView.setTextColor(Color.rgb(0, 150, 65));
        } else if (km > 1.0) {
            distanceView.setTextColor(Color.rgb(190, 135, 0));
        } else {
            distanceView.setTextColor(Color.RED);
        }
    }

    private void confirmStationArrival(
        Station station,
        long time,
        double lat,
        double lon
    ) {
        if (stoppedAtCandidate) return;

        stoppedAtCandidate = true;
        stationArrivalTime = time;
        movingStart = 0;

        pendingArrivalEventId = addStationEvent(
            "STOP ARRIVAL",
            station,
            time,
            0,
            "",
            lat,
            lon
        );

        savePendingStation();

        String message = buildControlMessage(station, time);
        prefs.edit().putString("latest_control_message", message).apply();

        statusView.setText("STATUS: STOP RECORDED AT " + station.code);

        showControlConfirmation(message);

        toast("Stop recorded at " + station.name + ". Confirm control message when safe.");
    }

    private void recordStationPassage(
        Station station,
        long time,
        double lat,
        double lon
    ) {
        addStationEvent(
            "STATION PASSAGE",
            station,
            time,
            0,
            "",
            lat,
            lon
        );

        toast("Passage recorded: " + station.name);

        advanceToNextStation();
    }

    private void completeStationDeparture(
        Station station,
        long time,
        double lat,
        double lon
    ) {
        if (stationArrivalTime > 0 && activeJourneyId > 0) {
            database.recordDeparture(
                activeJourneyId,
                station.code,
                stationArrivalTime,
                time
            );
        }

        addStationEvent(
            "STATION DEPARTURE",
            station,
            time,
            0,
            "",
            lat,
            lon
        );

        toast("Departure recorded from " + station.name);

        clearPendingStation();
        advanceToNextStation();
    }

    private void advanceToNextStation() {
        nextIndex++;
        prefs.edit().putInt("next_index", nextIndex).apply();

        resetDetectionState();
        refreshDashboard();

        if (active != null && nextIndex >= active.length) {
            nextView.setText("ROUTE COMPLETED — CONFIRM JOURNEY FINISH IN MENU");
            distanceView.setText("0.0 km");
            statusView.setText("STATUS: FINAL DESTINATION REACHED");
        }
    }

    private void resetDetectionState() {
        candidateIndex = -1;
        candidateEntryTime = 0;
        lowSpeedStart = 0;
        movingStart = 0;
        closestDistanceM = Float.MAX_VALUE;
        stoppedAtCandidate = false;
        stationArrivalTime = 0;
        pendingArrivalEventId = -1;
    }

    private void updateNextStation() {
        if (nextView == null) return;

        if (originIndex < 0 || active == null) {
            nextView.setText("NEXT STATION: Waiting for GPS origin");
            return;
        }

        if (nextIndex >= active.length) {
            nextView.setText("ROUTE COMPLETED");
            distanceView.setText("0.0 km");
            return;
        }

        Station station = active[nextIndex];
        nextView.setText(
            "NEXT STATION: " + station.name + " (" + station.code + ")"
        );

        if (previousLocation != null) {
            float distance = distanceTo(
                station,
                previousLocation.getLatitude(),
                previousLocation.getLongitude()
            );
            updateDistanceDisplay(distance);
        }
    }

    private long addStationEvent(
        String eventType,
        Station station,
        long eventTime,
        long departureTime,
        String privateReason,
        double latitude,
        double longitude
    ) {
        if (activeJourneyId <= 0 || station == null) return -1;

        long id = database.addStationEvent(
            activeJourneyId,
            eventType,
            station.name,
            station.code,
            eventTime,
            latitude,
            longitude
        );

        // The database is the permanent local record. The note is saved separately.
        if (id > 0 && privateReason != null && !privateReason.trim().isEmpty()) {
            database.savePrivateReason(id, privateReason.trim());
        }

        return id;
    }

    // ---------------- PENDING STOP RESTORATION ----------------

    private void savePendingStation() {
        prefs.edit()
            .putBoolean("pending_stop", stoppedAtCandidate)
            .putInt("pending_station_index", candidateIndex)
            .putLong("pending_arrival_time", stationArrivalTime)
            .putLong("pending_arrival_event_id", pendingArrivalEventId)
            .apply();
    }

    private void restorePendingStation() {
        if (!prefs.getBoolean("pending_stop", false)) return;

        int savedIndex = prefs.getInt("pending_station_index", -1);
        long arrival = prefs.getLong("pending_arrival_time", 0);

        if (active == null || savedIndex < 1 ||
                savedIndex >= active.length || arrival <= 0) {
            clearPendingStation();
            return;
        }

        candidateIndex = savedIndex;
        stationArrivalTime = arrival;
        pendingArrivalEventId =
            prefs.getLong("pending_arrival_event_id", -1);
        stoppedAtCandidate = true;
        nextIndex = savedIndex;

        prefs.edit().putInt("next_index", nextIndex).apply();
    }

    private void clearPendingStation() {
        prefs.edit()
            .remove("pending_stop")
            .remove("pending_station_index")
            .remove("pending_arrival_time")
            .remove("pending_arrival_event_id")
            .apply();

        stoppedAtCandidate = false;
        stationArrivalTime = 0;
        pendingArrivalEventId = -1;
    }

    // ---------------- CONTROL MESSAGE ----------------

    private String buildControlMessage(Station station, long time) {
        return "Train/SO: " + val(trainNo) +
            "\nLocomotive: " + val(locoNo) +
            "\nDirection: " + directionText() +
            "\nStation: " + station.name + " (" + station.code + ")" +
            "\nGPS detection time: " + fmt(time);
    }

    private void showControlConfirmation(String message) {
        new AlertDialog.Builder(this)
            .setTitle("CONFIRM CONTROL MESSAGE")
            .setMessage(
                message +
                "\n\nReview this message. Share it only after confirming it is correct."
            )
            .setPositiveButton("CONFIRM & SHARE", (d, w) ->
                shareText(message, "Control message")
            )
            .setNegativeButton("CANCEL", null)
            .show();
    }

    private void shareLatestControlMessage() {
        String message = prefs.getString("latest_control_message", "");

        if (message.trim().isEmpty()) {
            toast("No control message has been recorded yet.");
            return;
        }

        showControlConfirmation(message);
    }

    // ---------------- PRIVATE STOP NOTE ----------------

    private void addPrivateStopNote() {
        if (activeJourneyId <= 0) {
            toast("There is no active journey.");
            return;
        }

        long eventId = database.getLatestUnnotedArrivalId(activeJourneyId);

        if (eventId <= 0) {
            toast("No stop arrival is waiting for a private note.");
            return;
        }

        EditText input = new EditText(this);
        input.setHint("Private reason for stopping or waiting");
        input.setMinLines(2);

        new AlertDialog.Builder(this)
            .setTitle("PRIVATE STOP NOTE")
            .setMessage("This note is stored locally and is not included in the control message.")
            .setView(input)
            .setPositiveButton("SAVE LOCALLY", (d, w) -> {
                String note = input.getText().toString().trim();

                if (note.isEmpty()) {
                    toast("No note entered.");
                    return;
                }

                if (database.savePrivateReason(eventId, note)) {
                    toast("Private note saved on this phone.");
                } else {
                    toast("Could not save the private note.");
                }
            })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    // ---------------- STATION HISTORY ----------------

    private void showStationHistory() {
        Cursor cursor = null;
        StringBuilder report = new StringBuilder();

        try {
            if (activeJourneyId > 0) {
                cursor = database.getStationEvents(activeJourneyId);
            } else {
                cursor = database.getAllStationEvents();
            }

            if (cursor != null && cursor.moveToFirst()) {
                do {
                    int eventTypeIndex = cursor.getColumnIndex("event_type");
                    int stationIndex = cursor.getColumnIndex("station");
                    int codeIndex = cursor.getColumnIndex("station_code");
                    int timeIndex = cursor.getColumnIndex("event_time");
                    int departureIndex = cursor.getColumnIndex("departure_time");
                    int waitingIndex = cursor.getColumnIndex("waiting_millis");
                    int reasonIndex = cursor.getColumnIndex("private_reason");

                    String eventType = cursor.getString(eventTypeIndex);
                    String station = cursor.getString(stationIndex);
                    String code = cursor.getString(codeIndex);
                    long eventTime = cursor.getLong(timeIndex);

                    report.append(eventType)
                        .append(" — ")
                        .append(station)
                        .append(" (")
                        .append(code)
                        .append(")\n")
                        .append(fmt(eventTime));

                    if (departureIndex >= 0 && waitingIndex >= 0) {
                        long departure = cursor.getLong(departureIndex);
                        long waiting = cursor.getLong(waitingIndex);

                        if (departure > 0) {
                            report.append("\nDeparture: ")
                                .append(fmt(departure))
                                .append("\nWaiting: ")
                                .append(String.format(
                                    Locale.getDefault(),
                                    "%.1f minutes",
                                    waiting / 60000.0
                                ));
                        }
                    }

                    if (reasonIndex >= 0) {
                        String reason = cursor.getString(reasonIndex);
                        if (reason != null && !reason.trim().isEmpty()) {
                            report.append("\nPRIVATE NOTE: ").append(reason);
                        }
                    }

                    report.append("\n\n");
                } while (cursor.moveToNext());
            } else {
                report.append("No station records saved yet.");
            }
        } catch (Exception e) {
            report.append("Could not read station history: ")
                .append(e.getMessage());
        } finally {
            if (cursor != null) cursor.close();
        }

        final String text = report.toString();

        new AlertDialog.Builder(this)
            .setTitle("PERMANENT STATION HISTORY")
            .setMessage(text)
            .setPositiveButton("CLOSE", null)
            .setNeutralButton("SHARE", (d, w) ->
                shareText(text, "Station history")
            )
            .show();
    }

    // ---------------- SPEED RESTRICTION ----------------

    private void editSpeedRestriction() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Verified restriction only");

        if (!"Not entered".equals(speedRestriction)) {
            input.setText(speedRestriction);
        }

        new AlertDialog.Builder(this)
            .setTitle("MANUAL SPEED RESTRICTION")
            .setMessage(
                "Enter only a restriction verified from official railway instructions."
            )
            .setView(input)
            .setPositiveButton("SAVE", (d, w) -> {
                String value =
                    input.getText().toString().trim();

                speedRestriction =
                    value.isEmpty() ? "Not entered" : value;

                prefs.edit()
                    .putString("speed_restriction", speedRestriction)
                    .apply();

                refreshDashboard();
            })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    // ---------------- DESTINATION CHANGE ----------------

    private void changeDestination() {
        chooseDestination();
    }

    private void resetNextStation() {
        if (originIndex < 0 || active == null) {
            toast("Starting station has not been detected.");
            return;
        }

        new AlertDialog.Builder(this)
            .setTitle("RESET NEXT STATION")
            .setMessage(
                "Reset route progress to the first station after the detected origin?"
            )
            .setPositiveButton("RESET", (d, w) -> {
                nextIndex = 1;

                prefs.edit()
                    .putInt("next_index", nextIndex)
                    .apply();

                clearPendingStation();
                resetDetectionState();
                refreshDashboard();
            })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    // ---------------- RATION ----------------

    private void showRation() {
        String month = new SimpleDateFormat(
            "yyyy-MM",
            Locale.getDefault()
        ).format(new Date());

        String report = ration.report(month);

        new AlertDialog.Builder(this)
            .setTitle("MONTHLY RATION RECORD")
            .setMessage(report)
            .setPositiveButton("CLOSE", null)
            .setNeutralButton(
                "SHARE",
                (d, w) -> shareText(report, "Ration record")
            )
            .show();
    }

    // ---------------- DUTY HISTORY ----------------

    private void showDutyHistory() {
        String report = prefs.getString("duty_history", "");

        if (dutyStart != 0) {
            report =
                "CURRENT DUTY STARTED: " +
                fmt(dutyStart) +
                "\n\n" +
                report;
        }

        if (report.trim().isEmpty()) {
            report = "No duty records yet.";
        }

        final String text = report;

        new AlertDialog.Builder(this)
            .setTitle("DUTY HISTORY")
            .setMessage(text)
            .setPositiveButton("CLOSE", null)
            .setNeutralButton(
                "SHARE",
                (d, w) -> shareText(text, "Duty history")
            )
            .show();
    }

    // ---------------- JOURNEY COMPLETION ----------------

    private void finishCurrentJourney() {
        if (activeJourneyId <= 0) {
            toast("There is no active database journey.");
            return;
        }

        if (destinationIndex < 0 || destinationIndex >= route.length) {
            toast("Final destination is not set.");
            return;
        }

        new AlertDialog.Builder(this)
            .setTitle("FINISH JOURNEY")
            .setMessage(
                "Confirm that the train has reached the selected final destination: " +
                route[destinationIndex].name + "?"
            )
            .setPositiveButton("CONFIRM FINISH", (d, w) -> {
                boolean finished = database.finishJourney(
                    activeJourneyId,
                    System.currentTimeMillis()
                );

                if (!finished) {
                    toast("The database could not finish this journey.");
                    return;
                }

                activeJourneyId = -1;

                prefs.edit()
                    .remove("origin_index")
                    .remove("next_index")
                    .apply();

                originIndex = -1;
                active = null;
                nextIndex = 1;

                clearPendingStation();
                resetDetectionState();
                refreshDashboard();

                toast("Journey saved as completed.");
            })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    // ---------------- MENU ----------------

    private void showMenu() {
        String[] items = {
            "STOP TRACKING",
            "START DUTY",
            "END DUTY",
            "EDIT JOURNEY DETAILS",
            "CHANGE FINAL DESTINATION",
            "ENTER SPEED RESTRICTION",
            "VIEW STATION HISTORY",
            "SHARE LATEST CONTROL MESSAGE",
            "ADD PRIVATE STOP NOTE",
            "RESET NEXT STATION",
            "RECORD DEPARTURE FROM ELD",
            "RECORD RETURN TO ELD",
            "MONTHLY RATION RECORD",
            "DUTY HISTORY",
            "OPEN TRANSLOGIC II",
            "FINISH CURRENT JOURNEY"
        };

        new AlertDialog.Builder(this)
            .setTitle("OTHER CONTROLS")
            .setItems(items, (d, w) -> {
                switch (w) {
                    case 0:
                        stopTracking();
                        break;

                    case 1:
                        startDuty();
                        break;

                    case 2:
                        endDuty();
                        break;

                    case 3:
                        startSetup();
                        break;

                    case 4:
                        changeDestination();
                        break;

                    case 5:
                        editSpeedRestriction();
                        break;

                    case 6:
                        showStationHistory();
                        break;

                    case 7:
                        shareLatestControlMessage();
                        break;

                    case 8:
                        addPrivateStopNote();
                        break;

                    case 9:
                        resetNextStation();
                        break;

                    case 10:
                        ration.depart(
                            "ELD",
                            System.currentTimeMillis()
                        );
                        toast("Departure from ELD recorded.");
                        break;

                    case 11:
                        ration.returnToEld(
                            System.currentTimeMillis()
                        );
                        toast("Return to ELD recorded.");
                        break;

                    case 12:
                        showRation();
                        break;

                    case 13:
                        showDutyHistory();
                        break;

                    case 14:
                        startActivity(
                            new Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse(TRANSLOGIC_URL)
                            )
                        );
                        break;

                    case 15:
                        finishCurrentJourney();
                        break;
                }
            })
            .setNegativeButton("CLOSE", null)
            .show();
    }

    // ---------------- SHARING ----------------

    private void shareText(String text, String title) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);

        startActivity(
            Intent.createChooser(send, title)
        );
    }

    private void toast(String message) {
        Toast.makeText(
            this,
            message,
            Toast.LENGTH_LONG
        ).show();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(clockRunnable);

        if (receiverRegistered) {
            try {
                unregisterReceiver(receiver);
            } catch (Exception ignored) {
            }
        }

        if (database != null) {
            database.close();
        }

        super.onDestroy();
    }
}
