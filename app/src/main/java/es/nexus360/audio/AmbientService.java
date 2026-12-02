package es.nexus360.audio;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.os.*;

public class AmbientService extends Service {
    public static final String REPORT="es.nexus360.audio.AMBIENT_REPORT", LEVEL="level", VOICE="voice", LIVE="live", REALTIME="realtime", STOP="stop";
    static volatile String report="Ambiente desactivado.";
    static volatile boolean running=false;
    static volatile int level=25;
    static volatile boolean voice=true;
    static volatile boolean live=false;
    static volatile boolean realtime=false;
    private boolean communication, nativeMode;
    private volatile int chosenOutput=-1;
    private static final String CHANNEL="nexus_ambient";
    private volatile boolean stopping, routeConfirmed;
    private volatile AudioRecord recorder;
    private volatile AudioTrack player;
    private Thread worker;
    private AudioManager manager;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile String failure;
    private volatile String audioInfo="";
    private String activeReport(){return "Activo · "+(voice?"Voces reforzadas":"Ambiente")+" · "+level+"% · "+(nativeMode?"NEXUS REALTIME · Bluetooth":communication?"micrófono Bluetooth · Live":"micrófono del móvil")+audioInfo;}
    private final AudioDeviceCallback devices=new AudioDeviceCallback(){
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed){
            for(AudioDeviceInfo d:removed) if(d.getId()==chosenOutput){halt("Auriculares desconectados. Ambiente detenido.");break;}
        }
    };
    private static boolean headphones(AudioDeviceInfo d){
        if(d==null)return false;
        int t=d.getType();
        return t==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t==AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            t==AudioDeviceInfo.TYPE_WIRED_HEADSET || t==AudioDeviceInfo.TYPE_USB_HEADSET ||
            (Build.VERSION.SDK_INT>=31 && (t==AudioDeviceInfo.TYPE_BLE_HEADSET));
    }
    private static boolean callHeadset(AudioDeviceInfo d){
        return d!=null && (d.getType()==AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT>=31 && d.getType()==AudioDeviceInfo.TYPE_BLE_HEADSET));
    }
    private boolean validOutput(AudioDeviceInfo d){return communication?callHeadset(d):headphones(d);}
    private boolean validInput(AudioDeviceInfo d){return communication?callHeadset(d):d!=null&&d.getType()==AudioDeviceInfo.TYPE_BUILTIN_MIC;}
    private AudioDeviceInfo output(){
        for(AudioDeviceInfo d:manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS))if(headphones(d))return d;
        return null;
    }
    private AudioDeviceInfo microphone(){
        for(AudioDeviceInfo d:manager.getDevices(AudioManager.GET_DEVICES_INPUTS))
            if(d.getType()==AudioDeviceInfo.TYPE_BUILTIN_MIC)return d;
        return null;
    }
    @Override public void onCreate(){
        super.onCreate();
        manager=getSystemService(AudioManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"NEXUS Ambient",NotificationManager.IMPORTANCE_LOW));
        manager.registerAudioDeviceCallback(devices,main);
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null || STOP.equals(intent.getAction())){halt("Ambiente desactivado.");return START_NOT_STICKY;}
        if(stopping)return START_NOT_STICKY;
        boolean requestedNative=intent.getBooleanExtra(REALTIME,false);
        boolean requestedLive=requestedNative||intent.getBooleanExtra(LIVE,false);
        if(worker!=null && (requestedLive!=communication||requestedNative!=nativeMode)){publish("Detén ambiente antes de cambiar de ruta.");return START_NOT_STICKY;}
        if(worker==null){communication=requestedLive;live=communication;nativeMode=requestedNative;realtime=nativeMode;}
        level=Math.max(0,Math.min(100,intent.getIntExtra(LEVEL,25)));
        voice=communication||intent.getBooleanExtra(VOICE,true);
        try{
            if(Build.VERSION.SDK_INT>=29)startForeground(361,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(361,notification());
        }catch(RuntimeException e){halt("No se pudo activar el micrófono: "+e.getClass().getSimpleName());return START_NOT_STICKY;}
        if(worker==null){
            running=true;
            publish("Comprobando micrófono y salida de auriculares…");
            worker=new Thread(this::stream,"NexusAmbient");worker.start();
        }else if(report.startsWith("Activo"))publish(activeReport());
        return START_NOT_STICKY;
    }
    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,361,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,362,new Intent(this,AmbientService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("NEXUS Ambient · Micrófono activo").setContentText((voice?"Voces":"Ambiente")+" · "+level+"%")
            .setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon)null,"Detener",stop).build()).build();
    }
    private void publish(String s){report=s;sendBroadcast(new Intent(REPORT).setPackage(getPackageName()));}
    private void halt(String reason){
        failure=reason;stopping=true;running=false;
        AudioTrack t=player; if(t!=null)try{t.setVolume(0f);t.pause();t.flush();}catch(RuntimeException ignored){}
        AudioRecord r=recorder;if(r!=null)try{r.stop();}catch(RuntimeException ignored){}
        publish(reason);stopSelf();
    }
    private void stream(){
        AudioRecord r=null;AudioTrack t=null;
        AudioFocusRequest focus=null;
        boolean modeRequested=false;
        try{
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
            AudioDeviceInfo out=null, mic=null;
            AudioAttributes attrs=new AudioAttributes.Builder().setUsage(communication?AudioAttributes.USAGE_VOICE_COMMUNICATION:AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
            if(communication){
                if(Build.VERSION.SDK_INT<31)throw new IllegalStateException("Live requiere Android 12 o superior.");
                if(manager.getMode()!=AudioManager.MODE_NORMAL)throw new IllegalStateException("Finaliza la llamada u otra sesión de comunicación.");
                for(AudioDeviceInfo d:manager.getAvailableCommunicationDevices())if(callHeadset(d)){out=d;break;}
                if(out==null)throw new IllegalStateException("No hay auriculares Bluetooth con perfil de llamadas disponible.");
                focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(change->{if(change<0&&!stopping)halt("Live detenido por otra sesión de audio.");},main).build();
                if(manager.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED)throw new IllegalStateException("Otra aplicación utiliza el audio.");
                if(stopping)return;
                manager.setMode(AudioManager.MODE_IN_COMMUNICATION);modeRequested=true;
                if(!manager.setCommunicationDevice(out))throw new IllegalStateException("Android rechazó el perfil de llamadas.");
            }else{
                out=output();mic=microphone();
                if(out==null)throw new IllegalStateException("Conecta auriculares compatibles.");
                if(mic==null)throw new IllegalStateException("No se encontró el micrófono del móvil.");
            }
            chosenOutput=out.getId();
            if(nativeMode){streamNative(out);return;}
            final int rate=48000;
            int rb=AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
            int tb=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if(rb<=0||tb<=0)throw new IllegalStateException("Formato de audio no compatible.");
            r=new AudioRecord.Builder().setAudioSource(communication?MediaRecorder.AudioSource.VOICE_COMMUNICATION:MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(Math.max(rb,1920)).build();
            t=new AudioTrack.Builder().setAudioAttributes(attrs)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(Math.max(tb,1920)).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).setTransferMode(AudioTrack.MODE_STREAM).build();
            recorder=r;player=t;
            if(r.getState()!=AudioRecord.STATE_INITIALIZED||t.getState()!=AudioTrack.STATE_INITIALIZED)throw new IllegalStateException("No se pudo inicializar audio.");
            if(!communication&&(!r.setPreferredDevice(mic)||!t.setPreferredDevice(out)))throw new IllegalStateException("Android rechazó la ruta de audio.");
            t.setVolume(0f);
            final AudioTrack track=t;
            t.addOnRoutingChangedListener(router->{
                if(routeConfirmed && !validOutput(track.getRoutedDevice()) && !stopping)halt("Ruta de auriculares perdida. Ambiente detenido.");
            },main);
            if(stopping)return;
            r.startRecording();
            if(r.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IllegalStateException("El micrófono no inició.");
            t.play();
            short[] samples=new short[240], silence=new short[240];
            long deadline=SystemClock.elapsedRealtime()+(communication?5000:1500);
            while(!stopping && (!validOutput(t.getRoutedDevice())||!validInput(r.getRoutedDevice()))){
                if(SystemClock.elapsedRealtime()>deadline)throw new IllegalStateException("No se confirmó entrada y salida "+(communication?"Bluetooth. Prueba ambiente inteligente.":"de audio."));
                if(t.write(silence,0,silence.length,AudioTrack.WRITE_NON_BLOCKING)<0)throw new IllegalStateException("No se pudo preparar la salida.");
                r.read(samples,0,samples.length,AudioRecord.READ_NON_BLOCKING);
                SystemClock.sleep(5);
            }
            if(stopping)return;
            routeConfirmed=true;
            if(stopping || !validOutput(t.getRoutedDevice()))return;
            // Do not play microphone frames accumulated while Bluetooth was connecting.
            int drainLimit=Math.min(100,(r.getBufferSizeInFrames()+samples.length-1)/samples.length+2);
            for(int i=0;i<drainLimit&&!stopping;i++){
                if(r.read(samples,0,samples.length,AudioRecord.READ_NON_BLOCKING)<=0)break;
            }
            int originalBuffer=t.getBufferSizeInFrames();
            int burst=240;
            try{burst=Math.max(120,Math.min(960,Integer.parseInt(manager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER))));}catch(RuntimeException ignored){}
            int requested=Math.min(originalBuffer,Math.max(480,burst*2));
            if(requested<originalBuffer)t.setBufferSizeInFrames(requested);
            int underruns=t.getUnderrunCount();
            long nextCheck=SystemClock.elapsedRealtime()+1500;
            audioInfo=" · búfer salida "+Math.round(t.getBufferSizeInFrames()*1000f/rate)+" ms (no es latencia total)";
            if(stopping || !validOutput(t.getRoutedDevice()))return;
            t.setVolume(1f);
            publish(activeReport());
            float previous=0f,hp=0f,voiceHp=0f,voiceLow=0f,presenceLow=0f,gain=0f;
            float noiseFloor=0.003f, gate=1f, speechMix=voice?1f:0f, speechEnvelope=0f, voiceGain=1f;
            float[] band=new float[samples.length], natural=new float[samples.length];
            while(!stopping){
                int n=r.read(samples,0,samples.length);
                if(stopping)break;
                if(n<=0)throw new IllegalStateException("Captura interrumpida ("+n+").");
                AudioDeviceInfo in=r.getRoutedDevice();
                if(!validOutput(t.getRoutedDevice())||!validInput(in)||(communication&&manager.getMode()!=AudioManager.MODE_IN_COMMUNICATION))
                    throw new IllegalStateException("Ruta de audio modificada.");
                // Continuous filters and a slowly adapting noise estimate; no sample-by-sample gate.
                float energy=0f;
                for(int i=0;i<n;i++){
                    float x=samples[i]/32768f;
                    hp=0.995f*(hp+x-previous);
                    voiceHp=0.978f*(voiceHp+x-previous);previous=x;
                    voiceLow+=0.445f*(voiceHp-voiceLow);
                    presenceLow+=0.151f*(voiceLow-presenceLow);
                    float v=voiceLow+0.65f*(voiceLow-presenceLow);
                    band[i]=v; natural[i]=hp; energy+=v*v;
                }
                float rms=(float)Math.sqrt(energy/n);
                if(rms<noiseFloor)noiseFloor+=0.025f*(rms-noiseFloor);
                else if(rms<noiseFloor*2.0f)noiseFloor+=0.0015f*(rms-noiseFloor);
                noiseFloor=Math.max(0.0015f,Math.min(0.035f,noiseFloor));
                float snr=rms/Math.max(noiseFloor,0.0015f);
                float desiredGate=0.28f+0.72f*Math.max(0f,Math.min(1f,(snr-1.25f)/2.5f));
                // Up to 3.9 dB more speech gain than v0.5 at the same slider setting.
                // Use a fast attack and slower release to soften louder syllables.
                speechEnvelope+=(rms>speechEnvelope?0.35f:0.035f)*(rms-speechEnvelope);
                float speechGain=(communication?3.2f:2.5f)/(1f+8.0f*Math.max(0f,speechEnvelope-0.025f));
                float target=level/100f*0.65f;
                float mixTarget=voice?1f:0f;
                for(int i=0;i<n;i++){
                    gate+=(desiredGate>gate?0.015f:0.00035f)*(desiredGate-gate);
                    speechMix+=0.002f*(mixTarget-speechMix);
                    gain+=0.002f*(target-gain);
                    voiceGain+=0.004f*(speechGain-voiceGain);
                    float y=(natural[i]*(1f-speechMix)+band[i]*gate*voiceGain*speechMix)*gain;
                    // Retain original digital peak ceiling and a smooth knee.
                    float abs=Math.abs(y);
                    if(abs>0.18f)y=Math.copySign(0.18f+0.07f*(1f-(float)Math.exp(-(abs-0.18f)/0.07f)),y);
                    y=Math.max(-0.25f,Math.min(0.25f,y));
                    samples[i]=(short)(y*32767f);
                }
                if(stopping)break;
                int offset=0;
                while(offset<n&&!stopping){
                    int written=t.write(samples,offset,n-offset);
                    if(written<=0&&!stopping)throw new IllegalStateException("Reproducción interrumpida ("+written+").");
                    if(written>0)offset+=written;
                }
                // Restore some buffer only if Android reports playback starvation.
                if(SystemClock.elapsedRealtime()>=nextCheck){
                    nextCheck=SystemClock.elapsedRealtime()+1500;
                    int count=t.getUnderrunCount();
                    int current=t.getBufferSizeInFrames();
                    if(count>underruns && current<originalBuffer){
                        t.setBufferSizeInFrames(Math.min(originalBuffer,current+burst));
                        audioInfo=" · búfer salida "+Math.round(t.getBufferSizeInFrames()*1000f/rate)+" ms (no es latencia total)";
                        publish(activeReport());
                    }
                    underruns=count;
                }
            }
        }catch(RuntimeException e){if(!stopping)failure="Ambiente detenido: "+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());}
        finally{
            stopping=true;
            if(t!=null){try{t.setVolume(0f);t.stop();}catch(RuntimeException ignored){}try{t.release();}catch(RuntimeException ignored){}}
            if(r!=null){try{r.stop();}catch(RuntimeException ignored){}try{r.release();}catch(RuntimeException ignored){}}
            if(modeRequested){try{if(Build.VERSION.SDK_INT>=31)manager.clearCommunicationDevice();manager.setMode(AudioManager.MODE_NORMAL);}catch(RuntimeException ignored){}}
            if(focus!=null)try{manager.abandonAudioFocusRequest(focus);}catch(RuntimeException ignored){}
            player=null;recorder=null;running=false;live=false;realtime=false;
            main.post(()->{publish(failure==null?"Ambiente desactivado.":failure);stopSelf();});
        }
    }
    private boolean headsetInputId(int id){
        if(id<=0)return false;
        for(AudioDeviceInfo d:manager.getDevices(AudioManager.GET_DEVICES_INPUTS))
            if(d.getId()==id&&callHeadset(d))return true;
        return false;
    }
    private void streamNative(AudioDeviceInfo out){
        long handle=0;
        try{
            if(!RealtimeEngine.available())throw new IllegalStateException("Motor nativo no disponible. Usa Live Hearing.");
            // Allow the communication policy to settle before opening the native streams.
            long deadline=SystemClock.elapsedRealtime()+4000;
            int input=0;
            while(!stopping&&SystemClock.elapsedRealtime()<deadline){
                AudioDeviceInfo selected=manager.getCommunicationDevice();
                if(selected!=null&&selected.getId()==out.getId()){
                    for(AudioDeviceInfo d:manager.getDevices(AudioManager.GET_DEVICES_INPUTS)){
                        if(callHeadset(d)){input=d.getId();break;}
                    }
                    if(input>0)break;
                }
                SystemClock.sleep(20);
            }
            if(stopping)return;
            handle=RealtimeEngine.open(out.getId(),input);
            if(handle==0)throw new IllegalStateException("AAudio no pudo abrir audio Bluetooth dúplex. Prueba Live Hearing.");
            deadline=SystemClock.elapsedRealtime()+4000;
            boolean approved=false;
            while(!stopping&&SystemClock.elapsedRealtime()<deadline){
                int[] s=RealtimeEngine.stats(handle);
                if(s[0]<0)throw new IllegalStateException("AAudio desconectado ("+s[0]+").");
                AudioDeviceInfo selected=manager.getCommunicationDevice();
                if(s[1]==out.getId()&&headsetInputId(s[2])&&selected!=null&&selected.getId()==out.getId()){
                    RealtimeEngine.enable(handle,s[1],s[2],level);
                    approved=true;break;
                }
                SystemClock.sleep(20);
            }
            if(stopping)return;
            if(!approved)throw new IllegalStateException("No se confirmó la ruta nativa AirPods. Usa Live Hearing.");
            long nextReport=0;
            int xruns=-1;
            while(!stopping){
                int[] s=RealtimeEngine.stats(handle);
                AudioDeviceInfo selected=manager.getCommunicationDevice();
                if(s[0]<0||s[1]!=out.getId()||!headsetInputId(s[2])||selected==null||selected.getId()!=out.getId()||manager.getMode()!=AudioManager.MODE_IN_COMMUNICATION)
                    throw new IllegalStateException("Ruta nativa Bluetooth perdida.");
                RealtimeEngine.setLevel(handle,level);
                long now=SystemClock.elapsedRealtime();
                if(now>=nextReport){
                    if(xruns>=0&&s[6]>xruns)RealtimeEngine.relaxBuffer(handle);
                    xruns=s[6];
                    audioInfo=" · "+s[3]+" Hz · salida "+Math.round(s[4]*1000f/Math.max(1,s[3]))+" ms · "+(s[7]==12?"baja latencia aceptada":"modo normal de Android")+" · cortes "+s[6]+" · bloques incompletos "+s[8]+" (búfer, no latencia total)";
                    publish(activeReport());nextReport=now+1500;
                }
                SystemClock.sleep(20);
            }
        }finally{if(handle!=0)RealtimeEngine.close(handle);}
    }
    @Override public void onDestroy(){
        stopping=true;running=false;
        manager.unregisterAudioDeviceCallback(devices);
        AudioTrack t=player;if(t!=null)try{t.setVolume(0f);t.pause();t.flush();}catch(RuntimeException ignored){}
        AudioRecord r=recorder;if(r!=null)try{r.stop();}catch(RuntimeException ignored){}
        if(failure==null)publish("Ambiente desactivado.");
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
