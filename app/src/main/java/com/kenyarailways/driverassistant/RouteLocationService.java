
package com.kenyarailways.driverassistant;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.*;
import android.os.*;
import java.util.Locale;

public class RouteLocationService extends Service
        implements LocationListener {

    public static final String ACTION_LOCATION =
            "com.kenyarailways.driverassistant.LOCATION";

    public static final String ACTION_STOP =
            "com.kenyarailways.driverassistant.STOP";

    private static final int NOTIFICATION_ID = 3101;
    private static final String CHANNEL_ID = "driver_tracking";

    private LocationManager manager;
    private boolean tracking = false;

    @Override
    public void onCreate() {
        super.onCreate();

        manager = (LocationManager)
                getSystemService(LOCATION_SERVICE);

        createChannel();
    }

    @Override
    public int onStartCommand(
            Intent intent, int flags, int startId) {

        if (intent != null &&
                ACTION_STOP.equals(intent.getAction())) {

            stopSelf();
            return START_NOT_STICKY;
        }

        Notification notification =
                notification("Starting GPS tracking");

        if (Build.VERSION.SDK_INT >= 29) {

            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            );

        } else {

            startForeground(NOTIFICATION_ID, notification);
        }

        startGpsTracking();

        return START_STICKY;
    }

    private void startGpsTracking() {

        if (manager == null) {
            updateNotification("Location service unavailable");
            return;
        }

        if (checkSelfPermission(
                android.Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {

            tracking = false;
            updateNotification("Precise location permission required");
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
                    2000L,
                    0f,
                    this,
                    Looper.getMainLooper()
            );

            tracking = true;
            updateNotification("Waiting for GPS signal");

        } catch (SecurityException e) {

            tracking = false;
            updateNotification("GPS permission unavailable");

        } catch (Exception e) {

            tracking = false;
            updateNotification("Unable to start GPS tracking");
        }
    }

    @Override
    public void onLocationChanged(Location location) {

        if (location == null || !tracking) return;

        float accuracy = location.hasAccuracy()
                ? location.getAccuracy()
                : 9999f;

        // Do not invent zero speed when GPS has no speed reading.
        float speed = location.hasSpeed()
                ? location.getSpeed() * 3.6f
                : -1f;

        Intent intent = new Intent(ACTION_LOCATION);

        intent.setPackage(getPackageName());

        intent.putExtra("lat", location.getLatitude());
        intent.putExtra("lon", location.getLongitude());
        intent.putExtra("accuracy", accuracy);
        intent.putExtra("speed", speed);
        intent.putExtra("time", location.getTime());

        sendBroadcast(intent);

        String status =
                "GPS accuracy: " +
                String.format(
                        Locale.getDefault(),
                        "%.0f m",
                        accuracy
                );

        updateNotification(status);
    }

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

    private void createChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            NotificationChannel channel =
                    new NotificationChannel(
                            CHANNEL_ID,
                            "Railway location tracking",
                            NotificationManager.IMPORTANCE_LOW
                    );

            channel.setDescription(
                    "GPS tracking for Railway Driver Assistant"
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
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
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
            nm.notify(NOTIFICATION_ID, notification(message));
        }
    }

    @Override
    public void onDestroy() {

        if (manager != null) {
            manager.removeUpdates(this);
        }

        tracking = false;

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
