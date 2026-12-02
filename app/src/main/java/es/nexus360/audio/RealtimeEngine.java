package es.nexus360.audio;

final class RealtimeEngine {
    private static final boolean LOADED;
    static {
        boolean ok;
        try { System.loadLibrary("nexusrealtime"); ok=true; }
        catch(LinkageError e){ok=false;}
        LOADED=ok;
    }
    static boolean available(){return LOADED;}
    static native long open(int outputId,int inputId);
    static native int[] stats(long handle);
    static native void enable(long handle,int outputId,int inputId,int level);
    static native void setLevel(long handle,int level);
    static native void relaxBuffer(long handle);
    static native void close(long handle);
}