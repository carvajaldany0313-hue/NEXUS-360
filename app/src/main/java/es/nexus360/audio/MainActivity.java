package es.nexus360.audio;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.Spatializer;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;

public class MainActivity extends Activity {
    private final int BG = 0xff10111a, CARD = 0xff1d2030, ACCENT = 0xffb8a0ff, MUTED = 0xffc7c9d6;
    private TextView status, levelText, ambientStatus, ambientLevelText;
    private Button ambientButton, voiceButton, liveButton, realtimeButton;
    private SeekBar ambientSeek;
    private boolean ambientVoice=true, ambientLive=false, ambientRealtime=false;
    private int ambientLevel=25;
    private int selected = 0, level = 50;
    private Button[] modes = new Button[4];
    private final BroadcastReceiver receiver = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { refresh(); }};
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable bg(int color, int radius) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d; }
    private TextView text(String s, int sp, int color, boolean bold) { TextView t = new TextView(this); t.setText(s); t.setTextSize(sp); t.setTextColor(color); if(bold)t.setTypeface(Typeface.DEFAULT, Typeface.BOLD); return t; }
    private void add(LinearLayout l, View v, int top) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1,-2); p.topMargin=dp(top); l.addView(v,p); }
    private Button button(String s) { Button b=new Button(this); b.setText(s); b.setAllCaps(false); b.setTextSize(17); b.setMinHeight(dp(54)); b.setTextColor(Color.WHITE); b.setBackground(bg(CARD,14)); return b; }
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().getDecorView().setSystemUiVisibility(0);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this); root.setOrientation(1); root.setPadding(dp(20),dp(40),dp(20),dp(32)); scroll.addView(root); setContentView(scroll);
        add(root,text("NEXUS 360",34,Color.WHITE,true),0);
        add(root,text("SPATIAL AUDIO LAB  /  V0.8",14,ACCENT,true),4);
        add(root,text("Reproductor DSP local y detección experimental de sesiones reales de YouTube, YouTube Music y Spotify. El modo ambiente usa el micrófono solo al activarlo; no graba ni guarda audio.",16,MUTED,false),16);
        Button local=button("ABRIR REPRODUCTOR DSP"); add(root,local,20); local.setBackground(bg(ACCENT,14)); local.setTextColor(BG); local.setOnClickListener(v -> {stopService(new Intent(this,EffectsService.class)); startActivity(new Intent(this,LocalPlayerActivity.class));});
        add(root,text("Sesiones reales · permiso ADB",19,Color.WHITE,true),24);
        String[] names={"Audio original · A/B", "360 virtual", "Ultra Bass", "360 + Bass"};
        for(int i=0;i<4;i++){ final int m=i; modes[i]=button(names[i]); add(root,modes[i],9); modes[i].setOnClickListener(v -> {selected=m; apply();}); }
        levelText=text("Intensidad: 50%",17,Color.WHITE,true); add(root,levelText,20);
        SeekBar seek=new SeekBar(this); seek.setMax(100); seek.setProgress(level); add(root,seek,4);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar s,int p,boolean u){level=p; levelText.setText("Intensidad: "+p+"%");} public void onStartTrackingTouch(SeekBar s){} public void onStopTrackingTouch(SeekBar s){if(EffectsService.running)apply();}});
        add(root,text("NEXUS Ambient",23,Color.WHITE,true),24);
        add(root,text("Refuerza las voces suaves y atenúa el ruido de fondo, o elige ambiente natural. Empieza con volumen bajo. El retraso Bluetooth depende del dispositivo.",15,MUTED,false),6);
        voiceButton=button("Activar ambiente inteligente · Voces reforzadas"); add(root,voiceButton,9); voiceButton.setOnClickListener(v -> requestAmbient(true));
        liveButton=button("Live Hearing · Micrófono AirPods"); add(root,liveButton,9); liveButton.setOnClickListener(v -> requestAmbient(true,true));
        realtimeButton=button("NEXUS REALTIME · Mínimo retraso"); add(root,realtimeButton,9); realtimeButton.setOnClickListener(v -> requestAmbient(true,true,true));
        add(root,text("REALTIME experimental: motor nativo AAudio, requiere una ruta Bluetooth confirmada. Inicia con intensidad baja.",14,MUTED,false),5);
        add(root,text("Live experimental: usa el perfil de llamadas Bluetooth. Detén el modo actual antes de cambiar. Puede reducir la calidad del audio.",14,MUTED,false),5);
        ambientButton=button("Ambiente natural"); add(root,ambientButton,9); ambientButton.setOnClickListener(v -> requestAmbient(false));
        ambientLevelText=text("Intensidad ambiente: "+ambientLevel+"%",17,Color.WHITE,true); add(root,ambientLevelText,12);
        ambientSeek=new SeekBar(this); ambientSeek.setMax(100); ambientSeek.setProgress(ambientLevel); add(root,ambientSeek,4);
        ambientSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int p,boolean u){ambientLevel=p;ambientLevelText.setText("Intensidad ambiente: "+p+"%");if(u&&AmbientService.running)AmbientService.level=p;}
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){if(AmbientService.running)startAmbient(AmbientService.voice,AmbientService.live,AmbientService.realtime);}
        });
        Button ambientStop=button("Desactivar ambiente"); add(root,ambientStop,9); ambientStop.setOnClickListener(v -> {stopService(new Intent(this,AmbientService.class));refresh();});
        ambientStatus=text("",15,MUTED,false);add(root,ambientStatus,8);
        add(root,text("Diagnóstico del dispositivo",19,Color.WHITE,true),20);
        status=text("",16,MUTED,false); status.setPadding(dp(16),dp(16),dp(16),dp(16)); status.setTextIsSelectable(true); status.setBackground(bg(CARD,14)); add(root,status,8);
        Button yt=button("Abrir YouTube"); add(root,yt,16); yt.setOnClickListener(v -> {try {startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://www.youtube.com/")));}catch(ActivityNotFoundException e){Toast.makeText(this,"Abre YouTube manualmente",Toast.LENGTH_LONG).show();}});
        Button copy=button("Copiar diagnóstico"); add(root,copy,9); copy.setOnClickListener(v -> {((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("NEXUS 360",status.getText())); Toast.makeText(this,"Diagnóstico copiado",Toast.LENGTH_SHORT).show();});
        Button stop=button("Detener y liberar efectos"); add(root,stop,9); stop.setOnClickListener(v -> {stopService(new Intent(this,EffectsService.class)); stopService(new Intent(this,AmbientService.class)); selected=0; refresh();});
        add(root,text("Activa un modo y abre YouTube. Compara Original y 360 + Bass desde la notificación de NEXUS, sin interrumpir la reproducción. Permiso: adb shell pm grant es.nexus360.audio android.permission.DUMP",15,MUTED,false),20);
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},10);
        refresh();
    }
    private void requestAmbient(boolean speech){requestAmbient(speech,false);}
    private void requestAmbient(boolean speech,boolean live){requestAmbient(speech,live,false);}
    private void requestAmbient(boolean speech,boolean live,boolean realtime){
        if(AmbientService.running&&(AmbientService.live!=live||AmbientService.realtime!=realtime)){Toast.makeText(this,"Desactiva ambiente antes de cambiar de ruta.",Toast.LENGTH_LONG).show();return;}
        ambientVoice=speech;ambientLive=live;ambientRealtime=realtime;
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},11);return;
        }
        startAmbient(speech,live,realtime);
    }
    private void startAmbient(boolean speech,boolean live,boolean realtime){
        try{startForegroundService(new Intent(this,AmbientService.class).putExtra(AmbientService.LEVEL,ambientLevel).putExtra(AmbientService.VOICE,speech).putExtra(AmbientService.LIVE,live).putExtra(AmbientService.REALTIME,realtime));}
        catch(RuntimeException e){Toast.makeText(this,"No se pudo iniciar ambiente: "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}
        refresh();
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==11){if(results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED)startAmbient(ambientVoice,ambientLive,ambientRealtime);
        else Toast.makeText(this,"Se necesita permiso de micrófono para escuchar el entorno.",Toast.LENGTH_LONG).show();}
    }
    private void apply(){
        try { startForegroundService(new Intent(this,EffectsService.class).putExtra(EffectsService.MODE,selected).putExtra(EffectsService.LEVEL,level)); }
        catch(RuntimeException e){ Toast.makeText(this,"No se pudo iniciar: "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show(); }
        refresh();
    }
    private String platform(){
        String s=Build.MANUFACTURER+" "+Build.MODEL+" · Android "+Build.VERSION.RELEASE;
        if(Build.VERSION.SDK_INT>=32){try{Spatializer sp=getSystemService(AudioManager.class).getSpatializer();s+="\nAudio espacial del sistema: "+(sp.isAvailable()?"disponible":"no disponible")+", "+(sp.isEnabled()?"habilitado":"deshabilitado");}catch(RuntimeException ignored){s+="\nAudio espacial: no consultable";}}
        return s;
    }
    private void refresh(){ if(status==null)return; status.setText(platform()+"\n\n"+EffectsService.report+"\n\nNEXUS Ambient: "+AmbientService.report); if(ambientStatus!=null){ambientStatus.setText(AmbientService.report);boolean a=AmbientService.running&&!AmbientService.voice,b=AmbientService.running&&AmbientService.voice&&!AmbientService.live,c=AmbientService.running&&AmbientService.live&&!AmbientService.realtime,d=AmbientService.running&&AmbientService.realtime;realtimeButton.setBackground(bg(d?ACCENT:CARD,14));realtimeButton.setTextColor(d?BG:Color.WHITE);liveButton.setBackground(bg(c?ACCENT:CARD,14));liveButton.setTextColor(c?BG:Color.WHITE);ambientButton.setBackground(bg(a?ACCENT:CARD,14));ambientButton.setTextColor(a?BG:Color.WHITE);voiceButton.setBackground(bg(b?ACCENT:CARD,14));voiceButton.setTextColor(b?BG:Color.WHITE);if(AmbientService.running&&ambientSeek.getProgress()!=AmbientService.level)ambientSeek.setProgress(AmbientService.level);} for(int i=0;i<4;i++){boolean active=EffectsService.running&&EffectsService.activeMode==i;modes[i].setBackground(bg(active?ACCENT:CARD,14));modes[i].setTextColor(active?BG:Color.WHITE);} }
    @Override protected void onStart(){super.onStart(); IntentFilter filter=new IntentFilter(EffectsService.REPORT);filter.addAction(AmbientService.REPORT);if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(receiver,filter); refresh();}
    @Override protected void onStop(){unregisterReceiver(receiver);super.onStop();}
    @Override protected void onResume(){super.onResume();refresh();}
}
