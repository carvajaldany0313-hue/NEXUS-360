package es.nexus360.audio;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.audiofx.*;
import android.os.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

@SuppressWarnings("deprecation")
public class EffectsService extends Service {
    public static final String MODE="mode", LEVEL="level", REPORT="es.nexus360.audio.REPORT";
    private static final String CHANNEL="nexus_effects";
    private static final String DUMP="android.permission.DUMP";
    static volatile String report="Motor detenido. Selecciona un modo.";
    static volatile boolean running=false;
    static volatile int activeMode=0;
    private int level=50;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Map<Integer,Chain> chains=new TreeMap<>();
    private boolean scanning=false, destroyed=false;
    private final Runnable monitor=() -> scan();
    private static final Pattern UID=Pattern.compile("\\bu/pid:\\s*(\\d+)/\\d+");
    private static final Pattern SESSION=Pattern.compile("\\bsessionId:\\s*(\\d+)\\b");
    private static final Pattern MEDIA=Pattern.compile("\\busage\\s*[:=]\\s*(?:USAGE_MEDIA|1)\\b");
    private static final Pattern STARTED=Pattern.compile("\\bstate:\\s*started\\b");
    private static final String[] PACKAGES={"com.google.android.youtube","com.google.android.apps.youtube.music","com.spotify.music"};
    private static final String[] LABELS={"YouTube","YouTube Music","Spotify"};

