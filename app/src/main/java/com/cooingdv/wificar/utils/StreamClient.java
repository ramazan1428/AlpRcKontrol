package com.cooingdv.wificar.utils;

import com.cooingdv.wificar.interfaces.OnStreamListener;

public class StreamClient {
    static {
        System.loadLibrary("mjpeg_jni");
    }

    private static volatile StreamClient instance;
    private static OnStreamListener listener;
    private static volatile boolean isActiveFlag = false;
    private boolean serverStarted = false;
    private boolean everStarted = false;

    public static StreamClient getInstance() {
        if (instance == null) {
            synchronized (StreamClient.class) {
                if (instance == null) {
                    instance = new StreamClient();
                }
            }
        }
        return instance;
    }

    public static int functionMessage(int msg) {
        if (listener != null) {
            listener.onReceiver(msg);
        }
        return 1;
    }

    public static int functionPicture(byte[] data, long timestamp, byte flag) {
        if (!isActiveFlag) {
            isActiveFlag = true;
            getInstance().sendCommand(new byte[]{0x64}, 0);
        }
        if (listener != null && data != null) {
            listener.onVideo(data);
        }
        return 1;
    }

    private native int streamCallbackRegister();
    private native int streamCallbackUnregister();
    private native boolean streamIsActive();
    private native int streamSendCommand(byte[] cmd, int flag);
    private native int streamSetModify(String s, int i1, int i2, int i3);
    private native int streamStart();
    private native void streamStartServer();
    private native int streamStop();
    private native int streamStopServer();

    public void setOnStreamListener(OnStreamListener l) {
        listener = l;
    }

    public boolean isActive() {
        return isActiveFlag;
    }

    public synchronized void startServer() {
        if (!serverStarted) {
            serverStarted = true;
            if (!everStarted) {
                everStarted = true;
                new Thread(this::streamStartServer).start();
            } else {
                streamStart();
            }
        }
    }

    public synchronized void stopServer() {
        if (serverStarted) {
            streamStopServer();
            isActiveFlag = false;
            serverStarted = false;
        }
    }

    public void sendCommand(byte[] cmd, int flag) {
        if (serverStarted) {
            streamSendCommand(cmd, flag);
        }
    }
}
