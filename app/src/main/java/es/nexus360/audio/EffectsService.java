package es.nexus360.audio;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.audiofx.*;
import android.os.*;

@SuppressWarnings("deprecation")
public class EffectsService extends Service {
    public static final String MODE = "mode", LEVEL = "level";
    public static final String REPORT = "es.nexus360.audio.REPORT";
    public static final String CHANNEL = "nexus_effects";
    static volatile String report = "Motor detenido. Selecciona un modo para comenzar.";
    static volatile boolean running = false;
    private Virtualizer virtualizer;
    private BassBoost bass;
    private int mode = 0, level = 50;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable monitor = new Runnable() { public void run() {
        if (!running) return;
        publish(); handler.postDelayed(this, 2000);
    }};
    private String vMessage = "No solicitado", bMessage = "No solicitado";
    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL, "Motor de audio", NotificationManager.IMPORTANCE_LOW));
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        try {
            Notification n = notification();
            if (Build.VERSION.SDK_INT >= 34) startForeground(360, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(360, n);
        } catch (RuntimeException e) {
            report = "No se pudo iniciar el servicio: " + error(e); sendReport(); stopSelf(); return START_NOT_STICKY;
        }
        running = true;
        mode = intent.getIntExtra(MODE, 1);
        level = Math.max(0, Math.min(100, intent.getIntExtra(LEVEL, 50)));
        configure(); publish();
        handler.removeCallbacks(monitor); handler.postDelayed(monitor, 2000);
        return START_NOT_STICKY;
    }
    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 2, new Intent(this, EffectsService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("NEXUS 360 · Prueba activa").setContentText("Comparación experimental de audio").setContentIntent(open)
            .setOngoing(true).addAction(new Notification.Action.Builder((android.graphics.drawable.Icon)null, "Detener", stop).build()).build();
    }
    private void configure() {
        release(); vMessage = "No solicitado"; bMessage = "No solicitado";
        if (mode == 1 || mode == 3) {
            try {
                virtualizer = new Virtualizer(0, 0);
                if (!virtualizer.hasControl()) throw new IllegalStateException("Sin control del efecto");
                boolean binaural = virtualizer.forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_BINAURAL);
                boolean adjustable = virtualizer.getStrengthSupported();
                if (adjustable) virtualizer.setStrength((short)(level * 10));
                int result = virtualizer.setEnabled(true);
                vMessage = (result == AudioEffect.SUCCESS ? "Aceptado" : "Código " + result) + (binaural ? " · binaural solicitado" : " · modo automático") + (adjustable ? "" : " · intensidad fija");
            } catch (RuntimeException e) { vMessage = "No disponible: " + error(e); closeVirtualizer(); }
        }
        if (mode == 2 || mode == 3) {
            try {
                bass = new BassBoost(0, 0);
                if (!bass.hasControl()) throw new IllegalStateException("Sin control del efecto");
                boolean adjustable = bass.getStrengthSupported();
                if (adjustable) bass.setStrength((short)(level * 5));
                int result = bass.setEnabled(true);
                bMessage = (result == AudioEffect.SUCCESS ? "Aceptado" : "Código " + result) + (adjustable ? "" : " · intensidad fija");
            } catch (RuntimeException e) { bMessage = "No disponible: " + error(e); closeBass(); }
        }
    }
    private String state(AudioEffect effect) {
        if (effect == null) return "";
        try { return " · " + (effect.getEnabled() ? "activo según Android" : "inactivo") + (effect.hasControl() ? "" : " · control perdido"); }
        catch (RuntimeException e) { return " · estado desconocido"; }
    }
    private void publish() {
        report = "Sesión global 0 · " + (mode == 0 ? "Audio original" : "prueba experimental") + "\n360: " + vMessage + state(virtualizer) + "\nGraves: " + bMessage + state(bass) + "\nIntensidad: " + level + "%\nLa aceptación de Android no confirma que YouTube esté siendo procesado.";
        sendReport();
    }
    private void sendReport() { sendBroadcast(new Intent(REPORT).setPackage(getPackageName())); }
    private String error(Throwable e) { return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()); }
    private void closeVirtualizer() { if (virtualizer != null) { try { if (virtualizer.hasControl()) virtualizer.setEnabled(false); } catch (RuntimeException ignored) {} try { virtualizer.release(); } catch (RuntimeException ignored) {} virtualizer = null; } }
    private void closeBass() { if (bass != null) { try { if (bass.hasControl()) bass.setEnabled(false); } catch (RuntimeException ignored) {} try { bass.release(); } catch (RuntimeException ignored) {} bass = null; } }
    private void release() { closeVirtualizer(); closeBass(); }
    @Override public void onDestroy() { handler.removeCallbacks(monitor); release(); running = false; if (!report.startsWith("No se pudo")) report = "Motor detenido. Efectos liberados."; sendReport(); stopForeground(STOP_FOREGROUND_REMOVE); super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
