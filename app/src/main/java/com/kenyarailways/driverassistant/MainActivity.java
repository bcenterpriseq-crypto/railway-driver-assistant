package com.kenyarailways.driverassistant;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.media.AudioManager;
import android.media.ToneGenerator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity implements LocationListener {

    private static final int LOCATION_PERMISSION_REQUEST = 41;
    private static final float STATION_RADIUS_METRES = 250f;
    private static final float ENDPOINT_DETECTION_METRES = 5000f;
    private static final float MAX_DIRECTION_ACCURACY = 1500f;
    private static final float MAX_ARRIVAL_ACCURACY = 60f;
    private static final float GRADIENT_WINDOW_METRES = 500f;
    private static final double GRADE_DEADBAND_PERCENT = 0.5;

    private EditText soNumber, locomotiveNumber;
    private TextView speedView, statusView, locationView;
    private TextView nextStationView, gpsView, journeyView;
    private TextView gradientView, routeView, restrictionView;
    private Button startButton, stopButton, voiceButton;
    private Button directionButton, testMessageButton;

    private Location lastLocation;
    private LocationManager locationManager;
    private SharedPreferences prefs;

    private boolean tracking = false;
    private boolean directionChosen = false;
    private boolean reverseDirection = false;
    private boolean overspeedActive = false;
    private boolean voiceEnabled = true;
    private boolean ttsReady = false;

    private int nextStationIndex = 1;
    private String trainSo = "";
    private String locomotive = "";
    private String lastGradientClass = "UNKNOWN";

    private ToneGenerator toneGenerator;
    private TextToSpeech textToSpeech;

    private final ArrayList<Location> gradientSamples = new ArrayList<>();
    private final ArrayList<Station> activeRoute = new ArrayList<>();

    private static final Station[] ROUTE = {
        new Station("Nakuru", "NRO", -0.2834967, 36.0776333, 0),
        new Station("Menengai", "MNG", -0.2046750, 35.9650750, 1),
        new Station("Visoi", "VSO", -0.1089067, 35.7987583, 2),
        new Station("Sabatia", "SBT", -0.0279683, 35.7445383, 3),
        new Station("Maji Mazuri", "MZR", -0.0118517, 35.6935067, 4),
        new Station("Makutano", "MTN", -0.0618800, 35.6538783, 5),
        new Station("Equator", "EQA", -0.0004050, 35.5696150, 6)
    };

    private static class Station {
        final String name, code;
        final double lat, lon;
        final int routeIndex;

        Station(String name, String code, double lat, double lon, int routeIndex) {
            this.name = name;
            this.code = code;
            this.lat = lat;
            this.lon = lon;
            this.routeIndex = routeIndex;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("driver_journey", MODE_PRIVATE);
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);

        try {
            toneGenerator = new ToneGenerator(AudioManager.STREAM_ALARM, 85);
        } catch (Exception ignored) {
            toneGenerator = null;
        }

        textToSpeech = new TextToSpeech(this, result -> {
            if (result == TextToSpeech.SUCCESS) {
                int language = textToSpeech.setLanguage(Locale.UK);
                ttsReady = language != TextToSpeech.LANG_MISSING_DATA
                    && language != TextToSpeech.LANG_NOT_SUPPORTED;
            }
        });

        buildScreen();
        soNumber.setText(prefs.getString("so", ""));
        locomotiveNumber.setText(prefs.getString("loco", ""));
        updateStationDisplay();
        updateRestrictionDisplay();
    }

    private void buildScreen() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(28, 28, 28, 28);
        page.setBackgroundColor(Color.rgb(247, 249, 252));

        TextView title = new TextView(this);
        title.setText("RAILWAY DRIVER ASSISTANT");
        title.setTextColor(Color.rgb(20, 45, 75));
        title.setTextSize(22);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 8, 0, 18);
        page.addView(title);

        routeView = new TextView(this);
        routeView.setText("DIRECTION: WAITING FOR LOCATION");
        routeView.setTextColor(Color.rgb(30, 80, 130));
        routeView.setTextSize(18);
        routeView.setGravity(Gravity.CENTER);
        routeView.setPadding(0, 0, 0, 18);
        page.addView(routeView);

        soNumber = new EditText(this);
        soNumber.setSingleLine(true);
        soNumber.setHint("Enter SO / Train Number");
        soNumber.setInputType(InputType.TYPE_CLASS_TEXT |
            InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        page.addView(soNumber);

        locomotiveNumber = new EditText(this);
        locomotiveNumber.setSingleLine(true);
        locomotiveNumber.setHint("Enter Locomotive Number (e.g. GE 93)");
        page.addView(locomotiveNumber);

        speedView = new TextView(this);
        speedView.setText("0.0 km/h");
        speedView.setTextSize(42);
        speedView.setGravity(Gravity.CENTER);
        speedView.setTextColor(Color.rgb(20, 125, 65));
        speedView.setPadding(0, 24, 0, 4);
        page.addView(speedView);

        statusView = addInfo(page, "LOCATION NOT STARTED");
        restrictionView = addInfo(page, "Current section speed restriction: NOT SET");

        gradientView = new TextView(this);
        gradientView.setText("TRACK GRADIENT: WAITING FOR LOCATION");
        gradientView.setTextSize(20);
        gradientView.setGravity(Gravity.CENTER);
        gradientView.setTextColor(Color.DKGRAY);
        gradientView.setBackgroundColor(Color.LTGRAY);
        gradientView.setPadding(12, 20, 12, 20);
        page.addView(gradientView);

        locationView = addInfo(page, "Position: waiting");
        gpsView = addInfo(page, "Location accuracy: --");
        journeyView = addInfo(page, "Journey: not started");
        nextStationView = addInfo(page, "Next station: waiting for direction");

        startButton = new Button(this);
        startButton.setText("START JOURNEY");
        page.addView(startButton);

        directionButton = new Button(this);
        directionButton.setText("SELECT JOURNEY DIRECTION");
        page.addView(directionButton);

        testMessageButton = new Button(this);
        testMessageButton.setText("TEST CONTROL MESSAGE");
        page.addView(testMessageButton);

        stopButton = new Button(this);
        stopButton.setText("STOP LOCATION TRACKING");
        stopButton.setEnabled(false);
        page.addView(stopButton);

        Button restrictionButton = new Button(this);
        restrictionButton.setText("MANAGE SPEED RESTRICTIONS");
        page.addView(restrictionButton);

        Button historyButton = new Button(this);
        historyButton.setText("VIEW ARRIVAL RECORDS");
        page.addView(historyButton);

        voiceButton = new Button(this);
        voiceButton.setText("VOICE ALERTS: ON");
        page.addView(voiceButton);

        Button translogicButton = new Button(this);
        translogicButton.setText("OPEN TRANSLOGIC");
        page.addView(translogicButton);

        TextView note = new TextView(this);
        note.setText("Enter only current Engineering-authorised speed restrictions. " +
            "No overspeed comparison is made when a section restriction has not been entered. " +
            "GPS speed and station detection can be inaccurate. Gradient is a GPS estimate, " +
            "not an official gradient profile. Always obey railway instructions, signals " +
            "and operating rules.");
        note.setTextSize(12);
        note.setTextColor(Color.GRAY);
        note.setPadding(4, 18, 4, 8);
        page.addView(note);

        startButton.setOnClickListener(v -> beginJourney());
        directionButton.setOnClickListener(v -> showDirectionSelection());
        testMessageButton.setOnClickListener(v -> showTestControlMessage());
        stopButton.setOnClickListener(v -> stopTracking());
        restrictionButton.setOnClickListener(v -> showRestrictionSections());
        historyButton.setOnClickListener(v -> showArrivalHistory());

        voiceButton.setOnClickListener(v -> {
            voiceEnabled = !voiceEnabled;
            voiceButton.setText(voiceEnabled ? "VOICE ALERTS: ON" : "VOICE ALERTS: OFF");
            if (!voiceEnabled && textToSpeech != null) textToSpeech.stop();
        });

        translogicButton.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://translogic.kenyarailways.co.ke")));
            } catch (Exception e) {
                Toast.makeText(this, "Unable to open Translogic",
                    Toast.LENGTH_LONG).show();
            }
        });

        scroll.addView(page);
        setContentView(scroll);
    }

    private TextView addInfo(LinearLayout page, String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(15);
        view.setTextColor(Color.rgb(45, 55, 70));
        view.setPadding(8, 12, 8, 12);
        page.addView(view);
        return view;
    }

    private boolean hasFinePermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasCoarsePermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasAnyLocationPermission() {
        return hasFinePermission() || hasCoarsePermission();
    }

    private String restrictionKey(Station a, Station b) {
        String direction = a.routeIndex < b.routeIndex ? "NRO_EQA" : "EQA_NRO";
        int low = Math.min(a.routeIndex, b.routeIndex);
        int high = Math.max(a.routeIndex, b.routeIndex);
        return "limit_" + direction + "_" + low + "_" + high;
    }

    private String sectionName(Station a, Station b) {
        return a.code + " → " + b.code;
    }

    private void showRestrictionSections() {
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<String> keys = new ArrayList<>();

        for (int i = 0; i < ROUTE.length - 1; i++) {
            Station a = ROUTE[i], b = ROUTE[i + 1];
            labels.add(sectionName(a, b) + " (NRO → EQA)");
            keys.add(restrictionKey(a, b));
            labels.add(sectionName(b, a) + " (EQA → NRO)");
            keys.add(restrictionKey(b, a));
        }

        String[] items = labels.toArray(new String[0]);
        new AlertDialog.Builder(this)
            .setTitle("Choose section and direction")
            .setItems(items, (dialog, which) -> editRestriction(keys.get(which), items[which]))
            .setNegativeButton("CLOSE", null)
            .show();
    }

    private void editRestriction(String key, String section) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER |
            InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setHint("Engineering speed restriction (km/h)");
        input.setText(prefs.getString(key, ""));

        new AlertDialog.Builder(this)
            .setTitle("Speed restriction: " + section)
            .setMessage("Enter the authorised restriction in km/h.")
            .setView(input)
            .setPositiveButton("SAVE", (dialog, which) -> {
                String value = input.getText().toString().trim();
                try {
                    double limit = Double.parseDouble(value);
                    if (limit <= 0 || limit > 300) {
                        Toast.makeText(this, "Enter a valid positive speed",
                            Toast.LENGTH_LONG).show();
                        return;
                    }
                    prefs.edit().putString(key, value).apply();
                    updateRestrictionDisplay();
                    Toast.makeText(this, "Restriction saved", Toast.LENGTH_SHORT).show();
                } catch (NumberFormatException e) {
                    Toast.makeText(this, "Enter a valid numerical speed",
                        Toast.LENGTH_LONG).show();
                }
            })
            .setNeutralButton("CLEAR", (dialog, which) -> {
                prefs.edit().remove(key).apply();
                updateRestrictionDisplay();
            })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    private Station stationAt(int index) {
        return activeRoute.get(index);
    }

    private void beginJourney() {
        trainSo = soNumber.getText().toString().trim();
        locomotive = locomotiveNumber.getText().toString().trim();

        if (trainSo.isEmpty() || locomotive.isEmpty()) {
            Toast.makeText(this, "Enter train/SO number and locomotive number first",
                Toast.LENGTH_LONG).show();
            return;
        }

        prefs.edit().putString("so", trainSo).putString("loco", locomotive).apply();

        if (!hasAnyLocationPermission()) {
            requestPermissions(new String[] {
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            }, LOCATION_PERMISSION_REQUEST);
            return;
        }
        startGpsUpdates();
    }

    private void startGpsUpdates() {
        if (!hasAnyLocationPermission()) {
            statusView.setText("LOCATION PERMISSION REQUIRED");
            return;
        }

        try {
            locationManager.removeUpdates(this);
        } catch (Exception ignored) {}

        boolean gpsEnabled = false, networkEnabled = false;
        try {
            gpsEnabled = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch (Exception ignored) {}
        try {
            networkEnabled = locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Exception ignored) {}

        if (!gpsEnabled && !networkEnabled) {
            statusView.setText("TURN ON PHONE LOCATION");
            statusView.setTextColor(Color.RED);
            Toast.makeText(this, "Switch on Location in phone settings",
                Toast.LENGTH_LONG).show();
            return;
        }

        tracking = true;
        directionChosen = false;
        reverseDirection = false;
        overspeedActive = false;
        nextStationIndex = 1;
        lastGradientClass = "UNKNOWN";
        lastLocation = null;
        activeRoute.clear();
        gradientSamples.clear();

        startButton.setEnabled(false);
        stopButton.setEnabled(true);
        statusView.setText("SEARCHING FOR LOCATION...");
        statusView.setTextColor(Color.rgb(30, 90, 150));
        routeView.setText("DETECTING JOURNEY DIRECTION...");
        journeyView.setText("Journey active: " + trainSo + " | " + locomotive);
        locationView.setText("Position: waiting for first location");
        gpsView.setText("Provider: waiting");
        gradientView.setText("TRACK GRADIENT: COLLECTING LOCATION");
        gradientView.setBackgroundColor(Color.LTGRAY);
        nextStationView.setText("Waiting for direction detection");
        updateRestrictionDisplay();

        boolean requested = false;

        if (gpsEnabled && hasFinePermission()) {
            try {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER,
                    2000L, 0f, this, Looper.getMainLooper());
                requested = true;
            } catch (SecurityException | IllegalArgumentException ignored) {}
        }

        if (networkEnabled && hasAnyLocationPermission()) {
            try {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER,
                    3000L, 0f, this, Looper.getMainLooper());
                requested = true;
            } catch (SecurityException | IllegalArgumentException ignored) {}
        }

        if (!requested) {
            tracking = false;
            startButton.setEnabled(true);
            stopButton.setEnabled(false);
            statusView.setText("NO LOCATION PROVIDER AVAILABLE");
            statusView.setTextColor(Color.RED);
            return;
        }

        Toast.makeText(this, "Location tracking started. Waiting for location fix.",
            Toast.LENGTH_LONG).show();
    }

    private void stopTracking() {
        tracking = false;
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (Exception ignored) {}
        }
        if (startButton != null) startButton.setEnabled(true);
        if (stopButton != null) stopButton.setEnabled(false);
        if (statusView != null) {
            statusView.setText("LOCATION TRACKING STOPPED");
            statusView.setTextColor(Color.DKGRAY);
        }
        if (journeyView != null) {
            journeyView.setText("Journey stopped: " + trainSo + " | " + locomotive);
        }
    }

    private void buildActiveRoute(boolean reverse) {
        activeRoute.clear();
        if (reverse) {
            for (int i = ROUTE.length - 1; i >= 0; i--) activeRoute.add(ROUTE[i]);
        } else {
            for (Station station : ROUTE) activeRoute.add(station);
        }
    }

    private void determineDirection(Location location) {
        if (location.hasAccuracy() && location.getAccuracy() > MAX_DIRECTION_ACCURACY) {
            statusView.setText("LOCATION TOO INACCURATE FOR DIRECTION");
            return;
        }

        float[] fromNro = new float[1], fromEqa = new float[1];
        Location.distanceBetween(location.getLatitude(), location.getLongitude(),
            ROUTE[0].lat, ROUTE[0].lon, fromNro);
        Location.distanceBetween(location.getLatitude(), location.getLongitude(),
            ROUTE[ROUTE.length - 1].lat, ROUTE[ROUTE.length - 1].lon, fromEqa);

        float nearest = Math.min(fromNro[0], fromEqa[0]);
        if (nearest > ENDPOINT_DETECTION_METRES) {
            statusView.setText("WAITING NEAR NRO OR EQA TO DETECT DIRECTION");
            statusView.setTextColor(Color.rgb(180, 100, 0));
            return;
        }

        float accuracy = location.hasAccuracy() ? location.getAccuracy() : 1000f;
        if (Math.abs(fromNro[0] - fromEqa[0]) < accuracy * 2f) {
            statusView.setText("WAITING FOR A CLEARER LOCATION FIX");
            return;
        }

        reverseDirection = fromEqa[0] < fromNro[0];
        buildActiveRoute(reverseDirection);
        directionChosen = true;
        nextStationIndex = 1;
        updateDirectionLabels();
    }

    private void updateDirectionLabels() {
        String direction = reverseDirection ? "EQA → NRO" : "NRO → EQA";
        routeView.setText("DIRECTION: " + direction);
        journeyView.setText("Journey active: " + trainSo + " | " +
            locomotive + " | " + direction);
        announce(reverseDirection ? "Direction Equator to Nakuru"
            : "Direction Nakuru to Equator");
        updateStationDisplay();
        updateRestrictionDisplay();
    }

    private void showDirectionSelection() {
        if (!tracking) {
            Toast.makeText(this, "Start location tracking first",
                Toast.LENGTH_LONG).show();
            return;
        }
        if (lastLocation == null) {
            Toast.makeText(this, "Waiting for GPS location",
                Toast.LENGTH_LONG).show();
            return;
        }

        String[] directions = {"EQA → NRO", "NRO → EQA"};
        new AlertDialog.Builder(this)
            .setTitle("Select journey direction")
            .setItems(directions, (dialog, which) -> {
                boolean selectedReverse = (which == 0);
                buildActiveRoute(selectedReverse);

                int nearestIndex = 0;
                float nearestDistance = Float.MAX_VALUE;

                for (int i = 0; i < activeRoute.size(); i++) {
                    Station station = activeRoute.get(i);
                    float[] distance = new float[1];
                    Location.distanceBetween(lastLocation.getLatitude(),
                        lastLocation.getLongitude(), station.lat, station.lon, distance);
                    if (distance[0] < nearestDistance) {
                        nearestDistance = distance[0];
                        nearestIndex = i;
                    }
                }

                if (nearestDistance > 3000f) {
                    activeRoute.clear();
                    directionChosen = false;
                    routeView.setText("DIRECTION: NOT SELECTED");
                    Toast.makeText(this,
                        "GPS is more than 3 km from the known station points. Direction not selected.",
                        Toast.LENGTH_LONG).show();
                    return;
                }

                reverseDirection = selectedReverse;
                directionChosen = true;
                nextStationIndex = nearestIndex + 1;
                lastGradientClass = "UNKNOWN";
                gradientSamples.clear();
                updateDirectionLabels();
                statusView.setText("MANUAL JOURNEY DIRECTION SELECTED");
                statusView.setTextColor(Color.rgb(20, 125, 65));
            })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    private Station getNearestStation(Location location) {
        if (location == null) return null;
        Station nearest = null;
        float nearestDistance = Float.MAX_VALUE;

        for (Station station : ROUTE) {
            float[] distance = new float[1];
            Location.distanceBetween(location.getLatitude(), location.getLongitude(),
                station.lat, station.lon, distance);
            if (distance[0] < nearestDistance) {
                nearestDistance = distance[0];
                nearest = station;
            }
        }
        return nearest;
    }

    private void showTestControlMessage() {
        trainSo = soNumber.getText().toString().trim();
        locomotive = locomotiveNumber.getText().toString().trim();

        if (trainSo.isEmpty() || locomotive.isEmpty()) {
            Toast.makeText(this, "Enter train/SO and locomotive number first",
                Toast.LENGTH_LONG).show();
            return;
        }

        Station nearest = getNearestStation(lastLocation);
        String stationName = nearest == null ? "GPS station not available"
            : nearest.name + " (" + nearest.code + ")";
        String direction = directionChosen
            ? (reverseDirection ? "EQA → NRO" : "NRO → EQA")
            : "Not selected";
        String time = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss",
            Locale.getDefault()).format(new Date());

        String report = "***** TEST ONLY - NOT A REAL ARRIVAL *****" +
            "\nRAILWAY DRIVER ASSISTANT MESSAGE TEST" +
            "\nTrain/SO: " + trainSo +
            "\nLocomotive: " + locomotive +
            "\nDirection: " + direction +
            "\nNearest station: " + stationName +
            "\nTest time: " + time +
            "\n***** END OF TEST MESSAGE *****";

        new AlertDialog.Builder(this)
            .setTitle("Confirm test message")
            .setMessage(report + "\n\nThis is only a test. It will not be saved as a real arrival.")
            .setPositiveButton("CONFIRM & SHARE", (dialog, which) -> {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, report);
                startActivity(Intent.createChooser(send, "Test control message"));
            })
            .setNegativeButton("CANCEL", null)
            .show();
    }

    @Override
    public void onLocationChanged(Location location) {
        if (!tracking || location == null) return;
        lastLocation = new Location(location);

        double accuracy = location.hasAccuracy() ? location.getAccuracy() : -1;
        locationView.setText(String.format(Locale.getDefault(),
            "Position: %.6f, %.6f", location.getLatitude(), location.getLongitude()));
        gpsView.setText(accuracy >= 0
            ? String.format(Locale.getDefault(), "Provider: %s | Accuracy: ±%.0f m",
                location.getProvider(), accuracy)
            : "Provider: " + location.getProvider() + " | Accuracy: unknown");

        if (!directionChosen) {
            determineDirection(location);
            if (!directionChosen) return;
        }

        double speedKmh = location.hasSpeed() ? location.getSpeed() * 3.6 : 0.0;
        double limit = getCurrentRestriction();
        boolean overspeed = location.hasSpeed() && limit > 0 && speedKmh > limit;

        speedView.setText(String.format(Locale.getDefault(), "%.1f km/h", speedKmh));
        if (overspeed) {
            speedView.setTextColor(Color.RED);
            statusView.setText("ABOVE ENTERED SPEED RESTRICTION");
            statusView.setTextColor(Color.RED);
            if (!overspeedActive && toneGenerator != null) {
                try {
                    toneGenerator.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700);
                } catch (Exception ignored) {}
            }
        } else {
            speedView.setTextColor(Color.rgb(20, 125, 65));
            statusView.setText("LOCATION TRACKING ACTIVE");
            statusView.setTextColor(Color.rgb(20, 125, 65));
        }

        overspeedActive = overspeed;
        updateRestrictionDisplay();
        updateGradient(location);
        checkStationArrival(location);
    }

    private Station currentSectionStart() {
        if (!directionChosen || nextStationIndex <= 0 ||
                nextStationIndex >= activeRoute.size()) return null;
        return activeRoute.get(nextStationIndex - 1);
    }

    private Station currentSectionEnd() {
        if (!directionChosen || nextStationIndex <= 0 ||
                nextStationIndex >= activeRoute.size()) return null;
        return activeRoute.get(nextStationIndex);
    }

    private double getCurrentRestriction() {
        Station a = currentSectionStart(), b = currentSectionEnd();
        if (a == null || b == null) return -1;
        try {
            double limit = Double.parseDouble(prefs.getString(restrictionKey(a, b), ""));
            return limit > 0 ? limit : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private void updateRestrictionDisplay() {
        if (restrictionView == null) return;
        Station a = currentSectionStart(), b = currentSectionEnd();
        if (a == null || b == null) {
            restrictionView.setText("Current section speed restriction: NOT SELECTED");
            return;
        }
        double limit = getCurrentRestriction();
        if (limit > 0) {
            restrictionView.setText("Section " + sectionName(a, b) +
                " | Entered restriction: " + limit + " km/h");
        } else {
            restrictionView.setText("Section " + sectionName(a, b) +
                " | NO RESTRICTION ENTERED - NO SPEED COMPARISON");
        }
    }

    private void updateStationDisplay() {
        if (nextStationView == null) return;
        if (!directionChosen) {
            nextStationView.setText("Next station: waiting for direction");
        } else if (nextStationIndex < activeRoute.size()) {
            Station next = stationAt(nextStationIndex);
            nextStationView.setText("Next station: " + next.name + " (" + next.code + ")");
        } else {
            nextStationView.setText("Route completed");
        }
    }

    private void updateGradient(Location current) {
        if (!current.hasAltitude()) return;
        if (!current.hasAccuracy() || current.getAccuracy() > 35f) return;

        gradientSamples.add(new Location(current));
        while (gradientSamples.size() > 2) {
            float[] d = new float[1];
            Location.distanceBetween(gradientSamples.get(1).getLatitude(),
                gradientSamples.get(1).getLongitude(),
                current.getLatitude(), current.getLongitude(), d);
            if (d[0] > GRADIENT_WINDOW_METRES) gradientSamples.remove(0);
            else break;
        }

        if (gradientSamples.size() < 2) return;
        Location old = gradientSamples.get(0);
        float[] distance = new float[1];
        Location.distanceBetween(old.getLatitude(), old.getLongitude(),
            current.getLatitude(), current.getLongitude(), distance);
        if (distance[0] < GRADIENT_WINDOW_METRES) return;

        double grade = ((current.getAltitude() - old.getAltitude()) /
            distance[0]) * 100.0;

        String category, spoken;
        int foreground, background;
        if (grade > GRADE_DEADBAND_PERCENT) {
            category = "UPHILL";
            spoken = "Uphill gradient";
            foreground = Color.rgb(120, 65, 0);
            background = Color.rgb(255, 210, 120);
        } else if (grade < -GRADE_DEADBAND_PERCENT) {
            category = "DOWNHILL";
            spoken = "Downhill gradient";
            foreground = Color.WHITE;
            background = Color.rgb(35, 95, 180);
        } else {
            category = "LEVEL";
            spoken = "Track is nearly level";
            foreground = Color.WHITE;
            background = Color.rgb(35, 135, 75);
        }

        gradientView.setText(String.format(Locale.getDefault(),
            "TRACK: %s | EST. GRADIENT: %.2f%%", category, grade));
        gradientView.setTextColor(foreground);
        gradientView.setBackgroundColor(background);

        if (!category.equals(lastGradientClass)) {
            announce(lastGradientClass.equals("UNKNOWN")
                ? spoken : "Gradient change. " + spoken);
            lastGradientClass = category;
        }
    }

    private void announce(String message) {
        if (voiceEnabled && ttsReady && textToSpeech != null) {
            textToSpeech.speak(message, TextToSpeech.QUEUE_FLUSH,
                null, "driver_alert");
        }
    }

    private void checkStationArrival(Location current) {
        if (!directionChosen || nextStationIndex >= activeRoute.size()) return;
        if (!current.hasAccuracy() || current.getAccuracy() > MAX_ARRIVAL_ACCURACY) return;

        Station station = stationAt(nextStationIndex);
        float[] result = new float[1];
        Location.distanceBetween(current.getLatitude(), current.getLongitude(),
            station.lat, station.lon, result);

        nextStationView.setText(String.format(Locale.getDefault(),
            "Next station: %s (%s) — %.0f m away",
            station.name, station.code, result[0]));

        if (result[0] <= STATION_RADIUS_METRES) {
            nextStationIndex++;
            long gpsTime = current.getTime();
            if (gpsTime <= 0) gpsTime = System.currentTimeMillis();

            String time = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss",
                Locale.getDefault()).format(new Date(gpsTime));

            saveArrivalRecord(station, time, gpsTime,
                current.getLatitude(), current.getLongitude());
            updateStationDisplay();
            updateRestrictionDisplay();
            announce("Station detected. " + station.name);
            showArrivalConfirmation(station, time);
        }
    }

    private void saveArrivalRecord(Station station, String time, long timestamp,
            double latitude, double longitude) {
        try {
            JSONArray records = new JSONArray(prefs.getString("arrival_history", "[]"));
            JSONObject record = new JSONObject();
            record.put("train", trainSo);
            record.put("locomotive", locomotive);
            record.put("station", station.name);
            record.put("code", station.code);
            record.put("time", time);
            record.put("timestamp", timestamp);
            record.put("latitude", latitude);
            record.put("longitude", longitude);
            record.put("direction", reverseDirection ? "EQA to NRO" : "NRO to EQA");
            records.put(record);
            prefs.edit().putString("arrival_history", records.toString()).apply();
        } catch (Exception e) {
            Toast.makeText(this, "Unable to save arrival record",
                Toast.LENGTH_LONG).show();
        }
    }

    private void showArrivalConfirmation(Station station, String time) {
        String report = "Train/SO: " + trainSo +
            "\nLocomotive: " + locomotive +
            "\nDirection: " + (reverseDirection ? "EQA → NRO" : "NRO → EQA") +
            "\nStation: " + station.name + " (" + station.code + ")" +
            "\nGPS detection time: " + time;

        new AlertDialog.Builder(this)
            .setTitle("Station arrival detected")
            .setMessage(report + "\n\nConfirm before sharing this report. " +
                "The arrival has already been saved on this phone.")
            .setPositiveButton("CONFIRM & SHARE", (dialog, which) -> {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, report);
                startActivity(Intent.createChooser(send, "Share arrival report"));
            })
            .setNegativeButton("CANCEL", (dialog, which) -> dialog.dismiss())
            .setCancelable(false)
            .show();
    }

    private void showArrivalHistory() {
        try {
            JSONArray records = new JSONArray(prefs.getString("arrival_history", "[]"));
            if (records.length() == 0) {
                new AlertDialog.Builder(this).setTitle("Arrival history")
                    .setMessage("No station arrivals have been recorded yet.")
                    .setPositiveButton("CLOSE", null).show();
                return;
            }

            StringBuilder history = new StringBuilder();
            for (int i = records.length() - 1; i >= 0; i--) {
                JSONObject r = records.getJSONObject(i);
                history.append("Train/SO: ").append(r.optString("train"))
                    .append("\nLocomotive: ").append(r.optString("locomotive"))
                    .append("\nStation: ").append(r.optString("station"))
                    .append(" (").append(r.optString("code")).append(")")
                    .append("\nDirection: ").append(r.optString("direction"))
                    .append("\nGPS detection time: ").append(r.optString("time"))
                    .append("\n--------------------------\n");
            }

            ScrollView scroll = new ScrollView(this);
            TextView text = new TextView(this);
            text.setText(history.toString());
            text.setTextSize(14);
            text.setPadding(20, 20, 20, 20);
            scroll.addView(text);

            new AlertDialog.Builder(this)
                .setTitle("Saved station arrival records")
                .setView(scroll)
                .setPositiveButton("CLOSE", null)
                .setNeutralButton("SHARE HISTORY", (dialog, which) -> {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, history.toString());
                    startActivity(Intent.createChooser(send, "Share arrival history"));
                })
                .show();
        } catch (Exception e) {
            Toast.makeText(this, "Unable to read arrival history",
                Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
            String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == LOCATION_PERMISSION_REQUEST) {
            if (hasAnyLocationPermission()) startGpsUpdates();
            else Toast.makeText(this, "Allow location access to track the route",
                Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onProviderEnabled(String provider) {
        if (statusView != null && tracking) {
            statusView.setText("LOCATION PROVIDER ENABLED: " + provider);
        }
    }

    @Override
    public void onProviderDisabled(String provider) {
        if (statusView != null && tracking) {
            statusView.setText("LOCATION PROVIDER DISABLED: " + provider);
            statusView.setTextColor(Color.RED);
        }
    }

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
        // Required for older Android versions.
    }

    @Override
    protected void onDestroy() {
        stopTracking();
        if (toneGenerator != null) toneGenerator.release();
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
        }
        super.onDestroy();
    }
}
