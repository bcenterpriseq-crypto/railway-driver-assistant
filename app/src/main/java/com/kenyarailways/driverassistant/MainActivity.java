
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
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.database.Cursor;

import com.kenyarailways.driverassistant.domain.Station;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int LOCATION_PERMISSION = 100;
    private static final int NOTIFICATION_PERMISSION = 102;

    private static final String PREFS = "driver_assistant_new";
    private static final String SPEED_LIMIT_KEY = "speed_limit_kmh";
    private static final String TRACKING_ENABLED_KEY = "tracking_enabled";

    private static final String TRAIN_KEY = "pending_train";
    private static final String SO_KEY = "pending_so";
    private static final String LOCO_KEY = "pending_locomotive";
    private static final String DETAILS_SAVED_KEY = "journey_details_saved";

    private JourneyDatabaseHelper database;
    private SharedPreferences prefs;

    private long journeyId = -1;
    private long pendingReasonEventId = -1;

    private int destinationIndex = -1;
    private int originIndex = -1;
    private int currentStationIndex = -1;

    private String trainNumber = "";
    private String soNumber = "";
    private String locomotiveNumber = "";

    private boolean receiverRegistered = false;
    private boolean gpsActive = false;
    private boolean detailsDialogOpen = false;
    private boolean reasonDialogOpen = false;
    private boolean journeyStartRequested = false;

    private float speedLimit = 0f;

    private String pendingControlMessage = "";

    private TextView detailsText;
    private TextView directionText;
    private TextView stationText;
    private TextView distanceText;
    private TextView speedText;
    private TextView restrictionText;
    private TextView statusText;

    private Button gpsButton;
    private Button menuButton;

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

    // -------------------------------------------------
    // GPS BROADCAST
    // -------------------------------------------------

    private final BroadcastReceiver locationReceiver =
            new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {

            if (intent == null ||
                    !RouteLocationService.ACTION_LOCATION.equals(
                            intent.getAction())) {
                return;
            }

            float speed = intent.getFloatExtra("speed", -1f);
            float accuracy = intent.getFloatExtra("accuracy", 9999f);

            double latitude = intent.getDoubleExtra("lat", 0);
            double longitude = intent.getDoubleExtra("lon", 0);

            if (speed < 0 || speed > 180 ||
                    accuracy <= 0 || accuracy > 60) {
                return;
            }

            showSpeed(speed);
            updateDistance(latitude, longitude);
        }
    };

    // -------------------------------------------------
    // SERVICE EVENT BROADCAST
    // -------------------------------------------------

    private final BroadcastReceiver eventReceiver =
            new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {

            if (intent == null ||
                    !RouteLocationService.ACTION_EVENT.equals(
                            intent.getAction())) {
                return;
            }

            String event = intent.getStringExtra(
                    RouteLocationService.EXTRA_EVENT);

            if (event == null) {
                return;
            }

            String station = intent.getStringExtra(
                    RouteLocationService.EXTRA_STATION);

            String code = intent.getStringExtra(
                    RouteLocationService.EXTRA_STATION_CODE);

            int stationIndex = intent.getIntExtra(
                    RouteLocationService.EXTRA_STATION_INDEX, -1);

            long eventTime = intent.getLongExtra(
                    RouteLocationService.EXTRA_EVENT_TIME,
                    System.currentTimeMillis());

            long eventId = intent.getLongExtra(
                    RouteLocationService.EXTRA_EVENT_ID, -1);

            switch (event) {

                case "ORIGIN_DETECTED":

                    if (stationIndex >= 0 &&
                            stationIndex < route.size()) {

                        originIndex = stationIndex;
                        currentStationIndex = stationIndex;

                        updateDirection();

                        stationText.setText(
                                "Starting station: " +
                                        station + " (" + code + ")");

                        statusText.setText(
                                "Origin detected");

                        if (detailsAreSaved()) {
                            startJourneyWithSavedDetails();
                        } else {
                            showJourneyDetailsDialog();
                        }
                    }
                    break;

                case "JOURNEY_STARTED":

                    journeyId = intent.getLongExtra(
                            RouteLocationService.EXTRA_JOURNEY_ID, -1);

                    journeyStartRequested = false;
                    gpsActive = true;

                    prefs.edit()
                            .putBoolean(TRACKING_ENABLED_KEY, true)
                            .apply();

                    gpsButton.setText("STOP GPS TRACKING");

                    statusText.setText("Journey recording active");

                    updateDetailsDisplay();
                    loadJourneyStatus();
                    break;

                case "JOURNEY_DETAILS_REQUIRED":

                    showJourneyDetailsDialog();
                    break;

                case "JOURNEY_START_FAILED":

                    journeyStartRequested = false;

                    statusText.setText(
                            "Journey could not start. Check details.");

                    Toast.makeText(
                            MainActivity.this,
                            "Journey could not start. Check whether another journey is active.",
                            Toast.LENGTH_LONG
                    ).show();
                    break;

                case "STOP_CONFIRMED":

                    if (stationIndex >= 0) {
                        currentStationIndex = stationIndex;
                    }

                    stationText.setText(
                            "STOPPED AT: " + station + " (" + code + ")");

                    statusText.setText(
                            "Station stop confirmed · " +
                                    formatTime(eventTime));

                    loadJourneyStatus();

                    pendingReasonEventId = eventId;

                    pendingControlMessage = buildControlMessage(
                            station, code, eventTime);

                    showStopReasonDialog();
                    break;

                case "PASSAGE":

                    if (stationIndex >= 0) {
                        currentStationIndex = stationIndex;
                    }

                    stationText.setText(
                            "PASSING: " + station + " (" + code + ")");

                    statusText.setText("Station passage recorded");

                    loadJourneyStatus();
                    break;

                case "DEPARTURE_CONFIRMED":

                    if (stationIndex >= 0) {
                        currentStationIndex = stationIndex;
                    }

                    stationText.setText(
                            "DEPARTED: " + station + " (" + code + ")");

                    statusText.setText("Departure confirmed");

                    loadJourneyStatus();
                    break;

                case "JOURNEY_COMPLETED":

                    long completedId = intent.getLongExtra(
                            RouteLocationService.EXTRA_JOURNEY_ID,
                            journeyId);

                    stationText.setText(
                            "FINAL DESTINATION: " + station +
                                    " (" + code + ")");

                    statusText.setText(
                            "Journey completed and saved locally");

                    if (completedId > 0) {
                        showCompletedJourney(completedId);
                    }

                    journeyId = -1;
                    journeyStartRequested = false;

                    gpsActive = true;
                    gpsButton.setText("STOP GPS TRACKING");

                    prefs.edit()
                            .putBoolean(TRACKING_ENABLED_KEY, true)
                            .apply();

                    Toast.makeText(
                            MainActivity.this,
                            "Journey completed",
                            Toast.LENGTH_LONG
                    ).show();
                    break;

                case "PRIVATE_REASON_SAVED":

                    Toast.makeText(
                            MainActivity.this,
                            "Private stop reason saved",
                            Toast.LENGTH_SHORT
                    ).show();
                    break;

                case "PRIVATE_REASON_SAVE_FAILED":

                    Toast.makeText(
                            MainActivity.this,
                            "Could not save stop reason",
                            Toast.LENGTH_LONG
                    ).show();
                    break;

                default:
                    break;
            }
        }
    };

    // -------------------------------------------------
    // ACTIVITY CREATION
    // -------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        database = new JourneyDatabaseHelper(this);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        speedLimit = prefs.getFloat(SPEED_LIMIT_KEY, 0f);
        destinationIndex = prefs.getInt("destination_index", -1);

        loadSavedDetails();

        buildScreen();
        restoreActiveJourneyDisplay();

        updateDirection();
        showSpeedLimit();

        if (journeyId <= 0 && !detailsAreSaved()) {
            showJourneyDetailsDialog();
        }
    }

    // -------------------------------------------------
    // CLEAN MAIN SCREEN
    // -------------------------------------------------

    private void buildScreen() {

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.rgb(245, 247, 250));

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(18, 14, 18, 14);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = createText(
                "RAILWAY DRIVER ASSISTANT", 19);

        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(4, 8, 4, 12);

        layout.addView(title);

        detailsText = createText(
                "LOCOMOTIVE: --   TRAIN: --   SO: --", 14);

        detailsText.setTypeface(null, Typeface.BOLD);
        detailsText.setGravity(Gravity.CENTER);
        detailsText.setBackgroundColor(Color.WHITE);
        detailsText.setPadding(10, 12, 10, 12);

        layout.addView(detailsText, matchWidth());

        directionText = createText(
                "NRO → ELD", 20);

        directionText.setTypeface(null, Typeface.BOLD);
        directionText.setGravity(Gravity.CENTER);
        directionText.setPadding(4, 14, 4, 8);

        layout.addView(directionText);

        TextView nextLabel = createText(
                "NEXT STATION", 12);

        nextLabel.setTypeface(null, Typeface.BOLD);
        nextLabel.setGravity(Gravity.CENTER);

        layout.addView(nextLabel);

        stationText = createText(
                "Waiting for origin", 23);

        stationText.setTypeface(null, Typeface.BOLD);
        stationText.setGravity(Gravity.CENTER);
        stationText.setPadding(4, 3, 4, 5);

        layout.addView(stationText);

        distanceText = createText(
                "-- km", 34);

        distanceText.setTypeface(null, Typeface.BOLD);
        distanceText.setGravity(Gravity.CENTER);
        distanceText.setTextColor(Color.rgb(0, 130, 0));
        distanceText.setPadding(4, 5, 4, 10);

        layout.addView(distanceText);

        LinearLayout speedRow = new LinearLayout(this);
        speedRow.setOrientation(LinearLayout.HORIZONTAL);
        speedRow.setGravity(Gravity.CENTER);

        speedText = createText("Speed: -- km/h", 17);
        speedText.setTypeface(null, Typeface.BOLD);
        speedText.setGravity(Gravity.CENTER);

        restrictionText = createText("Limit: None", 15);
        restrictionText.setGravity(Gravity.CENTER);

        speedRow.addView(speedText,
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        speedRow.addView(restrictionText,
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        layout.addView(speedRow);

        statusText = createText(
                "Enter journey details to begin", 13);

        statusText.setGravity(Gravity.CENTER);
        statusText.setTextColor(Color.DKGRAY);
        statusText.setPadding(4, 8, 4, 10);

        layout.addView(statusText);

        gpsButton = createButton("START GPS TRACKING");
        gpsButton.setOnClickListener(v -> {

            if (gpsActive) {
                stopGpsTracking();
            } else if (!detailsAreSaved()) {
                showJourneyDetailsDialog();
            } else {
                checkLocationPermission();
            }
        });

        layout.addView(gpsButton, matchWidth());

        menuButton = createButton("MENU");
        menuButton.setOnClickListener(v -> showMenu());

        layout.addView(menuButton, matchWidth());

        scroll.addView(layout);
        setContentView(scroll);
    }

    private TextView createText(String value, int size) {

        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(Color.BLACK);
        text.setPadding(6, 5, 6, 5);

        return text;
    }

    private Button createButton(String value) {

        Button button = new Button(this);
        button.setText(value);
        button.setAllCaps(false);

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);

        params.setMargins(0, 5, 0, 5);
        button.setLayoutParams(params);

        return button;
    }

    private LinearLayout.LayoutParams matchWidth() {

        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    // -------------------------------------------------
    // MENU
    // -------------------------------------------------

    private void showMenu() {

        String[] options = {
                "Journey details",
                "Select destination",
                "Speed restriction",
                "Journey status",
                "Journey history",
                "Share Control message"
        };

        new AlertDialog.Builder(this)
                .setTitle("Menu")
                .setItems(options, (dialog, which) -> {

                    switch (which) {

                        case 0:
                            if (journeyId > 0) {
                                showCurrentJourneyDetails();
                            } else {
                                showJourneyDetailsDialog();
                            }
                            break;

                        case 1:
                            showDestinationPicker();
                            break;

                        case 2:
                            showSpeedLimitDialog();
                            break;

                        case 3:
                            showJourneyStatusDialog();
                            break;

                        case 4:
                            startActivity(new Intent(
                                    MainActivity.this,
                                    JourneyHistoryActivity.class));
                            break;

                        case 5:
                            confirmShareControl();
                            break;
                    }
                })
                .show();
    }

    private void showCurrentJourneyDetails() {

        String message =
                "Locomotive: " + locomotiveNumber + "\n" +
                "Train: " + trainNumber + "\n" +
                "SO: " + soNumber;

        new AlertDialog.Builder(this)
                .setTitle("Current journey details")
                .setMessage(message)
                .setPositiveButton("Close", null)
                .show();
    }

    // -------------------------------------------------
    // JOURNEY DETAILS
    // -------------------------------------------------

    private void loadSavedDetails() {

        trainNumber = prefs.getString(TRAIN_KEY, "");
        soNumber = prefs.getString(SO_KEY, "");
        locomotiveNumber = prefs.getString(LOCO_KEY, "");
    }

    private boolean detailsAreSaved() {

        return !trainNumber.trim().isEmpty() &&
                !soNumber.trim().isEmpty() &&
                !locomotiveNumber.trim().isEmpty();
    }

    private void updateDetailsDisplay() {

        if (detailsText == null) {
            return;
        }

        detailsText.setText(
                "LOCOMOTIVE: " + displayValue(locomotiveNumber) +
                "   TRAIN: " + displayValue(trainNumber) +
                "   SO: " + displayValue(soNumber));
    }

    private String displayValue(String value) {

        return value == null || value.trim().isEmpty()
                ? "--" : value.trim();
    }

    private void showJourneyDetailsDialog() {

        if (detailsDialogOpen || isFinishing() || journeyId > 0) {
            return;
        }

        detailsDialogOpen = true;

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(25, 8, 25, 8);

        EditText locoInput = new EditText(this);
        locoInput.setHint("Locomotive number");
        locoInput.setSingleLine(true);
        locoInput.setText(locomotiveNumber);

        EditText trainInput = new EditText(this);
        trainInput.setHint("Train number");
        trainInput.setSingleLine(true);
        trainInput.setText(trainNumber);

        EditText soInput = new EditText(this);
        soInput.setHint("SO number (e.g. G160)");
        soInput.setSingleLine(true);
        soInput.setText(soNumber);

        form.addView(locoInput);
        form.addView(trainInput);
        form.addView(soInput);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Journey details")
                .setMessage(
                        "Enter the details for your next journey.")
                .setView(form)
                .setCancelable(false)
                .setPositiveButton("Save details", null)
                .setNegativeButton("Cancel", (d, w) -> {
                    detailsDialogOpen = false;
                    statusText.setText(
                            "Journey details are required before tracking.");
                })
                .create();

        dialog.setOnShowListener(d -> {

            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                    .setOnClickListener(v -> {

                        String loco = locoInput.getText()
                                .toString().trim();

                        String train = trainInput.getText()
                                .toString().trim();

                        String so = soInput.getText()
                                .toString().trim();

                        if (loco.isEmpty() ||
                                train.isEmpty() ||
                                so.isEmpty()) {

                            Toast.makeText(
                                    this,
                                    "Enter locomotive, train and SO number",
                                    Toast.LENGTH_LONG
                            ).show();

                            return;
                        }

                        locomotiveNumber = loco;
                        trainNumber = train;
                        soNumber = so;

                        prefs.edit()
                                .putString(LOCO_KEY, loco)
                                .putString(TRAIN_KEY, train)
                                .putString(SO_KEY, so)
                                .putBoolean(DETAILS_SAVED_KEY, true)
                                .apply();

                        updateDetailsDisplay();

                        detailsDialogOpen = false;
                        dialog.dismiss();

                        if (originIndex >= 0) {
                            startJourneyWithSavedDetails();
                        } else {
                            statusText.setText(
                                    "Details saved. Start GPS tracking to detect origin.");
                        }
                    });
        });

        dialog.setOnDismissListener(d ->
                detailsDialogOpen = false);

        dialog.show();
    }

    private void startJourneyWithSavedDetails() {

        if (journeyId > 0 ||
                journeyStartRequested ||
                !detailsAreSaved() ||
                originIndex < 0) {
            return;
        }

        journeyStartRequested = true;

        Intent start = new Intent(
                this,
                RouteLocationService.class);

        start.setAction(
                RouteLocationService.ACTION_START_JOURNEY);

        start.putExtra(
                RouteLocationService.EXTRA_TRAIN,
                trainNumber);

        start.putExtra(
                RouteLocationService.EXTRA_SO,
                soNumber);

        start.putExtra(
                RouteLocationService.EXTRA_LOCOMOTIVE,
                locomotiveNumber);

        try {

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(start);
            } else {
                startService(start);
            }

            statusText.setText("Starting journey recording...");

        } catch (Exception e) {

            journeyStartRequested = false;

            statusText.setText("Could not start journey");

            Toast.makeText(
                    this,
                    "Could not start journey: " + e.getMessage(),
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    // -------------------------------------------------
    // DESTINATION
    // -------------------------------------------------

    private void showDestinationPicker() {

        String[] names = new String[route.size()];

        for (int i = 0; i < route.size(); i++) {
            names[i] = route.get(i).getName() +
                    " (" + route.get(i).getCode() + ")";
        }

        new AlertDialog.Builder(this)
                .setTitle("Select final destination")
                .setItems(names, (dialog, which) -> {

                    if (journeyId > 0) {

                        Toast.makeText(
                                this,
                                "Cannot change destination during an active journey",
                                Toast.LENGTH_LONG
                        ).show();

                        return;
                    }

                    destinationIndex = which;

                    prefs.edit()
                            .putInt("destination_index", destinationIndex)
                            .apply();

                    originIndex = -1;
                    currentStationIndex = -1;

                    updateDirection();

                    stationText.setText("Waiting for origin");
                    distanceText.setText("-- km");

                    statusText.setText(
                            "Destination saved. Start GPS tracking.");
                })
                .show();
    }

    // -------------------------------------------------
    // LOCATION PERMISSIONS
    // -------------------------------------------------

    private void checkLocationPermission() {

        if (!detailsAreSaved()) {
            showJourneyDetailsDialog();
            return;
        }

        if (destinationIndex < 0 ||
                destinationIndex >= route.size()) {

            showDestinationPicker();
            return;
        }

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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                    new String[]{
                            Manifest.permission.POST_NOTIFICATIONS
                    },
                    NOTIFICATION_PERMISSION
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
                requestCode,
                permissions,
                grantResults);

        if (requestCode == LOCATION_PERMISSION) {

            if (grantResults.length > 0 &&
                    grantResults[0] ==
                            PackageManager.PERMISSION_GRANTED) {

                checkLocationPermission();

            } else {

                Toast.makeText(
                        this,
                        "Precise location permission is required",
                        Toast.LENGTH_LONG
                ).show();
            }

        } else if (requestCode == NOTIFICATION_PERMISSION) {

            startGpsService();
        }
    }

    // -------------------------------------------------
    // GPS SERVICE CONTROL
    // -------------------------------------------------

    private void startGpsService() {

        Intent service = new Intent(
                this,
                RouteLocationService.class);

        service.putExtra(
                RouteLocationService.EXTRA_DESTINATION_INDEX,
                destinationIndex);

        try {

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(service);
            } else {
                startService(service);
            }

            gpsActive = true;

            prefs.edit()
                    .putBoolean(TRACKING_ENABLED_KEY, true)
                    .apply();

            gpsButton.setText("STOP GPS TRACKING");

            statusText.setText(
                    "GPS tracking started. Waiting for origin detection.");

        } catch (Exception e) {

            gpsActive = false;

            prefs.edit()
                    .putBoolean(TRACKING_ENABLED_KEY, false)
                    .apply();

            gpsButton.setText("START GPS TRACKING");

            statusText.setText("Could not start GPS tracking");

            Toast.makeText(
                    this,
                    "GPS service could not start: " + e.getMessage(),
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    private void requestServiceRecovery() {

        boolean shouldTrack = prefs.getBoolean(
                TRACKING_ENABLED_KEY,
                journeyId > 0
        );

        if (!shouldTrack) {
            gpsActive = false;
            gpsButton.setText("START GPS TRACKING");
            return;
        }

        if (checkSelfPermission(
                Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {

            gpsActive = false;
            gpsButton.setText("START GPS TRACKING");

            statusText.setText(
                    "Location permission required to resume tracking");

            return;
        }

        Intent service = new Intent(
                this,
                RouteLocationService.class);

        try {

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(service);
            } else {
                startService(service);
            }

            gpsActive = true;
            gpsButton.setText("STOP GPS TRACKING");

            statusText.setText(
                    journeyId > 0
                            ? "Restoring active journey..."
                            : "Restoring GPS station detection...");

        } catch (Exception e) {

            gpsActive = false;
            gpsButton.setText("START GPS TRACKING");

            statusText.setText("Could not restore GPS tracking");

            Toast.makeText(
                    this,
                    "GPS recovery failed: " + e.getMessage(),
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    private void stopGpsTracking() {

        stopService(new Intent(
                this,
                RouteLocationService.class));

        gpsActive = false;

        prefs.edit()
                .putBoolean(TRACKING_ENABLED_KEY, false)
                .apply();

        gpsButton.setText("START GPS TRACKING");

        statusText.setText(
                journeyId > 0
                        ? "GPS stopped. Unfinished journey remains saved."
                        : "GPS tracking stopped.");
    }

    // -------------------------------------------------
    // BROADCAST REGISTRATION
    // -------------------------------------------------

    @Override
    protected void onStart() {
        super.onStart();

        IntentFilter locationFilter =
                new IntentFilter(
                        RouteLocationService.ACTION_LOCATION);

        IntentFilter eventFilter =
                new IntentFilter(
                        RouteLocationService.ACTION_EVENT);

        if (Build.VERSION.SDK_INT >= 33) {

            registerReceiver(
                    locationReceiver,
                    locationFilter,
                    Context.RECEIVER_NOT_EXPORTED);

            registerReceiver(
                    eventReceiver,
                    eventFilter,
                    Context.RECEIVER_NOT_EXPORTED);

        } else {

            registerReceiver(locationReceiver, locationFilter);
            registerReceiver(eventReceiver, eventFilter);
        }

        receiverRegistered = true;

        restoreActiveJourneyDisplay();
        requestServiceRecovery();
    }

    @Override
    protected void onStop() {
        super.onStop();

        if (receiverRegistered) {

            unregisterReceiver(locationReceiver);
            unregisterReceiver(eventReceiver);

            receiverRegistered = false;
        }
    }

    // -------------------------------------------------
    // PRIVATE STOP REASON
    // -------------------------------------------------

    private void showStopReasonDialog() {

        if (reasonDialogOpen ||
                pendingReasonEventId <= 0 ||
                isFinishing()) {

            showControlConfirmationAfterReason();
            return;
        }

        reasonDialogOpen = true;

        String[] reasons = {
                "Signal",
                "Crossing / opposing train",
                "Operational instruction",
                "Passenger / loading operation",
                "Mechanical problem",
                "Waiting for clearance",
                "Other",
                "No reason entered"
        };

        new AlertDialog.Builder(this)
                .setTitle("Private stop reason")
                .setMessage(
                        "This information is stored locally and is not included in Control messages.")
                .setItems(reasons, (dialog, which) -> {

                    if (which == 6) {
                        showOtherReasonDialog();

                    } else if (which == 7) {

                        reasonDialogOpen = false;
                        pendingReasonEventId = -1;

                        showControlConfirmationAfterReason();

                    } else {

                        sendPrivateReason(reasons[which]);
                    }
                })
                .setOnCancelListener(dialog -> {

                    reasonDialogOpen = false;
                    pendingReasonEventId = -1;

                    showControlConfirmationAfterReason();
                })
                .show();
    }

    private void showOtherReasonDialog() {

        EditText input = new EditText(this);
        input.setHint("Enter stop reason");

        new AlertDialog.Builder(this)
                .setTitle("Other stop reason")
                .setView(input)
                .setPositiveButton("Save", (dialog, which) -> {

                    String reason = input.getText()
                            .toString().trim();

                    if (!reason.isEmpty()) {
                        sendPrivateReason(reason);
                    } else {
                        reasonDialogOpen = false;
                        pendingReasonEventId = -1;
                        showControlConfirmationAfterReason();
                    }
                })
                .setNegativeButton("Skip", (dialog, which) -> {

                    reasonDialogOpen = false;
                    pendingReasonEventId = -1;

                    showControlConfirmationAfterReason();
                })
                .setOnCancelListener(dialog -> {

                    reasonDialogOpen = false;
                    pendingReasonEventId = -1;

                    showControlConfirmationAfterReason();
                })
                .show();
    }

    private void sendPrivateReason(String reason) {

        if (pendingReasonEventId <= 0) {
            return;
        }

        Intent save = new Intent(
                this,
                RouteLocationService.class);

        save.setAction(
                RouteLocationService.ACTION_SAVE_PRIVATE_REASON);

        save.putExtra(
                RouteLocationService.EXTRA_EVENT_ID,
                pendingReasonEventId);

        save.putExtra("reason", reason);

        try {

            startService(save);

        } catch (Exception e) {

            Toast.makeText(
                    this,
                    "Could not send private reason to service",
                    Toast.LENGTH_LONG
            ).show();
        }

        reasonDialogOpen = false;
        pendingReasonEventId = -1;

        showControlConfirmationAfterReason();
    }

    // -------------------------------------------------
    // CONTROL MESSAGE
    // -------------------------------------------------

    private String buildControlMessage(
            String station,
            String code,
            long time) {

        String direction = "Unknown";

        if (originIndex >= 0 &&
                destinationIndex >= 0 &&
                originIndex < route.size() &&
                destinationIndex < route.size()) {

            direction = route.get(originIndex).getCode() +
                    " → " + route.get(destinationIndex).getCode();
        }

        return "Train/SO: " + trainNumber + " / " + soNumber + "\n" +
                "Locomotive: " + locomotiveNumber + "\n" +
                "Direction: " + direction + "\n" +
                "Station: " + station + " (" + code + ")\n" +
                "GPS detection time: " + formatTime(time);
    }

    private void showControlConfirmationAfterReason() {

        if (pendingControlMessage == null ||
                pendingControlMessage.trim().isEmpty() ||
                isFinishing()) {
            return;
        }

        final String messageToShare = pendingControlMessage;

        new AlertDialog.Builder(this)
                .setTitle("Control message")
                .setMessage(messageToShare)
                .setPositiveButton("Share", (dialog, which) ->
                        shareText(messageToShare))
                .setNegativeButton("Cancel", null)
                .show();

        pendingControlMessage = "";
    }

    private void confirmShareControl() {

        if (pendingControlMessage == null ||
                pendingControlMessage.trim().isEmpty()) {

            Toast.makeText(
                    this,
                    "No Control message available",
                    Toast.LENGTH_SHORT
            ).show();

            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Confirm Control message")
                .setMessage(pendingControlMessage)
                .setPositiveButton("Share", (dialog, which) ->
                        shareText(pendingControlMessage))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void shareText(String message) {

        if (message == null || message.trim().isEmpty()) {
            return;
        }

        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, message);

        startActivity(Intent.createChooser(
                share,
                "Share Control message"));
    }

    // -------------------------------------------------
    // SPEED RESTRICTION
    // -------------------------------------------------

    private void showSpeedLimitDialog() {

        EditText input = new EditText(this);

        input.setHint("Restriction in km/h (0 = none)");

        input.setInputType(
                android.text.InputType.TYPE_CLASS_NUMBER |
                        android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);

        input.setText(
                speedLimit > 0
                        ? String.valueOf(speedLimit)
                        : "");

        new AlertDialog.Builder(this)
                .setTitle("Speed restriction")
                .setMessage(
                        "Enter the current permitted speed in km/h.")
                .setView(input)
                .setPositiveButton("Save", (dialog, which) -> {

                    try {

                        String entered = input.getText()
                                .toString().trim();

                        float value = entered.isEmpty()
                                ? 0f
                                : Float.parseFloat(entered);

                        if (value < 0 || value > 180) {

                            Toast.makeText(
                                    this,
                                    "Enter a value from 0 to 180 km/h",
                                    Toast.LENGTH_LONG
                            ).show();

                            return;
                        }

                        speedLimit = value;

                        prefs.edit()
                                .putFloat(SPEED_LIMIT_KEY, speedLimit)
                                .apply();

                        showSpeedLimit();

                    } catch (Exception e) {

                        Toast.makeText(
                                this,
                                "Invalid speed restriction",
                                Toast.LENGTH_LONG
                        ).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showSpeedLimit() {

        if (restrictionText == null) {
            return;
        }

        if (speedLimit <= 0) {
            restrictionText.setText("Limit: None");
        } else {
            restrictionText.setText(
                    "Limit: " + speedLimit + " km/h");
        }
    }

    private void showSpeed(float speed) {

        speedText.setText(String.format(
                Locale.getDefault(),
                "Speed: %.1f km/h",
                speed));

        if (speedLimit <= 0) {
            speedText.setTextColor(Color.DKGRAY);
        } else if (speed > speedLimit) {
            speedText.setTextColor(Color.RED);
        } else {
            speedText.setTextColor(Color.rgb(0, 130, 0));
        }
    }

    // -------------------------------------------------
    // DISTANCE TO NEXT STATION
    // -------------------------------------------------

    private void updateDistance(
            double latitude,
            double longitude) {

        if (route.isEmpty()) {
            return;
        }

        int direction = getTravelDirection();

        if (direction == 0) {

            int nearest = findNearestStation(
                    latitude, longitude);

            if (nearest >= 0) {

                Station station = route.get(nearest);

                stationText.setText(
                        station.getName() +
                                " (" + station.getCode() + ")");

                double distance = distanceMetres(
                        latitude,
                        longitude,
                        station.getLatitude(),
                        station.getLongitude());

                showDistance(distance);
            }

            return;
        }

        int nextIndex;

        if (currentStationIndex < 0) {
            nextIndex = originIndex;
        } else {
            nextIndex = currentStationIndex + direction;
        }

        if (nextIndex < 0 || nextIndex >= route.size()) {
            stationText.setText("Final destination");
            distanceText.setText("Destination reached");
            return;
        }

        Station next = route.get(nextIndex);

        double distance = distanceMetres(
                latitude,
                longitude,
                next.getLatitude(),
                next.getLongitude());

        stationText.setText(
                next.getName() + " (" + next.getCode() + ")");

        showDistance(distance);
    }

    private void showDistance(double metres) {

        if (metres < 1000) {

            distanceText.setText(String.format(
                    Locale.getDefault(),
                    "%.0f m",
                    metres));

        } else {

            distanceText.setText(String.format(
                    Locale.getDefault(),
                    "%.1f km",
                    metres / 1000.0));
        }

        if (metres > 5000) {
            distanceText.setTextColor(Color.rgb(0, 130, 0));
        } else if (metres > 1000) {
            distanceText.setTextColor(Color.rgb(190, 130, 0));
        } else {
            distanceText.setTextColor(Color.RED);
        }
    }

    private int getTravelDirection() {

        if (originIndex < 0 ||
                destinationIndex < 0 ||
                originIndex == destinationIndex) {
            return 0;
        }

        return destinationIndex > originIndex ? 1 : -1;
    }

    private int findNearestStation(
            double latitude,
            double longitude) {

        int nearestIndex = -1;
        double nearestDistance = Double.MAX_VALUE;

        for (int i = 0; i < route.size(); i++) {

            Station station = route.get(i);

            double distance = distanceMetres(
                    latitude,
                    longitude,
                    station.getLatitude(),
                    station.getLongitude());

            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearestIndex = i;
            }
        }

        return nearestIndex;
    }

    private double distanceMetres(
            double lat1,
            double lon1,
            double lat2,
            double lon2) {

        final double earthRadius = 6371000.0;

        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);

        double a =
                Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(lat1)) *
                        Math.cos(Math.toRadians(lat2)) *
                        Math.sin(dLon / 2) *
                        Math.sin(dLon / 2);

        a = Math.max(0.0, Math.min(1.0, a));

        double c = 2 * Math.atan2(
                Math.sqrt(a),
                Math.sqrt(1 - a));

        return earthRadius * c;
    }

    // -------------------------------------------------
    // RESTORE ACTIVE JOURNEY
    // -------------------------------------------------

    private void restoreActiveJourneyDisplay() {

        Cursor cursor = database.getActiveJourney();

        try {

            if (!cursor.moveToFirst()) {

                journeyId = -1;

                if (journeyStatusTextExists()) {
                    // No active journey.
                }

                updateDetailsDisplay();
                return;
            }

            journeyId = cursor.getLong(0);

            trainNumber = safe(cursor.getString(1));
            soNumber = safe(cursor.getString(2));
            locomotiveNumber = safe(cursor.getString(3));

            prefs.edit()
                    .putString(TRAIN_KEY, trainNumber)
                    .putString(SO_KEY, soNumber)
                    .putString(LOCO_KEY, locomotiveNumber)
                    .putBoolean(DETAILS_SAVED_KEY, true)
                    .apply();

            originIndex = findStationIndex(
                    safe(cursor.getString(5)));

            destinationIndex = findStationIndex(
                    safe(cursor.getString(7)));

            currentStationIndex = originIndex;

            if (destinationIndex >= 0) {
                prefs.edit()
                        .putInt("destination_index", destinationIndex)
                        .apply();
            }

            directionText.setText(
                    "Direction: " + safe(cursor.getString(8)));

            updateDetailsDisplay();

            loadJourneyStatus();

        } finally {
            cursor.close();
        }
    }

    private boolean journeyStatusTextExists() {
        return true;
    }

    // -------------------------------------------------
    // JOURNEY STATUS
    // -------------------------------------------------

    private void loadJourneyStatus() {

        if (journeyId <= 0) {
            return;
        }

        loadJourneyStatus(journeyId, "ACTIVE");
    }

    private void loadJourneyStatus(
            long id,
            String journeyState) {

        if (id <= 0) {
            return;
        }

        Cursor cursor = database.getStationEvents(id);

        StringBuilder text = new StringBuilder(
                "Journey Status: " + journeyState + "\n\n");

        try {

            while (cursor.moveToNext()) {

                String eventType = safe(cursor.getString(1));
                String station = safe(cursor.getString(2));
                String code = safe(cursor.getString(3));

                long arrival = cursor.getLong(4);
                long departure = cursor.getLong(5);
                long waiting = cursor.getLong(6);
                String privateReason = safe(cursor.getString(7));

                text.append(station)
                        .append(" (")
                        .append(code)
                        .append(") - ")
                        .append(eventType)
                        .append(" @ ")
                        .append(formatTime(arrival));

                if (departure > 0) {

                    text.append("\nDeparture: ")
                            .append(formatTime(departure))
                            .append(" | Waiting: ")
                            .append(formatDuration(waiting));
                }

                if (!privateReason.isEmpty()) {
                    text.append("\nPrivate reason: ")
                            .append(privateReason);
                }

                text.append("\n\n");

                int index = findStationIndex(code);

                if (index >= 0) {
                    currentStationIndex = index;
                }
            }

        } finally {
            cursor.close();
        }

        // Status is displayed only when requested from the Menu.
        lastJourneyStatus = text.toString();
    }

    private String lastJourneyStatus =
            "No journey status available.";

    private void showJourneyStatusDialog() {

        if (journeyId > 0) {
            loadJourneyStatus();
        }

        new AlertDialog.Builder(this)
                .setTitle("Journey Status")
                .setMessage(lastJourneyStatus)
                .setPositiveButton("Close", null)
                .show();
    }

    private void showCompletedJourney(long id) {

        loadJourneyStatus(id, "COMPLETED");

        new AlertDialog.Builder(this)
                .setTitle("Completed journey")
                .setMessage(lastJourneyStatus)
                .setPositiveButton("Close", null)
                .show();
    }

    // -------------------------------------------------
    // GENERAL HELPERS
    // -------------------------------------------------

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

    private void updateDirection() {

        if (originIndex >= 0 &&
                destinationIndex >= 0 &&
                originIndex < route.size() &&
                destinationIndex < route.size()) {

            directionText.setText(
                    route.get(originIndex).getCode() +
                            " → " +
                            route.get(destinationIndex).getCode());

        } else if (destinationIndex >= 0 &&
                destinationIndex < route.size()) {

            directionText.setText(
                    "Destination: " +
                            route.get(destinationIndex).getCode());

        } else {

            directionText.setText("Direction: --");
        }
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String formatTime(long time) {

        if (time <= 0) {
            return "--";
        }

        return new SimpleDateFormat(
                "dd/MM/yyyy HH:mm:ss",
                Locale.getDefault()
        ).format(new Date(time));
    }

    private String formatDuration(long millis) {

        if (millis <= 0) {
            return "0m";
        }

        long minutes = millis / 60000;
        long hours = minutes / 60;

        minutes %= 60;

        if (hours > 0) {
            return hours + "h " + minutes + "m";
        }

        return minutes + "m";
    }
}
