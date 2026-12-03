package com.kenyarailways.driverassistant;

import android.app.*;
import android.content.*;
import android.location.*;
import android.os.*;
import java.util.Locale;

public class RouteLocationService extends Service implements LocationListener {
    public static final String ACTION_LOCATION = "com.kenyarailways.driverassistant.LOCATION";
    public static final String ACTION_STOP = "com.kenyarailways.driverassistant.STOP";
    private static final int NOTIFICATION_ID = 3101;
    private LocationManager manager;

    @Override public void onCreate() {
        super.onCreate();
        manager = (LocationManager)getSystemService(LOCATION_SERVICE);
        createChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf(); return START_NOT_STICKY;
        }
        startForeground(NOTIFICATION_ID, notification("Waiting for GPS fix"));
        try {
            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 0f, this);
            } else if (checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 0f, this);
            }
        } catch (Exception ignored) {}
        return START_STICKY;
    }

    @Override public void onLocationChanged(Location l) {
        Intent i = new Intent(ACTION_LOCATION);
        i.setPackage(getPackageName());
        i.putExtra("lat", l.getLatitude());
        i.putExtra("lon", l.getLongitude());
        i.putExtra("accuracy", l.hasAccuracy() ? l.getAccuracy() : 9999f);
        i.putExtra("speed", l.hasSpeed() ? l.getSpeed() * 3.6f : 0f);
        i.putExtra("time", l.getTime());
        sendBroadcast(i);
        NotificationManager nm = (NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        nm.notify(NOTIFICATION_ID, notification(String.format(Locale.getDefault(),
                "GPS %.5f, %.5f", l.getLatitude(), l.getLongitude())));
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel("driver_tracking",
                "Railway location tracking", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
    }
    private Notification notification(String line) {
        Intent stop = new Intent(this, RouteLocationService.class).setAction(ACTION_STOP);
        PendingIntent pi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "driver_tracking") : new Notification.Builder(this);
        return b.setContentTitle("Railway Driver Assistant")
                .setContentText(line).setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true).addAction(android.R.drawable.ic_media_pause, "Stop", pi).build();
    }
    @Override public void onDestroy() {
        if (manager != null) manager.removeUpdates(this);
        stopForeground(true);
        super.onDestroy();
    }
    @Override public android.os.IBinder onBind(Intent intent) { return null; }
    @Override public void onProviderEnabled(String p) {}
    @Override public void onProviderDisabled(String p) {}
    @Override public void onStatusChanged(String p, int s, Bundle b) {}
}
