package moe.ouom.neriplayer.core.player.karaoke.engine;

import java.nio.FloatBuffer;

/** JNI names required by the bundled Hexagon backend. */
public final class NpuVocalNativeBridge {
    private NpuVocalNativeBridge() {}
    public static native String lastError();
    public static native long nativeOpen(String dir,String path,int bins,int frames);
    public static native boolean nativeRun(long session,FloatBuffer x,FloatBuffer y);
    public static native void nativeClose(long session);
}
