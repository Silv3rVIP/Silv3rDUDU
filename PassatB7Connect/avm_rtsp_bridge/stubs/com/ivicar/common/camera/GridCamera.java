package com.ivicar.common.camera;

public class GridCamera {
    public enum CameraStatus {
        OPENING,
        OPEN,
        CLOSE
    }

    public static GridCamera getInstance() { return null; }
    public CameraStatus isOpen() { return CameraStatus.CLOSE; }
    public boolean openCamera() { return false; }
}
