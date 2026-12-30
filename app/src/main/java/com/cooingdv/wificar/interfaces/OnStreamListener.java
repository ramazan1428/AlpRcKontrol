package com.cooingdv.wificar.interfaces;

public interface OnStreamListener {
    void onVideo(byte[] jpegData);
    void onReceiver(int message);
}
