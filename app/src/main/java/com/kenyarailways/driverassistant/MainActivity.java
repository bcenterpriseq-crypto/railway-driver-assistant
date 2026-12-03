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
    private static final float MAX_ACCURACY_M = 60f;
    private static final float MAX_GPS_SPEED_KMH = 180f;
    private static final long STOP_CONFIRM_MS = 30000L;
    private static final long DEPARTURE_CONFIRM_MS = 10000L;
    private static final String PREFS = "driver_assistant_v3";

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

    private TextView locoView, trainView, directionView, speedView;
    private TextView restrictionView, nextView, distanceView;
    private TextView averageView, dutyView, statusView, gpsView;

    private boolean tracking = false;
    private boolean reverse = false;
    private boolean receiverRegistered = false;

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

    // Station detection state. A station is not completed merely by entering
    // the radius. The app waits to establish either a genuine stop or passage.
    private int candidateIndex = -1;
    private long candidateEntryTime = 0;
    private long lowSpeedStart = 0;
    private long movingStart = 0;
    private float closestDistanceM = Float.MAX_VALUE;
    private boolean stoppedAtCandidate = false;
    private long stationArrivalTime = 0;
    private long stationDepartureTime = 0;
    private String stationArrivalType = "";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable clockRunnable = new Runnable() {
        @Override public void run() {
            updateDutyClock();
            handler.postDelayed(this, 1000);
        }
    };

    private static class Station {
        final String name, code;
        final double lat, lon;
        Station(String name, String code, double lat, double lon) {
            this.name = name; this.code = code; this.lat = lat; this.lon = lon;
        }
    }

    private interface TextResult { void onResult(String value); }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        ration = new RationTracker(prefs);
        loadSavedDetails();
        loadRoute();
        restorePendingStation();
        buildDashboard();

        tracking = prefs.getBoolean("tracking", false);
        statusView.setText(tracking ? "STATUS: TRACKING ACTIVE" : "STATUS: NOT TRACKING");

        IntentFilter filter = new IntentFilter(RouteLocationService.ACTION_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, filter);
        }
        receiverRegistered = true;
        handler.post(clockRunnable);

        if (trainNo.isEmpty() || locoNo.isEmpty() || soNo.isEmpty()) {
            handler.postDelayed(this::startSetup, 500);
        }
        refreshDashboard();
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (RouteLocationService.ACTION_LOCATION.equals(intent.getAction())) onGps(intent);
        }
    };

    private void loadSavedDetails() {
        trainNo = prefs.getString("train_number", "");
        soNo = prefs.getString("so_number", "");
        locoNo = prefs.getString("loco", "");
        trainLength = prefs.getString("length", "");
        speedRestriction = prefs.getString("speed_restriction", "Not entered");
        dutyStart = prefs.getLong("duty_start", 0);
    }

    private void loadRoute() {
        reverse = prefs.getBoolean("reverse", false);
        active = new Station[route.length];
        for (int i = 0; i < route.length; i++) {
            active[i] = route[reverse ? route.length - 1 - i : i];
        }
        nextIndex = prefs.getInt("next_index", 1);
        if (nextIndex < 1 || nextIndex >= active.length) nextIndex = 1;
    }

    private void buildDashboard() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(18, 14, 18, 18);
        root.setBackgroundColor(Color.rgb(241,245,249));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);

        TextView title = addInfo(root, "RAILWAY DRIVER ASSISTANT");
        title.setTextSize(22);
        title.setGravity(Gravity.CENTER);
        title.setTextColor(Color.rgb(20,45,75));

        locoView = addInfo(root, "LOCOMOTIVE: --");
        trainView = addInfo(root, "TRAIN: --   SO: --");
        directionView = addInfo(root, "DIRECTION: --");
        speedView = addInfo(root, "CURRENT GPS SPEED: -- km/h");
        restrictionView = addInfo(root, "SPEED RESTRICTION: Not entered");
        nextView = addInfo(root, "NEXT STATION: Waiting");
        distanceView = addInfo(root, "-- km");
        distanceView.setTextSize(32);
        distanceView.setGravity(Gravity.CENTER);
        distanceView.setBackgroundColor(Color.WHITE);
        averageView = addInfo(root, "AVERAGE MOVING SPEED: 0.0 km/h");
        dutyView = addInfo(root, "ON-DUTY TIME: Not started");
        gpsView = addInfo(root, "GPS: Waiting for fix");
        statusView = addInfo(root, "STATUS: NOT TRACKING");

        addButton(root, "JOURNEY SETUP", v -> startSetup());
        addButton(root, "START GPS TRACKING", v -> startJourney());
        addButton(root, "MENU / OTHER CONTROLS", v -> showMenu());

        TextView warning = addInfo(root,
            "GPS station detection is an estimate, not a signalling or train-protection system. " +
            "Check records when safe. Do not operate the phone while driving.");
        warning.setTextSize(12);
        setContentView(scroll);
    }

    private TextView addInfo(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(16);
        t.setTextColor(Color.rgb(35,45,55));
        t.setPadding(8,10,8,10);
        parent.addView(t);
        return t;
    }

    private void addButton(LinearLayout parent, String text,
                           android.view.View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(listener);
        parent.addView(b);
    }

    private String val(String s) {
        return s == null || s.trim().isEmpty() ? "--" : s.trim();
    }

    private String directionText() { return reverse ? "ELD → NRO" : "NRO → ELD"; }

    private void refreshDashboard() {
        if (locoView == null) return;
        locoView.setText("LOCOMOTIVE: " + val(locoNo));
        trainView.setText("TRAIN: " + val(trainNo) + "   SO: " + val(soNo));
        directionView.setText("DIRECTION: " + directionText());
        restrictionView.setText("SPEED RESTRICTION: " + speedRestriction);
        updateNextStation();
        updateDutyClock();
    }

    // Sequential journey setup
    private void startSetup() {
        askText("1. LOCOMOTIVE NUMBER", locoNo, v -> {
            if (v.isEmpty()) { toast("Enter locomotive number."); return; }
            locoNo = v; saveDetails();
            askText("2. TRAIN NUMBER", trainNo, v2 -> {
                if (v2.isEmpty()) { toast("Enter train number."); return; }
                trainNo = v2; saveDetails();
                askText("3. SO NUMBER", soNo, v3 -> {
                    if (v3.isEmpty()) { toast("Enter SO number."); return; }
                    soNo = v3; saveDetails();
                    chooseDirection();
                });
            });
        });
    }

    private void askText(String title, String old, TextResult callback) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(old);
        new AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton("NEXT", (d,w) -> callback.onResult(input.getText().toString().trim()))
            .setNegativeButton("CANCEL", null).show();
    }

    private void chooseDirection() {
        new AlertDialog.Builder(this).setTitle("4. SELECT DIRECTION")
            .setItems(new String[]{"NRO → ELD", "ELD → NRO"}, (d,which) -> {
                reverse = which == 1;
                prefs.edit().putBoolean("reverse", reverse).putInt("next_index",1).apply();
                loadRoute();
                askText("5. TRAIN LENGTH IN METRES (OPTIONAL)", trainLength, v -> {
                    trainLength = v; saveDetails();
                    new AlertDialog.Builder(this).setTitle("DUTY")
                        .setMessage("Start your duty clock now?")
                        .setPositiveButton("START DUTY", (a,b) -> {
                            startDuty();
                            new AlertDialog.Builder(this).setTitle("Journey setup complete")
                                .setMessage("Start GPS tracking?")
                                .setPositiveButton("START", (x,y) -> startJourney())
                                .setNegativeButton("LATER", (x,y) -> refreshDashboard()).show();
                        })
                        .setNegativeButton("NOT NOW", (a,b) -> refreshDashboard()).show();
                });
            }).setNegativeButton("CANCEL", null).show();
    }

    private void saveDetails() {
        prefs.edit().putString("train_number",trainNo).putString("so_number",soNo)
            .putString("loco",locoNo).putString("length",trainLength).apply();
        refreshDashboard();
    }

    private void startDuty() {
        if (dutyStart != 0) { toast("Duty clock is already running."); return; }
        dutyStart = System.currentTimeMillis();
        prefs.edit().putLong("duty_start",dutyStart).putString("duty_train",trainNo)
            .putString("duty_so",soNo).putString("duty_loco",locoNo).apply();
        updateDutyClock();
    }

    private void endDuty() {
        if (dutyStart == 0) { toast("Duty has not started."); return; }
        long end = System.currentTimeMillis();
        String record = "Duty: " + fmt(dutyStart) + " to " + fmt(end) +
            "\nTrain: " + trainNo + " | SO: " + soNo + "\nLocomotive: " + locoNo +
            "\nTotal hours: " + String.format(Locale.getDefault(),"%.2f",(end-dutyStart)/3600000.0);
        String old = prefs.getString("duty_history","");
        prefs.edit().putString("duty_history",record+"\n\n"+old).remove("duty_start").apply();
        dutyStart = 0;
        updateDutyClock();
        new AlertDialog.Builder(this).setTitle("DUTY COMPLETED").setMessage(record)
            .setPositiveButton("OK",null).show();
    }

    private void updateDutyClock() {
        if (dutyView == null) return;
        if (dutyStart == 0) { dutyView.setText("ON-DUTY TIME: Not started"); return; }
        long s = Math.max(0,System.currentTimeMillis()-dutyStart)/1000;
        dutyView.setText(String.format(Locale.getDefault(),"ON-DUTY TIME: %02d:%02d:%02d",
            s/3600,(s/60)%60,s%60));
    }

    private String fmt(long time) {
        return new SimpleDateFormat("dd/MM/yyyy HH:mm:ss",Locale.getDefault()).format(new Date(time));
    }

    // GPS service control
    private void startJourney() {
        if (trainNo.isEmpty() || soNo.isEmpty() || locoNo.isEmpty()) {
            toast("Complete journey setup first."); startSetup(); return;
        }
        if (Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION},REQ_LOCATION);
            return;
        }
        tracking = true;
        previousLocation = null;
        prefs.edit().putBoolean("tracking",true).apply();
        Intent service = new Intent(this,RouteLocationService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service); else startService(service);
        statusView.setText("STATUS: GPS TRACKING ACTIVE");
        toast("GPS tracking started.");
    }

    private void stopTracking() {
        tracking = false;
        prefs.edit().putBoolean("tracking",false).apply();
        stopService(new Intent(this,RouteLocationService.class));
        statusView.setText("STATUS: TRACKING STOPPED");
    }

    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(requestCode,permissions,results);
        if (requestCode == REQ_LOCATION && results.length > 0 &&
            results[0] == PackageManager.PERMISSION_GRANTED) startJourney();
        else toast("Location permission is required.");
    }

    private void onGps(Intent intent) {
        if (!tracking) return;
        double lat = intent.getDoubleExtra("lat",0);
        double lon = intent.getDoubleExtra("lon",0);
        float accuracy = intent.getFloatExtra("accuracy",9999);
        float speed = intent.getFloatExtra("speed",0);
        long time = intent.getLongExtra("time",System.currentTimeMillis());

        speedView.setText(String.format(Locale.getDefault(),"CURRENT GPS SPEED: %.1f km/h",speed));
        gpsView.setText(String.format(Locale.getDefault(),"GPS ACCURACY: %.0f m",accuracy));
        if (accuracy > MAX_ACCURACY_M || speed < 0 || speed > MAX_GPS_SPEED_KMH) return;

        Location current = new Location("gps");
        current.setLatitude(lat); current.setLongitude(lon); current.setTime(time);

        if (previousLocation != null) {
            long seconds = (time-previousLocation.getTime())/1000;
            float[] dist = new float[1];
            Location.distanceBetween(previousLocation.getLatitude(),previousLocation.getLongitude(),
                lat,lon,dist);
            double km = dist[0]/1000.0;
            double maxKm = 0.15 + (MAX_GPS_SPEED_KMH*Math.max(0,seconds)/3600.0);
            if (seconds >= 1 && seconds <= 15 && km <= maxKm && speed > 2) {
                movingDistanceKm += km; movingSeconds += seconds;
            }
        }
        previousLocation = current;
        double avg = movingSeconds > 0 ? movingDistanceKm/(movingSeconds/3600.0) : 0;
        averageView.setText(String.format(Locale.getDefault(),"AVERAGE MOVING SPEED: %.1f km/h",avg));
        detectStation(lat,lon,accuracy,speed,time);
    }

    private float distanceTo(Station s,double lat,double lon) {
        float[] r = new float[1];
        Location.distanceBetween(lat,lon,s.lat,s.lon,r);
        return r[0];
    }

    private void detectStation(double lat,double lon,float accuracy,float speed,long time) {
        if (active == null || nextIndex >= active.length) {
            nextView.setText("ROUTE COMPLETED");
            distanceView.setText("0.0 km");
            return;
        }
        Station station = active[nextIndex];
        float metres = distanceTo(station,lat,lon);
        double km = metres/1000.0;

        nextView.setText("NEXT STATION: "+station.name+" ("+station.code+")");
        distanceView.setText(String.format(Locale.getDefault(),"%.1f km",km));
        distanceView.setTextColor(km>5 ? Color.rgb(0,145,0) : (km>1 ? Color.rgb(210,145,0) : Color.RED));

        if (candidateIndex == -1 && metres <= ARRIVAL_RADIUS_M) {
            candidateIndex = nextIndex;
            candidateEntryTime = time;
            closestDistanceM = metres;
            lowSpeedStart = 0;
            movingStart = 0;
            stoppedAtCandidate = false;
            persistPendingStation();
        }
        if (candidateIndex == -1) return;

        station = active[candidateIndex];
        metres = distanceTo(station,lat,lon);
        if (metres < closestDistanceM) closestDistanceM = metres;

        // A sustained low-speed period inside the station zone is treated as a stop.
        if (metres <= ARRIVAL_RADIUS_M && speed <= 2.0f) {
            if (lowSpeedStart == 0) lowSpeedStart = time;
            if (!stoppedAtCandidate && time-lowSpeedStart >= STOP_CONFIRM_MS) {
                markStationArrival(station,lowSpeedStart,lat,lon);
            }
        } else if (!stoppedAtCandidate) {
            lowSpeedStart = 0;
        }

        if (stoppedAtCandidate) {
            if (speed >= 5.0f) {
                if (movingStart == 0) movingStart = time;
                if (time-movingStart >= DEPARTURE_CONFIRM_MS) {
                    markStationDeparture(station,time);
                }
            } else {
                movingStart = 0;
            }
        } else if (metres > EXIT_RADIUS_M && time-candidateEntryTime > 5000) {
            // Train crossed the station without a confirmed stop.
            savePassage(station,candidateEntryTime,time);
            completeCandidate();
        }
        persistPendingStation();
    }

    private void markStationArrival(Station station,long arrivalTime,double lat,double lon) {
        stoppedAtCandidate = true;
        stationArrivalTime = arrivalTime;
        stationDepartureTime = 0;
        stationArrivalType = "STOP";
        savePendingState();
        addStationEvent("STOP ARRIVAL",station,arrivalTime,0,"",lat,lon);
        toast("Station stop detected: "+station.name+". Enter a private note when safe.");
        showPrivateReason(station);
    }

    private void showPrivateReason(Station station) {
        EditText reason = new EditText(this);
        reason.setHint("Private reason (e.g. waiting for crossing)");
        new AlertDialog.Builder(this).setTitle("PRIVATE STOP NOTE — "+station.name)
            .setMessage("This note stays on this phone. It is NOT sent to Control.")
            .setView(reason)
            .setPositiveButton("SAVE NOTE",(d,w) -> updateStopReason(station,reason.getText().toString().trim()))
            .setNegativeButton("LATER",(d,w) -> {})
            .show();
    }

    private void updateStopReason(Station station,String reason) {
        try {
            JSONArray a = new JSONArray(prefs.getString("station_events","[]"));
            for (int i=a.length()-1;i>=0;i--) {
                JSONObject o=a.getJSONObject(i);
                if ("STOP ARRIVAL".equals(o.optString("type")) &&
                    station.code.equals(o.optString("stationCode")) &&
                    o.optLong("departureTime",0)==0) {
                    o.put("reason",reason);
                    break;
                }
            }
            prefs.edit().putString("station_events",a.toString()).apply();
        } catch(Exception e) { toast("Could not save private note."); }
    }

    private void markStationDeparture(Station station,long departureTime) {
        stationDepartureTime = departureTime;
        long wait = Math.max(0,departureTime-stationArrivalTime);
        try {
            JSONArray a = new JSONArray(prefs.getString("station_events","[]"));
            for (int i=a.length()-1;i>=0;i--) {
                JSONObject o=a.getJSONObject(i);
                if ("STOP ARRIVAL".equals(o.optString("type")) &&
                    station.code.equals(o.optString("stationCode")) &&
                    o.optLong("departureTime",0)==0) {
                    o.put("departureTime",departureTime);
                    o.put("waitingMillis",wait);
                    break;
                }
            }
            prefs.edit().putString("station_events",a.toString()).apply();
        } catch(Exception e) { toast("Could not update departure record."); }

        new AlertDialog.Builder(this).setTitle("DEPARTURE TIME RECORDED")
            .setMessage("Station: "+station.name+" ("+station.code+")\nDeparture: "+fmt(departureTime)+
                "\nWaiting time: "+duration(wait)+"\n\nThis record is private.")
            .setPositiveButton("OK",null).show();
        completeCandidate();
    }

    private void savePassage(Station station,long entry,long exit) {
        long detected = entry + Math.max(0,(exit-entry)/2);
        addStationEvent("PASSAGE",station,detected,0,"Train passed without a confirmed stop",0,0);
        toast("Passage recorded: "+station.name);
    }

    private void addStationEvent(String type,Station station,long time,long departure,
                                 String reason,double lat,double lon) {
        try {
            JSONArray a = new JSONArray(prefs.getString("station_events","[]"));
            JSONObject o = new JSONObject();
            o.put("type",type); o.put("station",station.name); o.put("stationCode",station.code);
            o.put("time",time); o.put("departureTime",departure); o.put("reason",reason);
            o.put("train",trainNo); o.put("so",soNo); o.put("loco",locoNo);
            o.put("direction",directionText()); o.put("lat",lat); o.put("lon",lon);
            a.put(o);
            prefs.edit().putString("station_events",a.toString()).apply();
        } catch(Exception e) { toast("Could not save station event."); }
    }

    private void completeCandidate() {
        nextIndex = candidateIndex + 1;
        prefs.edit().putInt("next_index",nextIndex).apply();
        candidateIndex = -1; candidateEntryTime = 0; lowSpeedStart = 0;
        movingStart = 0; closestDistanceM = Float.MAX_VALUE;
        stoppedAtCandidate = false; stationArrivalTime = 0; stationDepartureTime = 0;
        stationArrivalType = "";
        clearPendingStation();
        updateNextStation();
    }

    private void updateNextStation() {
        if (nextView == null) return;
        if (active == null || nextIndex >= active.length) nextView.setText("ROUTE COMPLETED");
        else nextView.setText("NEXT STATION: "+active[nextIndex].name+" ("+active[nextIndex].code+")");
    }

    private void persistPendingStation() {
        prefs.edit().putInt("pending_candidate",candidateIndex)
            .putLong("pending_entry",candidateEntryTime).putLong("pending_low",lowSpeedStart)
            .putBoolean("pending_stopped",stoppedAtCandidate).putLong("pending_arrival",stationArrivalTime)
            .putLong("pending_move",movingStart).putFloat("pending_closest",closestDistanceM).apply();
    }

    private void savePendingState() { persistPendingStation(); }

    private void restorePendingStation() {
        candidateIndex = prefs.getInt("pending_candidate",-1);
        if (candidateIndex < 0 || candidateIndex >= active.length) { candidateIndex=-1; return; }
        candidateEntryTime = prefs.getLong("pending_entry",0);
        lowSpeedStart = prefs.getLong("pending_low",0);
        stoppedAtCandidate = prefs.getBoolean("pending_stopped",false);
        stationArrivalTime = prefs.getLong("pending_arrival",0);
        movingStart = prefs.getLong("pending_move",0);
        closestDistanceM = prefs.getFloat("pending_closest",Float.MAX_VALUE);
    }

    private void clearPendingStation() {
        prefs.edit().remove("pending_candidate").remove("pending_entry").remove("pending_low")
            .remove("pending_stopped").remove("pending_arrival").remove("pending_move")
            .remove("pending_closest").apply();
    }

    private String duration(long millis) {
        long seconds=millis/1000;
        return String.format(Locale.getDefault(),"%02d hr %02d min %02d sec",
            seconds/3600,(seconds/60)%60,seconds%60);
    }

    // The Control message contains only the five agreed lines. Private reason,
    // arrival/departure, and waiting duration are deliberately excluded.
    private String controlMessage(JSONObject event) {
        String trainSo = event.optString("train","");
        String so = event.optString("so","");
        if (!so.isEmpty()) trainSo += "/" + so;
        String station = event.optString("station")+" ("+event.optString("stationCode")+")";
        long time = event.optLong("time",System.currentTimeMillis());
        return "Train/SO: "+trainSo+
            "\nLocomotive: "+event.optString("loco")+
            "\nDirection: "+event.optString("direction")+
            "\nStation: "+station+
            "\nGPS detection time: "+fmt(time);
    }

    private void shareLatestControlMessage() {
        try {
            JSONArray a = new JSONArray(prefs.getString("station_events","[]"));
            JSONObject selected=null;
            for(int i=a.length()-1;i>=0;i--) {
                JSONObject o=a.getJSONObject(i);
                if ("STOP ARRIVAL".equals(o.optString("type")) ||
                    "PASSAGE".equals(o.optString("type"))) { selected=o; break; }
            }
            if(selected==null) { toast("No station event to share."); return; }
            String message=controlMessage(selected);
            new AlertDialog.Builder(this).setTitle("REVIEW CONTROL MESSAGE")
                .setMessage(message+"\n\nNo private reason or waiting details will be sent.")
                .setPositiveButton("CONFIRM & SHARE",(d,w)->shareText(message,"Share with Control"))
                .setNegativeButton("CANCEL",null).show();
        } catch(Exception e) { toast("Could not prepare Control message."); }
    }

    private void showStationHistory() {
        StringBuilder out=new StringBuilder();
        try {
            JSONArray a=new JSONArray(prefs.getString("station_events","[]"));
            for(int i=a.length()-1;i>=0;i--) {
                JSONObject o=a.getJSONObject(i);
                out.append(o.optString("type")).append(": ")
                    .append(o.optString("station")).append(" (").append(o.optString("stationCode")).append(")\n")
                    .append("Time: ").append(fmt(o.optLong("time"))).append("\n");
                long dep=o.optLong("departureTime",0);
                if(dep>0) out.append("Departure: ").append(fmt(dep)).append("\nWaiting: ")
                    .append(duration(o.optLong("waitingMillis"))).append("\n");
                String reason=o.optString("reason","");
                if(!reason.isEmpty()) out.append("PRIVATE REASON: ").append(reason).append("\n");
                out.append("-----------------------------\n");
            }
        } catch(Exception ignored) {}
        if(out.length()==0) out.append("No station records yet.");
        final String report=out.toString();
        new AlertDialog.Builder(this).setTitle("STATION HISTORY")
            .setMessage(report).setPositiveButton("CLOSE",null)
            .setNeutralButton("SHARE HISTORY",(d,w)->shareText(report,"Station history")).show();
    }

    private void editSpeedRestriction() {
        EditText input=new EditText(this);
        input.setSingleLine(true); input.setHint("Verified restriction only");
        if(!"Not entered".equals(speedRestriction)) input.setText(speedRestriction);
        new AlertDialog.Builder(this).setTitle("MANUAL SPEED RESTRICTION")
            .setMessage("Enter only a restriction verified from official railway instructions.")
            .setView(input).setPositiveButton("SAVE",(d,w)->{
                String s=input.getText().toString().trim();
                speedRestriction=s.isEmpty()?"Not entered":s;
                prefs.edit().putString("speed_restriction",speedRestriction).apply();
                refreshDashboard();
            }).setNegativeButton("CANCEL",null).show();
    }

    private void changeDirection() {
        new AlertDialog.Builder(this).setTitle("SELECT DIRECTION")
            .setItems(new String[]{"NRO → ELD","ELD → NRO"},(d,which)->{
                reverse=which==1;
                prefs.edit().putBoolean("reverse",reverse).putInt("next_index",1).apply();
                loadRoute(); resetDetectionState(); refreshDashboard();
                toast("Direction changed. Verify the selected route.");
            }).setNegativeButton("CANCEL",null).show();
    }

    private void resetDetectionState() {
        candidateIndex=-1; candidateEntryTime=0; lowSpeedStart=0; movingStart=0;
        stoppedAtCandidate=false; stationArrivalTime=0; stationDepartureTime=0;
        clearPendingStation();
    }

    private void resetNextStation() {
        new AlertDialog.Builder(this).setTitle("RESET NEXT STATION")
            .setMessage("Reset route to the first station after the origin?")
            .setPositiveButton("RESET",(d,w)->{
                nextIndex=1; prefs.edit().putInt("next_index",1).apply();
                resetDetectionState(); refreshDashboard();
            }).setNegativeButton("CANCEL",null).show();
    }

    private void showRation() {
        String month=new SimpleDateFormat("yyyy-MM",Locale.getDefault()).format(new Date());
        String report=ration.report(month);
        new AlertDialog.Builder(this).setTitle("MONTHLY RATION RECORD").setMessage(report)
            .setPositiveButton("CLOSE",null).setNeutralButton("SHARE",(d,w)->shareText(report,"Ration record")).show();
    }

    private void showDutyHistory() {
        String report=prefs.getString("duty_history","");
        if(dutyStart!=0) report="CURRENT DUTY STARTED: "+fmt(dutyStart)+"\n\n"+report;
        if(report.trim().isEmpty()) report="No duty records yet.";
        final String text=report;
        new AlertDialog.Builder(this).setTitle("DUTY HISTORY").setMessage(text)
            .setPositiveButton("CLOSE",null).setNeutralButton("SHARE",(d,w)->shareText(text,"Duty history")).show();
    }

    private void showMenu() {
        String[] items={
            "STOP TRACKING","START DUTY","END DUTY","EDIT JOURNEY DETAILS",
            "CHANGE DIRECTION","ENTER SPEED RESTRICTION","VIEW STATION HISTORY",
            "SHARE LATEST CONTROL MESSAGE","RESET NEXT STATION",
            "RECORD DEPARTURE FROM ELD","RECORD RETURN TO ELD",
            "MONTHLY RATION RECORD","DUTY HISTORY","OPEN TRANSLOGIC II"
        };
        new AlertDialog.Builder(this).setTitle("OTHER CONTROLS").setItems(items,(d,w)->{
            switch(w) {
                case 0: stopTracking(); break;
                case 1: startDuty(); break;
                case 2: endDuty(); break;
                case 3: startSetup(); break;
                case 4: changeDirection(); break;
                case 5: editSpeedRestriction(); break;
                case 6: showStationHistory(); break;
                case 7: shareLatestControlMessage(); break;
                case 8: resetNextStation(); break;
                case 9: ration.depart("ELD",System.currentTimeMillis()); toast("Departure from ELD recorded."); break;
                case 10: ration.returnToEld(System.currentTimeMillis()); toast("Return to ELD recorded."); break;
                case 11: showRation(); break;
                case 12: showDutyHistory(); break;
                case 13: startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(TRANSLOGIC_URL))); break;
            }
        }).setNegativeButton("CLOSE",null).show();
    }

    private void shareText(String text,String title) {
        Intent send=new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT,text);
        startActivity(Intent.createChooser(send,title));
    }

    private void toast(String message) {
        Toast.makeText(this,message,Toast.LENGTH_LONG).show();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(clockRunnable);
        if(receiverRegistered) {
            try { unregisterReceiver(receiver); } catch(Exception ignored) {}
        }
        super.onDestroy();
    }
}
