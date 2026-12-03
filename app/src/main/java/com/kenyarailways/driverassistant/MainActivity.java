
package com.kenyarailways.driverassistant;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.net.Uri;
import android.os.*;
import android.view.Gravity;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ = 44;
    private static final float ARRIVAL_RADIUS = 300f;
    private static final float MAX_ACCURACY = 60f;
    private static final double MAX_SPEED_KMH = 180.0;

    private static final String TRANSLOGIC_URL =
        "http://197.248.185.37/Translogic2/translogicII/vRelPainelGrafico.asp?IDUP=RVR&CODUP=RVR&CODCLASSETREM=&IDUPDEST=0&CODUPDEST=&IDIOMA=en-US";

    private final Station[] route = {
        new Station("Nakuru","NRO",-0.2834967,36.0776333),
        new Station("Menengai","MNG",-0.2046750,35.9650750),
        new Station("Visoi","VSO",-0.1089067,35.7987583),
        new Station("Sabatia","SBT",-0.0279683,35.7445383),
        new Station("Maji Mazuri","MZR",-0.0118517,35.6935067),
        new Station("Makutano","MTN",-0.0618800,35.6538783),
        new Station("Equator","EQA",-0.0004050,35.5696150),
        new Station("Timboroa","TMB",0.0642633,35.5419550),
        new Station("Tumeiyo","TUM",0.2265783,35.5292983),
        new Station("Kipkabus","KPB",0.2989817,35.5006400),
        new Station("Kaptagat","KPG",0.3714700,35.4701383),
        new Station("Plateau","PLT",0.4356383,35.3656233),
        new Station("Eldoret","ELD",0.5239033,35.2723067)
    };

    private SharedPreferences prefs;
    private RationTracker ration;

    private TextView locoView, trainView, directionView;
    private TextView speedView, restrictionView, nextView;
    private TextView distanceView, averageView, dutyView, statusView;

    private boolean tracking = false;
    private boolean reverse = false;
    private boolean arrivalDialogOpen = false;

    private int nextIndex = 1;
    private Station[] active;

    private Location previous;
    private double movingDistanceKm = 0;
    private double movingSeconds = 0;

    private long dutyStart = 0;

    private String trainNo = "";
    private String soNo = "";
    private String locoNo = "";
    private String trainLength = "";
    private String speedRestriction = "Not entered";

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable clockRunnable = new Runnable() {
        @Override
        public void run() {
            updateDutyClock();
            handler.postDelayed(this, 1000);
        }
    };

    static class Station {
        String name;
        String code;
        double lat;
        double lon;

        Station(String n, String c, double a, double o) {
            name = n;
            code = c;
            lat = a;
            lon = o;
        }
    }

    interface TextResult {
        void onResult(String value);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences("driver_assistant_v3", MODE_PRIVATE);
        ration = new RationTracker(prefs);

        loadSavedDetails();
        loadRoute();
        buildDashboard();

        tracking = prefs.getBoolean("tracking", false);

        if (tracking) {
            statusView.setText("STATUS: TRACKING ACTIVE");
        }

        IntentFilter filter =
            new IntentFilter(RouteLocationService.ACTION_LOCATION);

        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, filter);
        }

        handler.post(clockRunnable);

        if (trainNo.isEmpty() || locoNo.isEmpty()) {
            new Handler().postDelayed(this::startSetup, 500);
        }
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
        speedRestriction = prefs.getString("speed_restriction", "Not entered");
        dutyStart = prefs.getLong("duty_start", 0);

        // Read older saved train field where possible.
        if (trainNo.isEmpty()) {
            String oldTrain = prefs.getString("train", "");
            if (!oldTrain.isEmpty()) {
                String[] parts = oldTrain.split("/");
                trainNo = parts[0].trim();
                if (parts.length > 1 && soNo.isEmpty()) {
                    soNo = parts[1].trim();
                }
            }
        }
    }

    private void loadRoute() {
        reverse = prefs.getBoolean("reverse", false);

        active = new Station[route.length];

        for (int i = 0; i < route.length; i++) {
            active[i] = route[reverse ? route.length - 1 - i : i];
        }

        nextIndex = prefs.getInt("next_index", 1);

        if (nextIndex < 1 || nextIndex >= active.length) {
            nextIndex = 1;
        }
    }

    // ---------------- DASHBOARD ----------------

    private void buildDashboard() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(20, 16, 20, 20);
        root.setBackgroundColor(Color.rgb(241, 245, 249));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("RAILWAY DRIVER ASSISTANT");
        title.setTextSize(22);
        title.setTextColor(Color.rgb(20, 45, 75));
        title.setGravity(Gravity.CENTER);
        title.setPadding(5, 10, 5, 18);
        root.addView(title);

        locoView = addInfo(root, "LOCOMOTIVE: --");
        trainView = addInfo(root, "TRAIN: --     SO: --");
        directionView = addInfo(root, "DIRECTION: --");

        speedView = addInfo(root, "CURRENT GPS SPEED: -- km/h");
        restrictionView = addInfo(root, "SPEED RESTRICTION: Not entered");

        TextView nextTitle = addInfo(root, "NEXT STATION");

        nextView = addInfo(root, "Waiting for journey");

        distanceView = addInfo(root, "-- km");
        distanceView.setTextSize(32);
        distanceView.setGravity(Gravity.CENTER);
        distanceView.setPadding(8, 20, 8, 20);
        distanceView.setBackgroundColor(Color.WHITE);

        averageView = addInfo(root, "AVERAGE MOVING SPEED: 0.0 km/h");
        dutyView = addInfo(root, "ON-DUTY TIME: Not started");
        statusView = addInfo(root, "STATUS: NOT TRACKING");

        Button setup = addButton(root, "JOURNEY SETUP");
        setup.setOnClickListener(v -> startSetup());

        Button start = addButton(root, "START TRACKING");
        start.setOnClickListener(v -> startJourney());

        Button menu = addButton(root, "MENU / OTHER CONTROLS");
        menu.setOnClickListener(v -> showMenu());

        TextView note = addInfo(root,
            "GPS station detection is an estimate. Arrival records are saved "
            + "on this phone. Confirm before sharing. This app is not a "
            + "signalling or train-protection system. Do not operate the "
            + "phone while driving.");

        note.setTextSize(12);

        setContentView(scroll);
        refreshDashboard();
    }

    private TextView addInfo(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(16);
        t.setTextColor(Color.rgb(35, 45, 55));
        t.setPadding(8, 11, 8, 11);
        parent.addView(t);
        return t;
    }

    private Button addButton(LinearLayout parent, String text) {
        Button b = new Button(this);
        b.setText(text);
        parent.addView(b);
        return b;
    }

    private String value(String s) {
        return s == null || s.trim().isEmpty() ? "--" : s;
    }

    private String directionText() {
        return reverse ? "ELD → NRO" : "NRO → ELD";
    }

    private void refreshDashboard() {
        if (locoView == null) return;

        locoView.setText("LOCOMOTIVE: " + value(locoNo));
        trainView.setText("TRAIN: " + value(trainNo)
            + "     SO: " + value(soNo));
        directionView.setText("DIRECTION: " + directionText());
        restrictionView.setText("SPEED RESTRICTION: " + speedRestriction);

        updateNextStation();
        updateDutyClock();
    }

    // ---------------- SEQUENTIAL SETUP ----------------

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

                    chooseSetupDirection();
                });
            });
        });
    }

    private void askText(String title, String old, TextResult result) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(old);

        new AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("NEXT", (d, w) ->
                result.onResult(input.getText().toString().trim()))
            .setNegativeButton("CANCEL", null)
            .show();
    }

    private void chooseSetupDirection() {
        new AlertDialog.Builder(this)
            .setTitle("4. SELECT DIRECTION")
            .setItems(new String[]{"NRO → ELD", "ELD → NRO"}, (d, which) -> {
                reverse = which == 1;
                prefs.edit().putBoolean("reverse", reverse).apply();
                loadRoute();
                askTrainLength();
            })
            .setCancelable(false)
            .show();
    }

    private void askTrainLength() {
        askText("5. TRAIN LENGTH IN METRES (OPTIONAL)",
            trainLength, v -> {
                trainLength = v;
                saveDetails();

                new AlertDialog.Builder(this)
                    .setTitle("6. DUTY")
                    .setMessage("Start your duty clock now?")
                    .setPositiveButton("START DUTY", (d, w) -> {
                        startDuty();
                        refreshDashboard();
                        askStartTracking();
                    })
                    .setNegativeButton("NOT NOW", (d, w) -> {
                        refreshDashboard();
                        askStartTracking();
                    })
                    .show();
            });
    }

    private void askStartTracking() {
        new AlertDialog.Builder(this)
            .setTitle("Journey setup complete")
            .setMessage("Start GPS journey tracking?")
            .setPositiveButton("START", (d, w) -> startJourney())
            .setNegativeButton("LATER", (d, w) -> refreshDashboard())
            .show();
    }

    private void saveDetails() {
        prefs.edit()
            .putString("train_number", trainNo)
            .putString("so_number", soNo)
            .putString("train", trainNo + " / " + soNo)
            .putString("loco", locoNo)
            .putString("length", trainLength)
            .apply();

        refreshDashboard();
    }

    // ---------------- DUTY CLOCK ----------------

    private void startDuty() {
        if (dutyStart != 0) {
            toast("Duty is already running.");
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
        toast("Duty clock started.");
    }

    private void endDuty() {
        if (dutyStart == 0) {
            toast("Duty has not been started.");
            return;
        }

        long end = System.currentTimeMillis();
        long elapsed = end - dutyStart;

        String record = "Duty: " + fmt(dutyStart) + " to " + fmt(end)
            + "\nTrain: " + prefs.getString("duty_train", trainNo)
            + " | SO: " + prefs.getString("duty_so", soNo)
            + "\nLocomotive: " + prefs.getString("duty_loco", locoNo)
            + "\nTotal hours: "
            + String.format(Locale.getDefault(), "%.2f",
                elapsed / 3600000.0);

        String old = prefs.getString("duty_history", "");

        prefs.edit()
            .putString("duty_history", record + "\n\n" + old)
            .remove("duty_start")
            .apply();

        dutyStart = 0;
        updateDutyClock();

        new AlertDialog.Builder(this)
            .setTitle("Duty completed")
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

        long elapsed = Math.max(0,
            System.currentTimeMillis() - dutyStart);

        long hours = elapsed / 3600000;
        long minutes = (elapsed / 60000) % 60;
        long seconds = (elapsed / 1000) % 60;

        dutyView.setText(String.format(Locale.getDefault(),
            "ON-DUTY TIME: %02d:%02d:%02d",
            hours, minutes, seconds));
    }

    private String fmt(long time) {
        return new SimpleDateFormat("dd/MM/yyyy HH:mm:ss",
            Locale.getDefault()).format(new Date(time));
    }

    // ---------------- GPS TRACKING ----------------

    private void startJourney() {
        if (trainNo.isEmpty() || locoNo.isEmpty() || soNo.isEmpty()) {
            toast("Complete journey setup first.");
            startSetup();
            return;
        }

        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            }, REQ);
            return;
        }

        tracking = true;
        previous = null;
        movingDistanceKm = 0;
        movingSeconds = 0;

        prefs.edit().putBoolean("tracking", true).apply();

        startForegroundService(
            new Intent(this, RouteLocationService.class));

        statusView.setText("STATUS: GPS TRACKING ACTIVE");
        toast("GPS tracking started.");
    }

    private void stopTracking() {
        tracking = false;
        prefs.edit().putBoolean("tracking", false).apply();

        stopService(new Intent(this, RouteLocationService.class));

        statusView.setText("STATUS: TRACKING STOPPED");
        toast("Tracking stopped.");
    }

    @Override
    public void onRequestPermissionsResult(
        int requestCode, String[] permissions, int[] results) {

        super.onRequestPermissionsResult(requestCode, permissions, results);

        if (requestCode == REQ && results.length > 0
            && results[0] == PackageManager.PERMISSION_GRANTED) {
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
        float gpsSpeed = intent.getFloatExtra("speed", 0);
        long time = intent.getLongExtra(
            "time", System.currentTimeMillis());

        speedView.setText(String.format(Locale.getDefault(),
            "CURRENT GPS SPEED: %.1f km/h", gpsSpeed));

        if (accuracy > MAX_ACCURACY) return;

        Location current = new Location("gps");
        current.setLatitude(lat);
        current.setLongitude(lon);
        current.setTime(time);

        if (previous != null) {
            long seconds = (time - previous.getTime()) / 1000;

            float[] result = new float[1];

            Location.distanceBetween(
                previous.getLatitude(),
                previous.getLongitude(),
                lat, lon, result);

            double km = result[0] / 1000.0;

            double maximumKm = 0.15
                + (MAX_SPEED_KMH * seconds / 3600.0);

            if (seconds >= 1 && seconds <= 15
                && km <= maximumKm
                && gpsSpeed > 2
                && gpsSpeed <= MAX_SPEED_KMH) {

                movingDistanceKm += km;
                movingSeconds += seconds;
            }
        }

        previous = current;

        double average = movingSeconds > 0
            ? movingDistanceKm / (movingSeconds / 3600.0)
            : 0;

        averageView.setText(String.format(Locale.getDefault(),
            "AVERAGE MOVING SPEED: %.1f km/h", average));

        checkNextStation(lat, lon, accuracy, time);
    }

    // ---------------- NEXT STATION AND DISTANCE ----------------

    private void checkNextStation(
        double lat, double lon, float accuracy, long time) {

        if (active == null || nextIndex >= active.length) {
            nextView.setText("ROUTE COMPLETED");
            distanceView.setText("0.0 km");
            distanceView.setTextColor(Color.RED);
            return;
        }

        Station station = active[nextIndex];

        float[] result = new float[1];

        Location.distanceBetween(
            lat, lon,
            station.lat, station.lon,
            result);

        double km = result[0] / 1000.0;

        nextView.setText("Next: " + station.name
            + " (" + station.code + ")");

        distanceView.setText(String.format(
            Locale.getDefault(), "%.1f km", km));

        // Proximity colours only. Not railway signalling.
        if (km > 5.0) {
            distanceView.setTextColor(Color.rgb(0, 150, 0));
        } else if (km > 1.0) {
            distanceView.setTextColor(Color.rgb(210, 150, 0));
        } else {
            distanceView.setTextColor(Color.RED);
        }

        if (accuracy <= MAX_ACCURACY
            && result[0] <= ARRIVAL_RADIUS
            && !arrivalDialogOpen) {

            nextIndex++;

            prefs.edit().putInt("next_index", nextIndex).apply();

            arrival(station, time, lat, lon);
        }
    }

    private void updateNextStation() {
        if (nextView == null) return;

        if (active == null || nextIndex >= active.length) {
            nextView.setText("ROUTE COMPLETED");
            return;
        }

        Station station = active[nextIndex];

        nextView.setText("Next: " + station.name
            + " (" + station.code + ")");
    }

    // ---------------- ARRIVAL RECORDS ----------------

    private void arrival(
        Station station, long time, double lat, double lon) {

        arrivalDialogOpen = true;

        String report =
            "Train number: " + trainNo
            + "\nSO: " + soNo
            + "\nLocomotive: " + locoNo
            + "\nTrain length: " + value(trainLength) + " m"
            + "\nDirection: " + directionText()
            + "\nStation: " + station.name
            + " (" + station.code + ")"
            + "\nGPS detection time: " + fmt(time);

        try {
            JSONArray records = new JSONArray(
                prefs.getString("arrivals", "[]"));

            JSONObject item = new JSONObject();
            item.put("report", report);
            item.put("lat", lat);
            item.put("lon", lon);
            item.put("time", time);

            records.put(item);

            prefs.edit()
                .putString("arrivals", records.toString())
                .apply();

        } catch (Exception e) {
            toast("Could not save arrival record.");
        }

        new AlertDialog.Builder(this)
            .setTitle("STATION ARRIVAL DETECTED")
            .setMessage(report
                + "\n\nRecord saved locally. Confirm before sharing.")
            .setPositiveButton("CONFIRM & SHARE", (d, w) -> {
                shareText(report, "Share arrival report");
                arrivalDialogOpen = false;
                updateNextStation();
            })
            .setNegativeButton("CANCEL", (d, w) -> {
                arrivalDialogOpen = false;
                updateNextStation();
            })
            .setCancelable(false)
            .show();
    }

    private void showHistory() {
        StringBuilder output = new StringBuilder();

        try {
            JSONArray records = new JSONArray(
                prefs.getString("arrivals", "[]"));

            for (int i = records.length() - 1; i >= 0; i--) {
                output.append(records.getJSONObject(i)
                    .optString("report"))
                    .append("\n--------------------\n");
            }
        } catch (Exception ignored) {}

        new AlertDialog.Builder(this)
            .setTitle("ARRIVAL RECORDS")
            .setMessage(output.length() == 0
                ? "No arrival records yet."
                : output.toString())
            .setPositiveButton("CLOSE", null)
            .setNeutralButton("SHARE", (d, w) ->
                shareText(output.toString(), "Share arrival history"))
            .show();
    }

    // ---------------- SPEED RESTRICTION ----------------

    private void editSpeedRestriction() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Enter verified restriction");

        input.setText(
            speedRestriction.equals("Not entered")
                ? "" : speedRestriction);

        new AlertDialog.Builder(this)
            .setTitle("MANUAL SPEED RESTRICTION")
            .setMessage("Enter only a restriction verified from "
                + "official railway instructions.")
            .setView(input)
            .setPositiveButton("SAVE", (d, w) -> {
                String value = input.getText().toString().trim();

                speedRestriction = value.isEmpty()
                    ? "Not entered" : value;

                prefs.edit()
                    .putString("speed_restriction", speedRestriction)
                    .apply();

                refreshDashboard();
            })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    // ---------------- MENU ----------------

    private void showMenu() {
        String[] options = {
            "STOP TRACKING",
            "START DUTY",
            "END DUTY",
            "EDIT JOURNEY DETAILS",
            "CHANGE DIRECTION",
            "ENTER SPEED RESTRICTION",
            "VIEW ARRIVAL RECORDS",
            "RESET NEXT STATION",
            "RECORD DEPARTURE FROM ELD",
            "RECORD RETURN TO ELD",
            "MONTHLY RATION RECORD",
            "DUTY HISTORY",
            "OPEN TRANSLOGIC II"
        };

        new AlertDialog.Builder(this)
            .setTitle("OTHER CONTROLS")
            .setItems(options, (d, which) -> {
                switch (which) {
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
                        changeDirection();
                        break;

                    case 5:
                        editSpeedRestriction();
                        break;

                    case 6:
                        showHistory();
                        break;

                    case 7:
                        resetNextStation();
                        break;

                    case 8:
                        ration.depart("ELD", System.currentTimeMillis());
                        toast("Departure recorded. Absence remains open until return to ELD.");
                        break;

                    case 9:
                        ration.returnToEld(System.currentTimeMillis());
                        toast("Return to ELD recorded.");
                        break;

                    case 10:
                        showRation();
                        break;

                    case 11:
                        showDutyHistory();
                        break;

                    case 12:
                        startActivity(new Intent(
                            Intent.ACTION_VIEW, Uri.parse(TRANSLOGIC_URL)));
                        break;
                }
            })
            .setNegativeButton("CLOSE", null)
            .show();
    }

    private void changeDirection() {
        new AlertDialog.Builder(this)
            .setTitle("SELECT DIRECTION")
            .setItems(new String[]{"NRO → ELD", "ELD → NRO"},
                (d, which) -> {
                    reverse = which == 1;

                    prefs.edit()
                        .putBoolean("reverse", reverse)
                        .putInt("next_index", 1)
                        .apply();

                    loadRoute();
                    refreshDashboard();

                    previous = null;
                    movingDistanceKm = 0;
                    movingSeconds = 0;

                    toast("Direction changed. Check the route before proceeding.");
                })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    private void resetNextStation() {
        new AlertDialog.Builder(this)
            .setTitle("RESET ROUTE")
            .setMessage("Reset next station to the first station after the origin?")
            .setPositiveButton("RESET", (d, w) -> {
                nextIndex = 1;

                prefs.edit()
                    .putInt("next_index", nextIndex)
                    .apply();

                refreshDashboard();
                toast("Next station reset.");
            })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    // ---------------- RATION AND DUTY REPORTS ----------------

    private void showRation() {
        String month = new SimpleDateFormat(
            "yyyy-MM", Locale.getDefault()).format(new Date());

        String report = ration.report(month);

        new AlertDialog.Builder(this)
            .setTitle("MONTHLY RATION RECORD")
            .setMessage(report)
            .setPositiveButton("CLOSE", null)
            .setNeutralButton("SHARE", (d, w) ->
                shareText(report, "Share ration record"))
            .show();
    }

    private void showDutyHistory() {
        String history = prefs.getString("duty_history", "");

        if (dutyStart != 0) {
            history = "CURRENT DUTY STARTED: "
                + fmt(dutyStart) + "\n\n" + history;
        }

        if (history.trim().isEmpty()) {
            history = "No completed duty records yet.";
        }

        final String report = history;

        new AlertDialog.Builder(this)
            .setTitle("DUTY HISTORY")
            .setMessage(report)
            .setPositiveButton("CLOSE", null)
            .setNeutralButton("SHARE", (d, w) ->
                shareText(report, "Share duty history"))
            .show();
    }

    private void shareText(String text, String chooserTitle) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);

        startActivity(Intent.createChooser(send, chooserTitle));
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(clockRunnable);

        try {
            unregisterReceiver(receiver);
        } catch (Exception ignored) {}

        super.onDestroy();
    }
}
