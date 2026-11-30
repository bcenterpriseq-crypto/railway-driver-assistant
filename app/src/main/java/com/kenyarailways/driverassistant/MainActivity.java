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
import android.os.Bundle;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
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
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity implements LocationListener {
    private static final int LOCATION_PERMISSION_REQUEST = 41;
    private static final double OVERSPEED_KMH = 20.0;
    private static final float STATION_RADIUS_METRES = 250f;
    private static final float GRADIENT_WINDOW_METRES = 500f;
    // A small dead-band reduces false gradient changes caused by GPS altitude noise.
    private static final double GRADE_DEADBAND_PERCENT = 0.5;

    private EditText soNumber.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
    private TextView speedView, statusView, locationView, nextStationView, gpsView, journeyView, gradientView;
    private Button startButton, stopButton, voiceButton;
    private LocationManager locationManager;
    private boolean tracking = false;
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

    // User-recorded GPSLogger waypoints, 29 Nov 2026. Rongai is excluded.
    private static final Station[] ROUTE = new Station[] {
        new Station("Nakuru", "NRO", -0.2834967, 36.0776333),
        new Station("Menengai", "MNG", -0.2046750, 35.9650750),
        new Station("Visoi", "VSO", -0.1089067, 35.7987583),
        new Station("Sabatia", "SBT", -0.0279683, 35.7445383),
        new Station("Maji Mazuri", "MZR", -0.0118517, 35.6935067),
        new Station("Makutano", "MTN", -0.0618800, 35.6538783),
        new Station("Equator", "EQA", -0.0004050, 35.5696150)
    };

    private static class Station {
        final String name, code;
        final double lat, lon;
        Station(String name, String code, double lat, double lon) {
            this.name = name; this.code = code; this.lat = lat; this.lon = lon;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        toneGenerator = new ToneGenerator(AudioManager.STREAM_ALARM, 85);
        textToSpeech = new TextToSpeech(this, result -> {
            if (result == TextToSpeech.SUCCESS) {
                int language = textToSpeech.setLanguage(Locale.UK);
                ttsReady = language != TextToSpeech.LANG_MISSING_DATA
                    && language != TextToSpeech.LANG_NOT_SUPPORTED;
            }
        });
        buildScreen();
        SharedPreferences prefs = getSharedPreferences("driver_journey", MODE_PRIVATE);
        soNumber.setText(prefs.getString("so", ""));
        locomotiveNumber.setText(prefs.getString("loco", ""));
        updateStationDisplay();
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

        TextView routeTitle = new TextView(this);
        routeTitle.setText("NAKURU (NRO)  →  EQUATOR (EQA)");
        routeTitle.setTextColor(Color.rgb(30, 80, 130));
        routeTitle.setTextSize(17);
        routeTitle.setGravity(Gravity.CENTER);
        routeTitle.setPadding(0, 0, 0, 18);
        page.addView(routeTitle);

        soNumber = new EditText(this);
        soNumber.setSingleLine(true);
        soNumber.setHint("Enter SO / Train Number");
        soNumber.setInputType(2);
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

        statusView = new TextView(this);
        statusView.setText("GPS NOT STARTED");
        statusView.setTextSize(18);
        statusView.setGravity(Gravity.CENTER);
        statusView.setTextColor(Color.DKGRAY);
        statusView.setPadding(0, 0, 0, 16);
        page.addView(statusView);

        TextView threshold = new TextView(this);
        threshold.setText("Overspeed alert threshold: 20 km/h");
        threshold.setTextSize(14);
        threshold.setGravity(Gravity.CENTER);
        threshold.setTextColor(Color.DKGRAY);
        page.addView(threshold);

        gradientView = new TextView(this);
        gradientView.setText("TRACK GRADIENT: WAITING FOR GPS");
        gradientView.setTextSize(20);
        gradientView.setGravity(Gravity.CENTER);
        gradientView.setTextColor(Color.DKGRAY);
        gradientView.setBackgroundColor(Color.LTGRAY);
        gradientView.setPadding(12, 20, 12, 20);
        page.addView(gradientView);

        locationView = addInfo(page, "GPS position: waiting");
        gpsView = addInfo(page, "GPS accuracy: --");
        journeyView = addInfo(page, "Journey: not started");
        nextStationView = addInfo(page, "Next station: Menengai (MNG)");

        startButton = new Button(this);
        startButton.setText("START NRO – EQA JOURNEY");
        page.addView(startButton);

        stopButton = new Button(this);
        stopButton.setText("STOP GPS TRACKING");
        stopButton.setEnabled(false);
        page.addView(stopButton);

        voiceButton = new Button(this);
        voiceButton.setText("VOICE ALERTS: ON");
        page.addView(voiceButton);

        Button translogicButton = new Button(this);
        translogicButton.setText("OPEN TRANSLOGIC");
        page.addView(translogicButton);

        TextView note = new TextView(this);
        note.setText("Gradient is an estimate from GPS altitude over a rolling 500 m section. GPS altitude can be inaccurate; this is not an official gradient profile or a driving instruction. The 20 km/h alert is a user-set warning only. Always obey current authorised speed restrictions, signals and railway operating rules.");
        note.setTextSize(12);
        note.setTextColor(Color.GRAY);
        note.setPadding(4, 18, 4, 8);
        page.addView(note);

        startButton.setOnClickListener(v -> beginJourney());
        stopButton.setOnClickListener(v -> stopTracking());
        voiceButton.setOnClickListener(v -> {
            voiceEnabled = !voiceEnabled;
            voiceButton.setText(voiceEnabled ? "VOICE ALERTS: ON" : "VOICE ALERTS: OFF");
            if (!voiceEnabled && textToSpeech != null) textToSpeech.stop();
        });
        translogicButton.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://translogic.kenyarailways.co.ke")));
            } catch (Exception e) {
                Toast.makeText(this, "Unable to open Translogic", Toast.LENGTH_LONG).show();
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

    private void beginJourney() {
        trainSo = soNumber.getText().toString().trim();
        locomotive = locomotiveNumber.getText().toString().trim();
        if (trainSo.isEmpty() || locomotive.isEmpty()) {
            Toast.makeText(this, "Enter train/SO number and locomotive number first", Toast.LENGTH_LONG).show();
            return;
        }
        getSharedPreferences("driver_journey", MODE_PRIVATE).edit()
            .putString("so", trainSo).putString("loco", locomotive).apply();

        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            }, LOCATION_PERMISSION_REQUEST);
            return;
        }
        startGpsUpdates();
    }

    private void startGpsUpdates() {
        try {
            if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                Toast.makeText(this, "Please switch on phone Location/GPS", Toast.LENGTH_LONG).show();
                return;
            }
            tracking = true;
            nextStationIndex = 1;
            overspeedActive = false;
            lastGradientClass = "UNKNOWN";
            gradientSamples.clear();
            startButton.setEnabled(false);
            stopButton.setEnabled(true);
            statusView.setText("GPS SEARCHING…");
            statusView.setTextColor(Color.rgb(30, 90, 150));
            journeyView.setText("Journey active: " + trainSo + " | " + locomotive + " | NRO → EQA");
            gradientView.setText("TRACK GRADIENT: COLLECTING GPS");
            gradientView.setBackgroundColor(Color.LTGRAY);
            updateStationDisplay();
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 0f, this, Looper.getMainLooper());
            Toast.makeText(this, "Journey started. Waiting for GPS fix.", Toast.LENGTH_LONG).show();
        } catch (SecurityException e) {
            Toast.makeText(this, "Location permission is required", Toast.LENGTH_LONG).show();
        }
    }

    private void stopTracking() {
        tracking = false;
        if (locationManager != null) {
            try { locationManager.removeUpdates(this); } catch (SecurityException ignored) {}
        }
        if (startButton != null) startButton.setEnabled(true);
        if (stopButton != null) stopButton.setEnabled(false);
        if (statusView != null) {
            statusView.setText("GPS STOPPED");
            statusView.setTextColor(Color.DKGRAY);
        }
        if (journeyView != null) journeyView.setText("Journey stopped: " + trainSo + " | " + locomotive);
    }

    @Override
    public void onLocationChanged(Location location) {
        if (!tracking) return;

        double speedKmh = location.hasSpeed() ? location.getSpeed() * 3.6 : 0.0;
        boolean overspeed = location.hasSpeed() && speedKmh > OVERSPEED_KMH;
        speedView.setText(String.format(Locale.getDefault(), "%.1f km/h", speedKmh));

        if (overspeed) {
            speedView.setTextColor(Color.RED);
            statusView.setText("OVERSPEED WARNING");
            statusView.setTextColor(Color.RED);
            if (!overspeedActive) {
                try { toneGenerator.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700); } catch (Exception ignored) {}
            }
        } else {
            speedView.setTextColor(Color.rgb(20, 125, 65));
            statusView.setText("GPS TRACKING ACTIVE");
            statusView.setTextColor(Color.rgb(20, 125, 65));
        }
        overspeedActive = overspeed;

        locationView.setText(String.format(Locale.getDefault(),
            "GPS position: %.6f, %.6f", location.getLatitude(), location.getLongitude()));
        gpsView.setText(String.format(Locale.getDefault(),
            "GPS accuracy: ±%.0f m", location.hasAccuracy() ? location.getAccuracy() : 0f));

        updateGradient(location);
        checkStationArrival(location);
    }

    private void updateGradient(Location current) {
        if (!current.hasAltitude() || (current.hasAccuracy() && current.getAccuracy() > 35f)) return;
        gradientSamples.add(new Location(current));

        // Keep enough samples to compare the current altitude with a point at least
        // 500 m behind it, reducing the effect of individual noisy GPS readings.
        while (gradientSamples.size() > 2) {
            float[] d = new float[1];
            Location.distanceBetween(
                gradientSamples.get(1).getLatitude(), gradientSamples.get(1).getLongitude(),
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

        double grade = ((current.getAltitude() - old.getAltitude()) / distance[0]) * 100.0;
        String category;
        String spoken;
        int foreground;
        int background;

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
            "TRACK: %s   |   EST. GRADIENT: %.2f%%", category, grade));
        gradientView.setTextColor(foreground);
        gradientView.setBackgroundColor(background);

        if (!category.equals(lastGradientClass)) {
            if (lastGradientClass.equals("UNKNOWN")) {
                announce(spoken);
            } else {
                announce("Gradient change. " + spoken);
            }
            lastGradientClass = category;
        }
    }

    private void announce(String message) {
        if (voiceEnabled && ttsReady && textToSpeech != null) {
            textToSpeech.speak(message, TextToSpeech.QUEUE_FLUSH, null, "gradient_alert");
        }
    }

    private void checkStationArrival(Location current) {
        if (nextStationIndex >= ROUTE.length) return;
        if (current.hasAccuracy() && current.getAccuracy() > 60f) return;

        Station station = ROUTE[nextStationIndex];
        float[] result = new float[1];
        Location.distanceBetween(current.getLatitude(), current.getLongitude(),
            station.lat, station.lon, result);
        nextStationView.setText(String.format(Locale.getDefault(),
            "Next station: %s (%s) — %.0f m away", station.name, station.code, result[0]));

        if (result[0] <= STATION_RADIUS_METRES) {
            nextStationIndex++;
            String time = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(new Date());
            updateStationDisplay();
            showArrivalConfirmation(station, time);
        }
    }

    private void updateStationDisplay() {
        if (nextStationView == null) return;
        if (nextStationIndex < ROUTE.length) {
            Station next = ROUTE[nextStationIndex];
            nextStationView.setText("Next station: " + next.name + " (" + next.code + ")");
        } else {
            nextStationView.setText("Route section completed: Equator (EQA)");
        }
    }

    private void showArrivalConfirmation(Station station, String time) {
        String report = "Train/SO: " + trainSo + "\nLocomotive: " + locomotive
            + "\nStation: " + station.name + " (" + station.code + ")"
            + "\nArrival time: " + time;
        new AlertDialog.Builder(this)
            .setTitle("Station arrival detected")
            .setMessage(report + "\n\nConfirm before sharing this report.")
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

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == LOCATION_PERMISSION_REQUEST) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startGpsUpdates();
            } else {
                Toast.makeText(this, "Allow precise location to track the route", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {
        if (LocationManager.GPS_PROVIDER.equals(provider) && statusView != null) {
            statusView.setText("GPS DISABLED");
            statusView.setTextColor(Color.RED);
        }
    }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}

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