    @Override public void onCreate(){
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Motor de audio",NotificationManager.IMPORTANCE_LOW));
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent==null || "stop".equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        activeMode=Math.max(0,Math.min(3,intent.getIntExtra(MODE,1)));
        level=Math.max(0,Math.min(100,intent.getIntExtra(LEVEL,50)));
        try{
            Notification n=notification();
            if(Build.VERSION.SDK_INT>=34)startForeground(360,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(360,n);
        }catch(RuntimeException e){report="No se pudo iniciar: "+error(e);sendReport();stopSelf();return START_NOT_STICKY;}
        running=true;
        for(Chain c:chains.values())c.configure();
        if(checkSelfPermission(DUMP)!=PackageManager.PERMISSION_GRANTED){
            releaseAll();report="Permiso DUMP pendiente.\nConcede desde ADB:\nadb shell pm grant es.nexus360.audio android.permission.DUMP\nDespués vuelve a seleccionar un modo.";sendReport();
        }else{
            publish("Buscando sesiones de reproducción...");
        }
        handler.removeCallbacks(monitor);
        scan();
        return START_NOT_STICKY;
    }
    private PendingIntent action(int id,int mode){
        return PendingIntent.getService(this,id,new Intent(this,EffectsService.class).putExtra(MODE,mode).putExtra(LEVEL,level),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,EffectsService.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
          .setContentTitle("NEXUS 360 · Sesiones reales").setContentText(activeMode==0?"Audio original / A-B":"Modo experimental "+activeMode)
          .setContentIntent(open).setOngoing(true)
          .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon)null,"Original",action(3,0)).build())
          .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon)null,"360 + Bass",action(4,3)).build())
          .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon)null,"Detener",stop).build()).build();
    }
    private static class Snapshot {
        final Map<Integer,String> sessions=new TreeMap<>();
        String error;
    }
    private Snapshot readSessions(){
        Snapshot result=new Snapshot();
        Map<Integer,String> allowed=new HashMap<>();
        for(int i=0;i<PACKAGES.length;i++){
            try{allowed.put(getPackageManager().getApplicationInfo(PACKAGES[i],0).uid,LABELS[i]);}
            catch(PackageManager.NameNotFoundException ignored){}
        }
        java.lang.Process p=null;
        try{
            p=new ProcessBuilder("/system/bin/dumpsys","-t","2","audio").redirectErrorStream(true).start();
            boolean monitorFound=false, players=false, sectionFound=false;
            try(BufferedReader br=new BufferedReader(new InputStreamReader(p.getInputStream()))){
                String line; int count=0;
                while((line=br.readLine())!=null){
                    if(++count>30000)throw new IOException("Salida demasiado larga");
                    String trimmed=line.trim();
                    if(trimmed.contains("PlaybackActivityMonitor dump time:")){monitorFound=true;continue;}
                    if(monitorFound && trimmed.equals("players:")){players=true;sectionFound=true;continue;}
                    if(players && trimmed.startsWith("ducked players"))break;
                    if(!players || !trimmed.contains("AudioPlaybackConfiguration piid:"))continue;
                    Matcher u=UID.matcher(trimmed), s=SESSION.matcher(trimmed);
                    if(!u.find()||!s.find()||!STARTED.matcher(trimmed).find()||!MEDIA.matcher(trimmed).find())continue;
                    String label=allowed.get(Integer.parseInt(u.group(1)));
                    int id=Integer.parseInt(s.group(1));
                    if(label!=null && id>0)result.sessions.put(id,label);
                }
            }
            if(!sectionFound)result.error="Android no expone la sección de sesiones (permiso o formato Samsung).";
        }catch(Exception e){result.error="No se pudo consultar audio: "+error(e);}
        finally{if(p!=null)p.destroy();}
        return result;
    }
    private void scan(){
        if(destroyed||!running||scanning)return;
        if(checkSelfPermission(DUMP)!=PackageManager.PERMISSION_GRANTED){
            releaseAll();report="Permiso DUMP pendiente.\nadb shell pm grant es.nexus360.audio android.permission.DUMP";sendReport();return;
        }
        scanning=true;
        worker.execute(()->{
            Snapshot snapshot=readSessions();
            handler.post(()->{
                scanning=false;
                if(destroyed||!running)return;
                if(snapshot.error!=null){releaseAll();publish(snapshot.error);}
                else{
                    Iterator<Map.Entry<Integer,Chain>> it=chains.entrySet().iterator();
                    while(it.hasNext()){Map.Entry<Integer,Chain> e=it.next();if(!Objects.equals(snapshot.sessions.get(e.getKey()),e.getValue().label)){e.getValue().release();it.remove();}}
                    for(Map.Entry<Integer,String> e:snapshot.sessions.entrySet())if(!chains.containsKey(e.getKey())){Chain c=new Chain(e.getKey(),e.getValue());c.configure();chains.put(e.getKey(),c);}
                    publish(chains.isEmpty()?"Sin sesión activa compatible. Abre YouTube y reproduce audio.":"Sesiones activas detectadas: "+chains.size());
                }
                handler.postDelayed(monitor,2500);
            });
        });
    }
    private final class Chain{
        final int id; final String label;
        Virtualizer virtualizer; BassBoost bass;
        String v="No solicitado", b="No solicitado";
        Chain(int id,String label){this.id=id;this.label=label;}
        void configure(){
            release();v="No solicitado";b="No solicitado";
            if(activeMode==1||activeMode==3){
                try{
                    virtualizer=new Virtualizer(0,id);
                    if(!virtualizer.hasControl())throw new IllegalStateException("Sin control");
                    boolean binaural=virtualizer.forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_BINAURAL);
                    if(virtualizer.getStrengthSupported())virtualizer.setStrength((short)(level*10));
                    int code=virtualizer.setEnabled(true);
                    v=(code==AudioEffect.SUCCESS?"Aceptado":"Código "+code)+(binaural?" · binaural solicitado":" · automático");
                }catch(RuntimeException e){v="No disponible: "+error(e);close(virtualizer);virtualizer=null;}
            }
            if(activeMode==2||activeMode==3){
                try{
                    bass=new BassBoost(0,id);
                    if(!bass.hasControl())throw new IllegalStateException("Sin control");
                    if(bass.getStrengthSupported())bass.setStrength((short)(level*5));
                    int code=bass.setEnabled(true);
                    b=code==AudioEffect.SUCCESS?"Aceptado":"Código "+code;
                }catch(RuntimeException e){b="No disponible: "+error(e);close(bass);bass=null;}
            }
        }
        void release(){close(virtualizer);close(bass);virtualizer=null;bass=null;}
        String describe(){return label+" · sesión "+id+"\n360: "+v+state(virtualizer)+"\nGraves: "+b+state(bass);}
    }
    private static String state(AudioEffect e){
        if(e==null)return "";
        try{return (e.getEnabled()?" · activo según Android":" · inactivo")+(e.hasControl()?"":" · control perdido");}
        catch(RuntimeException ignored){return " · estado desconocido";}
    }
    private static void close(AudioEffect e){
        if(e==null)return;
        try{if(e.hasControl())e.setEnabled(false);}catch(RuntimeException ignored){}
        try{e.release();}catch(RuntimeException ignored){}
    }
    private void releaseAll(){for(Chain c:chains.values())c.release();chains.clear();}
    private void publish(String message){
        StringBuilder s=new StringBuilder("Detección avanzada · DUMP concedido\n").append(message).append("\nModo: ").append(activeMode==0?"Original":activeMode==1?"360":activeMode==2?"Graves":"360 + Bass").append(" · ").append(level).append("%");
        for(Chain c:chains.values())s.append("\n\n").append(c.describe());
        s.append("\n\nLa detección y aceptación no demuestran un cambio audible. Compara A/B con volumen moderado.");
        report=s.toString();sendReport();
    }
    private void sendReport(){sendBroadcast(new Intent(REPORT).setPackage(getPackageName()));}
    private static String error(Throwable e){return e.getClass().getSimpleName()+(e.getMessage()==null?"":": "+e.getMessage());}
    @Override public void onDestroy(){destroyed=true;running=false;activeMode=0;handler.removeCallbacks(monitor);worker.shutdownNow();releaseAll();if(!report.startsWith("No se pudo"))report="Motor detenido. Efectos liberados.";sendReport();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}
