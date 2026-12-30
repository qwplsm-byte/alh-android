package cn.alh.android;
public class Native {
    static { System.loadLibrary("alh"); }
    public static native String init(String modelDir);
    public static native byte[] upscale(byte[] rgb, int w, int h, int model);
    public static native byte[] interpolate(byte[] a, byte[] b, int w, int h);
}
