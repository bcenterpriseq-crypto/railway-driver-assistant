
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
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.kenyarailways.driverassistant.domain.Station;
import com.kenyarailways.driverassistant.domain.StationDetector;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int LOCATION_PERMISSION = 100;
    private static final String PREFS = "driver_assistant_new";

    private static final String ACTION_LOCATION =
            "com.kenyarailways.driverassistant.LOCATION";

    private final List<Station> route = Arrays.asList(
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
    );

    private StationDetector detector;
    private JourneyDatabaseHelper database;

    private long journeyId = -1;
    private long lastArrivalTime = 0;
    private String lastArrivalStationCode = "";

    private TextView statusText;
    private TextView stationText;
    private TextView distanceText;
    private TextView speedText;
    private TextView directionText;
    private TextView arrivalText;
    private TextView controlText;

    private Button destinationButton;
    private Button gpsButton;
    private Button shareButton;
    private Button historyButton;

    private int destinationIndex = -1;
    private int originIndex = -1;

    private boolean receiverRegistered = false;
    private boolean journeySaved = false;

    private final BroadcastReceiver locationReceiver =
            new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {

            if (intent == null ||
                    !ACTION_LOCATION.equals(intent.getAction())) {
                return;
            }

            double lat = intent.getDoubleExtra("lat", 0);
            double lon = intent.getDoubleExtra("lon", 0);

            float accuracy =
                    intent.getFloatExtra("accuracy", 9999);

            float speed =
                    intent.getFloatExtra("speed", -1);

            long time =
                    intent.getLongExtra(
                            "time",
                            System.currentTimeMillis()
                    );

            processLocation(lat, lon, accuracy, speed, time);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        database = new JourneyDatabaseHelper(this);
        detector = new StationDetector(route);

        buildScreen();

        SharedPreferences prefs =
                getSharedPreferences(PREFS, MODE_PRIVATE);

        destinationIndex =
                prefs.getInt("destination_index", -1);

        if (destinationIndex >= 0 &&
                destinationIndex < route.size()) {

            detector.setDestination(destinationIndex);

            destinationButton.setText(
                    "Destination: " +
                    route.get(destinationIndex).getName()
            );
        }

        updateDirection();

        if (destinationIndex < 0) {
            showDestinationPicker();
        }
    }

    // SCREEN

    private void buildScreen() {

        ScrollView scroll = new ScrollView(this);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24, 24, 24, 24);
        layout.setBackgroundColor(Color.rgb(245, 247, 250));

        TextView title = new TextView(this);
        title.setText("RAILWAY DRIVER ASSISTANT");
        title.setTextSize(23);
        title.setTextColor(Color.BLACK);
        title.setGravity(Gravity.CENTER);
        title.setPadding(5, 20, 5, 25);
        title.setTypeface(null, 1);

        layout.addView(title);

        directionText = createText("Direction: Not selected", 18);
        stationText = createText("Next station: --", 22);
        distanceText = createText("Distance: --", 20);
        speedText = createText("Speed: -- km/h", 20);
        statusText = createText("Waiting for destination", 18);
        arrivalText = createText("Arrival: --", 16);
        controlText = createText("Control message: --", 15);

        layout.addView(directionText);
        layout.addView(stationText);
        layout.addView(distanceText);
        layout.addView(speedText);
        layout.addView(statusText);
        layout.addView(arrivalText);
        layout.addView(controlText);

        destinationButton = createButton("Select destination");
        gpsButton = createButton("START GPS TRACKING");
        shareButton = createButton("SHARE CONTROL MESSAGE");
        historyButton = createButton("JOURNEY HISTORY");

        layout.addView(destinationButton);
        layout.addView(gpsButton);
        layout.addView(shareButton);
        layout.addView(historyButton);

        destinationButton.setOnClickListener(v ->
                showDestinationPicker()
        );

        gpsButton.setOnClickListener(v ->
                checkLocationPermission()
        );

        shareButton.setOnClickListener(v ->
                shareControlMessage()
        );

        historyButton.setOnClickListener(v -> {
            Intent intent = new Intent(
                    MainActivity.this,
                    JourneyHistoryActivity.class
            );
            startActivity(intent);
        });

        scroll.addView(layout);
        setContentView(scroll);
    }

    private TextView createText(String value, int size) {

        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(Color.BLACK);
        text.setPadding(10, 15, 10, 15);

        return text;
    }

    private Button createButton(String value) {

        Button button = new Button(this);
        button.setText(value);
        button.setAllCaps(false);

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                );

        params.setMargins(0, 12, 0, 12);
        button.setLayoutParams(params);

        return button;
    }

    // DESTINATION

    private void showDestinationPicker() {

        String[] names = new String[route.size()];

        for (int i = 0; i < route.size(); i++) {

            Station station = route.get(i);

            names[i] =
                    station.getName() +
                    " (" + station.getCode() + ")";
        }

        new AlertDialog.Builder(this)
                .setTitle("Select final destination")
                .setItems(names, (dialog, which) -> {

                    destinationIndex = which;

                    detector = new StationDetector(route);
                    detector.setDestination(destinationIndex);

                    originIndex = -1;
                    journeyId = -1;
                    journeySaved = false;
                    lastArrivalTime = 0;
                    lastArrivalStationCode = "";

                    getSharedPreferences(PREFS, MODE_PRIVATE)
                            .edit()
                            .putInt("destination_index", destinationIndex)
                            .apply();

                    destinationButton.setText(
                            "Destination: " +
                            route.get(which).getName()
                    );

                    stationText.setText(
                            "Next station: Detecting origin"
                    );

                    distanceText.setText("Distance: --");
                    arrivalText.setText("Arrival: --");
                    controlText.setText("Control message: --");

                    statusText.setText(
                            "Waiting to detect starting station"
                    );

                    updateDirection();
                })
                .show();
    }

    // GPS PERMISSIONS

    private void checkLocationPermission() {

        if (checkSelfPermission(
                Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                    new String[]{
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                    },
                    LOCATION_PERMISSION
            );

            return;
        }

        startGpsService();
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults) {

        super.onRequestPermissionsResult(
                requestCode, permissions, grantResults
        );

        if (requestCode == LOCATION_PERMISSION) {

            if (grantResults.length > 0 &&
                    grantResults[0] ==
                            PackageManager.PERMISSION_GRANTED) {

                startGpsService();

            } else {

                Toast.makeText(
                        this,
                        "Precise location permission is required",
                        Toast.LENGTH_LONG
                ).show();
            }
        }
    }

    private void startGpsService() {

        if (destinationIndex < 0) {
            showDestinationPicker();
            return;
        }

        Intent service =
                new Intent(this, RouteLocationService.class);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(service);
        } else {
            startService(service);
        }

        gpsButton.setText("GPS TRACKING ACTIVE");
        statusText.setText("Waiting for GPS readings");
    }

    @Override
    protected void onStart() {
        super.onStart();

        IntentFilter filter =
                new IntentFilter(ACTION_LOCATION);

        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(
                    locationReceiver,
                    filter,
                    Context.RECEIVER_NOT_EXPORTED
            );
        } else {
            registerReceiver(locationReceiver, filter);
        }

        receiverRegistered = true;
    }

    @Override
    protected void onStop() {
        super.onStop();

        if (receiverRegistered) {
            unregisterReceiver(locationReceiver);
            receiverRegistered = false;
        }
    }

    // GPS PROCESSING AND DATABASE SAVING

    private void processLocation(
            double lat,
            double lon,
            float accuracy,
            float speed,
            long time) {

        if (accuracy <= 0 || accuracy > 60) {
            statusText.setText("GPS accuracy too low");
            return;
        }

        if (speed < 0 || speed > 180) {
            statusText.setText("GPS speed unavailable or invalid");
            return;
        }

        speedText.setText(
                String.format(
                        Locale.getDefault(),
                        "Speed: %.1f km/h",
                        speed
                )
        );

        if (destinationIndex < 0) {
            statusText.setText("Select destination first");
            return;
        }

        StationDetector.Result result =
                detector.process(lat, lon, speed, time);

        statusText.setText(result.status);

        if (result.event == StationDetector.Event.ORIGIN_DETECTED) {

            handleOriginDetected(result, time, lat, lon);
            return;
        }

        if (result.station != null) {

            stationText.setText(
                    "Next station: " +
                    result.station.getName() +
                    " (" + result.station.getCode() + ")"
            );

            distanceText.setText(
                    String.format(
                            Locale.getDefault(),
                            "Distance to station zone: %.0f m",
                            result.distanceToEntranceM
                    )
            );
        }

        switch (result.event) {

            case STOP_CONFIRMED:
                handleStationArrival(result, lat, lon);
                break;

            case PASSAGE:
                handlePassage(result, time, lat, lon);
                updateNextStation();
                break;

            case DEPARTURE_CONFIRMED:
                handleDeparture(result, time, lat, lon);
                updateNextStation();

                if (detector.getNextStationIndex() < 0) {
                    statusText.setText("Route completed");
                }
                break;

            default:
                break;
        }
    }

    private void handleOriginDetected(
            StationDetector.Result result,
            long time,
            double lat,
            double lon) {

        originIndex = result.stationIndex;

        Station origin = result.station;
        Station destination = route.get(destinationIndex);

        String direction =
                origin.getCode() + " → " + destination.getCode();

        journeyId = database.startJourney(
                "Not entered",
                "Not entered",
                "Not entered",
                origin.getName(),
                origin.getCode(),
                destination.getName(),
                destination.getCode(),
                direction,
                time
        );

        if (journeyId > 0) {

            journeySaved = true;

            database.addStationEvent(
                    journeyId,
                    "STARTING STATION",
                    origin.getName(),
                    origin.getCode(),
                    time,
                    lat,
                    lon
            );

            Toast.makeText(
                    this,
                    "Journey saved on this phone",
                    Toast.LENGTH_LONG
            ).show();

        } else {

            journeySaved = false;

            Toast.makeText(
                    this,
                    "Could not save journey",
                    Toast.LENGTH_LONG
            ).show();
        }

        updateDirection();

        stationText.setText(
                "Starting station: " +
                origin.getName() +
                " (" + origin.getCode() + ")"
        );

        distanceText.setText("Distance: Calculating");

        statusText.setText(
                "Starting station detected. Waiting for departure."
        );
    }

    private void handleStationArrival(
            StationDetector.Result result,
            double lat,
            double lon) {

        Station station = result.station;
        long arrival = result.arrivalTime;

        arrivalText.setText(
                "Arrival: " + formatTime(arrival)
        );

        controlText.setText(
                buildControlMessage(station, arrival)
        );

        if (journeySaved && journeyId > 0) {

            database.addStationEvent(
                    journeyId,
                    "STOP ARRIVAL",
                    station.getName(),
                    station.getCode(),
                    arrival,
                    lat,
                    lon
            );

            lastArrivalTime = arrival;
            lastArrivalStationCode = station.getCode();
        }

        if (result.stationIndex == destinationIndex) {

            stationText.setText(
                    "FINAL DESTINATION: " +
                    station.getName() +
                    " (" + station.getCode() + ")"
            );

            statusText.setText(
                    "Final destination stop confirmed"
            );

            if (journeySaved && journeyId > 0) {
                database.finishJourney(journeyId, arrival);
                journeySaved = false;
            }

            Toast.makeText(
                    this,
                    "Journey completed and saved",
                    Toast.LENGTH_LONG
            ).show();

        } else {

            stationText.setText(
                    "Stopped at: " +
                    station.getName() +
                    " (" + station.getCode() + ")"
            );

            Toast.makeText(
                    this,
                    "STOP CONFIRMED: " + station.getName(),
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    private void handlePassage(
            StationDetector.Result result,
            long time,
            double lat,
            double lon) {

        Station station = result.station;

        if (journeySaved && journeyId > 0) {

            database.addStationEvent(
                    journeyId,
                    "PASSAGE",
                    station.getName(),
                    station.getCode(),
                    time,
                    lat,
                    lon
            );
        }

        Toast.makeText(
                this,
                "PASSING TRAIN: " + station.getName(),
                Toast.LENGTH_SHORT
        ).show();
    }

    private void handleDeparture(
            StationDetector.Result result,
            long time,
            double lat,
            double lon) {

        Station station = result.station;

        if (journeySaved && journeyId > 0) {

            if (result.stationIndex == originIndex) {

                database.addStationEvent(
                        journeyId,
                        "ORIGIN DEPARTURE",
                        station.getName(),
                        station.getCode(),
                        time,
                        lat,
                        lon
                );

            } else if (lastArrivalTime > 0 &&
                    station.getCode().equals(lastArrivalStationCode)) {

                database.recordDeparture(
                        journeyId,
                        station.getCode(),
                        lastArrivalTime,
                        time
                );

                lastArrivalTime = 0;
                lastArrivalStationCode = "";
            }
        }

        Toast.makeText(
                this,
                "Departure confirmed from " + station.getName(),
                Toast.LENGTH_SHORT
        ).show();
    }

    // DISPLAY

    private void updateNextStation() {

        int index = detector.getNextStationIndex();

        if (index >= 0 && index < route.size()) {

            Station next = route.get(index);

            stationText.setText(
                    "Next station: " +
                    next.getName() +
                    " (" + next.getCode() + ")"
            );

            distanceText.setText("Distance: Calculating");

        } else {

            stationText.setText("Route completed");
            distanceText.setText("Distance: --");
        }
    }

    private void updateDirection() {

        if (originIndex < 0 ||
                destinationIndex < 0 ||
                originIndex >= route.size()) {

            directionText.setText(
                    "Direction: Waiting for origin"
            );

            return;
        }

        directionText.setText(
                "Direction: " +
                route.get(originIndex).getCode() +
                " → " +
                route.get(destinationIndex).getCode()
        );
    }

    // CONTROL MESSAGE

    private String buildControlMessage(
            Station station,
            long time) {

        String direction = "Unknown";

        if (originIndex >= 0 && destinationIndex >= 0) {

            direction =
                    route.get(originIndex).getCode() +
                    " → " +
                    route.get(destinationIndex).getCode();
        }

        return "Train/SO: Not entered\n" +
                "Locomotive: Not entered\n" +
                "Direction: " + direction + "\n" +
                "Station: " + station.getName() +
                " (" + station.getCode() + ")\n" +
                "GPS detection time: " + formatTime(time);
    }

    private void shareControlMessage() {

        String message = controlText.getText().toString();

        if (message.equals("Control message: --")) {

            Toast.makeText(
                    this,
                    "No control message available",
                    Toast.LENGTH_SHORT
            ).show();

            return;
        }

        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, message);

        startActivity(
                Intent.createChooser(
                        share,
                        "Share control message"
                )
        );
    }

    private String formatTime(long time) {

        return new SimpleDateFormat(
                "dd/MM/yyyy HH:mm:ss",
                Locale.getDefault()
        ).format(new Date(time));
    }
}
