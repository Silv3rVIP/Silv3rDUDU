package cn.ivicar.sdk.nativelib;

public class RtspNative {
    public RtspNative() {}
    public void init(int fps, int port) {}
    public void start() {}
    public void stop() {}
    public void clean() {}
    public native void feedH264Data(byte[] data);
    public int getStatus() { return 0; }
}
