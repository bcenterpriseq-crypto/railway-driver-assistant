package com.kenyarailways.driverassistant;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.location.Location;
import android.net.Uri;
import android.os.*;
import android.view.Gravity;
import android.widget.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class MainActivity extends Activity {
    private static final int REQ = 44;
    private static final float ARRIVAL_RADIUS = 300f;
    private static final float MAX_ACCURACY = 60f;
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
    private EditText train, loco, length;
    private TextView status, speed, next, distance, direction;
    private SharedPreferences prefs;
    private RationTracker ration;
    private boolean tracking=false, reverse=false;
    private int nextIndex=1;
    private Station[] active;
    private Location previous;
    private double totalKm=0, movingHours=0;
    private long lastMoveTime=0;
    private BroadcastReceiver receiver;

    static class Station {
        String name, code; double lat, lon;
        Station(String n,String c,double a,double o){name=n;code=c;lat=a;lon=o;}
    }
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        prefs=getSharedPreferences("driver_assistant_v3",MODE_PRIVATE);
        ration=new RationTracker(prefs);
        buildUi();
        receiver=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){
            if(RouteLocationService.ACTION_LOCATION.equals(i.getAction())) onGps(i);
        }};
        registerReceiver(receiver,new IntentFilter(RouteLocationService.ACTION_LOCATION),
                Context.RECEIVER_NOT_EXPORTED);
    }
    private void buildUi() {
        ScrollView sc=new ScrollView(this);
        LinearLayout p=new LinearLayout(this); p.setOrientation(1); p.setPadding(28,24,28,28);
        p.setBackgroundColor(0xfff5f7fa);
        sc.addView(p);
        TextView title=new TextView(this); title.setText("RAILWAY DRIVER ASSISTANT 3.0");
        title.setTextSize(22); title.setGravity(Gravity.CENTER); p.addView(title);
        train=field(p,"Train number / SO"); loco=field(p,"Locomotive number"); length=field(p,"Train length (metres, optional)");
        direction=info(p,"Direction: not selected"); speed=info(p,"GPS speed: -- km/h");
        status=info(p,"Status: stopped"); next=info(p,"Next station: --"); distance=info(p,"Distance / average speed: 0.0 km");
        Button start=button(p,"START NRO–ELD JOURNEY"); start.setOnClickListener(v->startJourney());
        Button stop=button(p,"STOP TRACKING"); stop.setOnClickListener(v->stopService(new Intent(this,RouteLocationService.class)));
        Button choose=button(p,"SELECT DIRECTION"); choose.setOnClickListener(v->chooseDirection());
        Button hist=button(p,"VIEW ARRIVAL RECORDS"); hist.setOnClickListener(v->showHistory());
        Button depart=button(p,"RECORD DEPARTURE FROM ELD"); depart.setOnClickListener(v->{
            ration.depart("ELD",System.currentTimeMillis()); toast("Departure recorded. Absence remains open until return to ELD.");
        });
        Button ret=button(p,"RECORD RETURN TO ELD"); ret.setOnClickListener(v->{ration.returnToEld(System.currentTimeMillis());toast("Return recorded.");});
        Button report=button(p,"MONTHLY RATION / DUTY RECORD"); report.setOnClickListener(v->showRation());
        Button trans=button(p,"OPEN TRANSLOGIC II"); trans.setOnClickListener(v->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("http://197.248.185.37/Translogic2/translogicII/vRelPainelGrafico.asp?IDUP=RVR&CODUP=RVR&CODCLASSETREM=&IDUPDEST=0&CODUPDEST=&IDIOMA=en-US"))));
        TextView note=info(p,"Station alerts are GPS estimates. Arrival is saved on this phone; you must confirm before sharing. Use only when safe and permitted; never operate the phone while driving. Not a signalling or train-protection system.");
        note.setTextSize(12);
        setContentView(sc);
    }
    private EditText field(LinearLayout p,String hint){EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);p.addView(e);return e;}
    private TextView info(LinearLayout p,String s){TextView t=new TextView(this);t.setText(s);t.setTextSize(16);t.setPadding(4,12,4,12);p.addView(t);return t;}
    private Button button(LinearLayout p,String s){Button b=new Button(this);b.setText(s);p.addView(b);return b;}
    private void startJourney(){
        if(train.getText().toString().trim().isEmpty()||loco.getText().toString().trim().isEmpty()){toast("Enter train/SO and locomotive number.");return;}
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},REQ);return;
        }
        prefs.edit().putString("train",train.getText().toString().trim()).putString("loco",loco.getText().toString().trim()).putString("length",length.getText().toString().trim()).apply();
        tracking=true; previous=null;totalKm=0;movingHours=0;lastMoveTime=0;
        startForegroundService(new Intent(this,RouteLocationService.class));
        status.setText("Status: GPS tracking active"); toast("Tracking started.");
    }
    private void chooseDirection(){
        new AlertDialog.Builder(this).setTitle("Select route direction")
            .setItems(new String[]{"NRO → ELD","ELD → NRO"},(d,w)->{
                reverse=w==1; active=new Station[route.length];
                for(int j=0;j<route.length;j++) active[j]=route[reverse?route.length-1-j:j];
                nextIndex=1; direction.setText("Direction: "+(reverse?"ELD → NRO":"NRO → ELD")); updateNext();
            }).setNegativeButton("Cancel",null).show();
    }
    private void onGps(Intent i){
        if(!tracking)return;
        double lat=i.getDoubleExtra("lat",0),lon=i.getDoubleExtra("lon",0);
        float acc=i.getFloatExtra("accuracy",9999),v=i.getFloatExtra("speed",0);
        long time=i.getLongExtra("time",System.currentTimeMillis());
        speed.setText(String.format(Locale.getDefault(),"GPS speed: %.1f km/h | Accuracy ±%.0f m",v,acc));
        if(previous!=null){
            float[] d=new float[1];Location.distanceBetween(previous.getLatitude(),previous.getLongitude(),lat,lon,d);
            if(d[0]<5000){totalKm+=d[0]/1000.0;if(v>2 && lastMoveTime>0)movingHours+=(time-lastMoveTime)/3600000.0;}
        }
        previous=new Location("gps");previous.setLatitude(lat);previous.setLongitude(lon);
        lastMoveTime=time;
        double avg=movingHours>0?totalKm/movingHours:0;
        distance.setText(String.format(Locale.getDefault(),"Estimated distance: %.2f km | Average moving speed: %.1f km/h",totalKm,avg));
        if(active==null)return;
        if(nextIndex>=active.length){next.setText("Route completed");return;}
        Station s=active[nextIndex];float[] dist=new float[1];Location.distanceBetween(lat,lon,s.lat,s.lon,dist);
        next.setText(String.format(Locale.getDefault(),"Next: %s (%s) — %.0f m away",s.name,s.code,dist[0]));
        if(acc<=MAX_ACCURACY && dist[0]<=ARRIVAL_RADIUS){nextIndex++;updateNext();arrival(s,time,lat,lon);}
    }
    private void updateNext(){if(active!=null&&nextIndex<active.length)next.setText("Next station: "+active[nextIndex].name+" ("+active[nextIndex].code+")");}
    private void arrival(Station s,long time,double lat,double lon){
        String when=new SimpleDateFormat("dd/MM/yyyy HH:mm:ss",Locale.getDefault()).format(new Date(time));
        String report="Train/SO: "+train.getText()+"\nLocomotive: "+loco.getText()+"\nTrain length: "+length.getText()+" m\nDirection: "+(reverse?"ELD → NRO":"NRO → ELD")+"\nStation: "+s.name+" ("+s.code+")\nGPS detection time: "+when;
        try{
            JSONArray a=new JSONArray(prefs.getString("arrivals","[]"));JSONObject o=new JSONObject();
            o.put("report",report);o.put("lat",lat);o.put("lon",lon);a.put(o);prefs.edit().putString("arrivals",a.toString()).apply();
        }catch(Exception ignored){}
        new AlertDialog.Builder(this).setTitle("Station arrival detected").setMessage(report+"\n\nConfirm before sharing. Saved locally.")
          .setPositiveButton("CONFIRM & SHARE",(d,w)->{Intent send=new Intent(Intent.ACTION_SEND);send.setType("text/plain");send.putExtra(Intent.EXTRA_TEXT,report);startActivity(Intent.createChooser(send,"Share arrival report"));})
          .setNegativeButton("CANCEL",null).setCancelable(false).show();
    }
    private void showHistory(){
        StringBuilder b=new StringBuilder();try{JSONArray a=new JSONArray(prefs.getString("arrivals","[]"));for(int j=a.length()-1;j>=0;j--)b.append(a.getJSONObject(j).optString("report")).append("\n----------------\n");}catch(Exception ignored){}
        new AlertDialog.Builder(this).setTitle("Saved arrival records").setMessage(b.length()==0?"No records yet.":b.toString()).setPositiveButton("Close",null).setNeutralButton("Share",(d,w)->{Intent x=new Intent(Intent.ACTION_SEND);x.setType("text/plain");x.putExtra(Intent.EXTRA_TEXT,b.toString());startActivity(Intent.createChooser(x,"Share records"));}).show();
    }
    private void showRation(){
        String month=new SimpleDateFormat("yyyy-MM",Locale.getDefault()).format(new Date());
        String r=ration.report(month);
        new AlertDialog.Builder(this).setTitle("Ration record").setMessage(r).setPositiveButton("Close",null).setNeutralButton("Share",(d,w)->{Intent x=new Intent(Intent.ACTION_SEND);x.setType("text/plain");x.putExtra(Intent.EXTRA_TEXT,r);startActivity(Intent.createChooser(x,"Share ration record"));}).show();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==REQ&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)startJourney();else toast("Location permission is required.");}
    @Override protected void onDestroy(){try{unregisterReceiver(receiver);}catch(Exception ignored){}super.onDestroy();}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
}
