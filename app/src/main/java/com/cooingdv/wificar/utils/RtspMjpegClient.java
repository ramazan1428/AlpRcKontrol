package com.cooingdv.wificar.utils;

import com.cooingdv.wificar.interfaces.OnStreamListener;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Pure-Java RTSP/RTP-MJPEG (RFC 2435) + UDP 7099 client for CooingDV 192.168.1.1 devices.
 * Connects to rtsp://<host>:7070/webcam for live MJPEG video and <host>:7099 for heartbeat & control.
 */
public class RtspMjpegClient {

    public interface StatusCallback {
        void onStatus(String message);
    }

    private final String host;
    private final int rtspPort;
    private final int controlPort;
    private final OnStreamListener streamListener;
    private final StatusCallback statusCallback;

    private volatile boolean running = false;
    private volatile boolean active = false;

    private DatagramSocket controlSocket;
    private InetAddress targetAddr;
    private Thread rtspThread;
    private Thread heartbeatThread;
    private Thread controlRecvThread;

    // Last custom quantization tables (for q >= 128)
    private byte[] cachedQt = null;
    private int cachedQtPrecision = 0;

    // RFC 2435 Appendix A standard luminance and chrominance quantization tables
    private static final int[] JPEG_LUMA_QUANTIZER = {
            16, 11, 12, 14, 12, 10, 16, 14,
            13, 14, 18, 17, 16, 19, 24, 40,
            26, 24, 22, 22, 24, 49, 35, 37,
            29, 40, 58, 51, 61, 60, 57, 51,
            56, 55, 64, 72, 92, 78, 64, 68,
            87, 69, 55, 56, 80, 109, 81, 87,
            95, 98, 103, 104, 103, 62, 77, 113,
            121, 112, 100, 120, 92, 101, 103, 99
    };

    private static final int[] JPEG_CHROMA_QUANTIZER = {
            17, 18, 18, 24, 21, 24, 47, 26,
            26, 47, 99, 66, 56, 66, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99,
            99, 99, 99, 99, 99, 99, 99, 99
    };

    // Standard zig-zag order for scaling Annex K tables into DQT order
    private static final int[] ZIGZAG = {
            0,  1,  8, 16,  9,  2,  3, 10,
            17, 24, 32, 25, 18, 11,  4,  5,
            12, 19, 26, 33, 40, 48, 41, 34,
            27, 20, 13,  6,  7, 14, 21, 28,
            35, 42, 49, 56, 57, 50, 43, 36,
            29, 22, 15, 23, 30, 37, 44, 51,
            58, 59, 52, 45, 38, 31, 39, 46,
            53, 60, 61, 54, 47, 55, 62, 63
    };

    private static final byte[] LUM_DC_CODELENS = {0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0};
    private static final byte[] LUM_DC_SYMBOLS = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11};

    private static final byte[] LUM_AC_CODELENS = {0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7d};
    private static final byte[] LUM_AC_SYMBOLS = {
            0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12,
            0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
            0x22, 0x71, 0x14, 0x32, (byte) 0x81, (byte) 0x91, (byte) 0xa1, 0x08,
            0x23, 0x42, (byte) 0xb1, (byte) 0xc1, 0x15, 0x52, (byte) 0xd1, (byte) 0xf0,
            0x24, 0x33, 0x62, 0x72, (byte) 0x82, 0x09, 0x0a, 0x16,
            0x17, 0x18, 0x19, 0x1a, 0x25, 0x26, 0x27, 0x28,
            0x29, 0x2a, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39,
            0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49,
            0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59,
            0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
            0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79,
            0x7a, (byte) 0x83, (byte) 0x84, (byte) 0x85, (byte) 0x86, (byte) 0x87, (byte) 0x88, (byte) 0x89,
            (byte) 0x8a, (byte) 0x92, (byte) 0x93, (byte) 0x94, (byte) 0x95, (byte) 0x96, (byte) 0x97, (byte) 0x98,
            (byte) 0x99, (byte) 0x9a, (byte) 0xa2, (byte) 0xa3, (byte) 0xa4, (byte) 0xa5, (byte) 0xa6, (byte) 0xa7,
            (byte) 0xa8, (byte) 0xa9, (byte) 0xaa, (byte) 0xb2, (byte) 0xb3, (byte) 0xb4, (byte) 0xb5, (byte) 0xb6,
            (byte) 0xb7, (byte) 0xb8, (byte) 0xb9, (byte) 0xba, (byte) 0xc2, (byte) 0xc3, (byte) 0xc4, (byte) 0xc5,
            (byte) 0xc6, (byte) 0xc7, (byte) 0xc8, (byte) 0xc9, (byte) 0xca, (byte) 0xd2, (byte) 0xd3, (byte) 0xd4,
            (byte) 0xd5, (byte) 0xd6, (byte) 0xd7, (byte) 0xd8, (byte) 0xd9, (byte) 0xda, (byte) 0xe1, (byte) 0xe2,
            (byte) 0xe3, (byte) 0xe4, (byte) 0xe5, (byte) 0xe6, (byte) 0xe7, (byte) 0xe8, (byte) 0xe9, (byte) 0xea,
            (byte) 0xf1, (byte) 0xf2, (byte) 0xf3, (byte) 0xf4, (byte) 0xf5, (byte) 0xf6, (byte) 0xf7, (byte) 0xf8,
            (byte) 0xf9, (byte) 0xfa
    };

    private static final byte[] CHM_DC_CODELENS = {0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0};
    private static final byte[] CHM_DC_SYMBOLS = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11};

    private static final byte[] CHM_AC_CODELENS = {0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77};
    private static final byte[] CHM_AC_SYMBOLS = {
            0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21,
            0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71,
            0x13, 0x22, 0x32, (byte) 0x81, 0x08, 0x14, 0x42, (byte) 0x91,
            (byte) 0xa1, (byte) 0xb1, (byte) 0xc1, 0x09, 0x23, 0x33, 0x52, (byte) 0xf0,
            0x15, 0x62, 0x72, (byte) 0xd1, 0x0a, 0x16, 0x24, 0x34,
            (byte) 0xe1, 0x25, (byte) 0xf1, 0x17, 0x18, 0x19, 0x1a, 0x26,
            0x27, 0x28, 0x29, 0x2a, 0x35, 0x36, 0x37, 0x38,
            0x39, 0x3a, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48,
            0x49, 0x4a, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58,
            0x59, 0x5a, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68,
            0x69, 0x6a, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78,
            0x79, 0x7a, (byte) 0x82, (byte) 0x83, (byte) 0x84, (byte) 0x85, (byte) 0x86, (byte) 0x87,
            (byte) 0x88, (byte) 0x89, (byte) 0x8a, (byte) 0x92, (byte) 0x93, (byte) 0x94, (byte) 0x95, (byte) 0x96,
            (byte) 0x97, (byte) 0x98, (byte) 0x99, (byte) 0x9a, (byte) 0xa2, (byte) 0xa3, (byte) 0xa4, (byte) 0xa5,
            (byte) 0xa6, (byte) 0xa7, (byte) 0xa8, (byte) 0xa9, (byte) 0xaa, (byte) 0xb2, (byte) 0xb3, (byte) 0xb4,
            (byte) 0xb5, (byte) 0xb6, (byte) 0xb7, (byte) 0xb8, (byte) 0xb9, (byte) 0xba, (byte) 0xc2, (byte) 0xc3,
            (byte) 0xc4, (byte) 0xc5, (byte) 0xc6, (byte) 0xc7, (byte) 0xc8, (byte) 0xc9, (byte) 0xca, (byte) 0xd2,
            (byte) 0xd3, (byte) 0xd4, (byte) 0xd5, (byte) 0xd6, (byte) 0xd7, (byte) 0xd8, (byte) 0xd9, (byte) 0xda,
            (byte) 0xe2, (byte) 0xe3, (byte) 0xe4, (byte) 0xe5, (byte) 0xe6, (byte) 0xe7, (byte) 0xe8, (byte) 0xe9,
            (byte) 0xea, (byte) 0xf2, (byte) 0xf3, (byte) 0xf4, (byte) 0xf5, (byte) 0xf6, (byte) 0xf7, (byte) 0xf8,
            (byte) 0xf9, (byte) 0xfa
    };

    public RtspMjpegClient(String host, int rtspPort, int controlPort,
                           OnStreamListener streamListener, StatusCallback statusCallback) {
        this.host = host;
        this.rtspPort = rtspPort;
        this.controlPort = controlPort;
        this.streamListener = streamListener;
        this.statusCallback = statusCallback;
    }

    public boolean isActive() {
        return active;
    }

    public synchronized void start() {
        if (running) return;
        running = true;

        try {
            targetAddr = InetAddress.getByName(host);
            controlSocket = new DatagramSocket();
            controlSocket.setSoTimeout(1500);
        } catch (Exception e) {
            emitStatus("UDP 7099 hatası: " + e.getMessage());
        }

        // 1. UDP 7099 heartbeat thread ({0x01, 0x01} every 1s - keeps RTSP camera active!)
        heartbeatThread = new Thread(() -> {
            byte[] hb = new byte[]{0x01, 0x01};
            while (running) {
                sendRawUdp(hb);
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException ignored) {
                    break;
                }
            }
        }, "cooingdv-7099-hb");
        heartbeatThread.start();

        // 2. UDP 7099 reply listener thread (detects car telemetry/module ID)
        controlRecvThread = new Thread(() -> {
            byte[] buf = new byte[256];
            while (running && controlSocket != null && !controlSocket.isClosed()) {
                try {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    controlSocket.receive(pkt);
                    if (pkt.getLength() > 0) {
                        active = true;
                    }
                } catch (SocketTimeoutException ignored) {
                } catch (Exception ignored) {
                    if (!running) break;
                }
            }
        }, "cooingdv-7099-rx");
        controlRecvThread.start();

        // 3. RTSP/RTP-MJPEG video thread
        rtspThread = new Thread(this::runRtspLoop, "cooingdv-rtsp");
        rtspThread.start();
    }

    public synchronized void stop() {
        running = false;
        active = false;
        if (controlSocket != null) {
            try {
                // Leave control mode gracefully
                sendRawUdp(new byte[]{0x08, 0x01});
            } catch (Exception ignored) {
            }
            try {
                controlSocket.close();
            } catch (Exception ignored) {
            }
            controlSocket = null;
        }
        if (heartbeatThread != null) heartbeatThread.interrupt();
        if (controlRecvThread != null) controlRecvThread.interrupt();
        if (rtspThread != null) rtspThread.interrupt();
    }

    /**
     * Sends a CooingDV car drive packet over UDP 7099.
     * Wraps the 5-byte MCU car frame with the 0x03 control prefix used on port 7099.
     */
    public void sendDrivePacket(int steering, int throttle, int flags) {
        if (!running) return;
        byte[] pkt = new byte[]{
                (byte) 0x03,
                (byte) 0x33,
                (byte) steering,
                (byte) throttle,
                (byte) flags,
                (byte) 0x88
        };
        sendRawUdp(pkt);
    }

    private void sendRawUdp(byte[] data) {
        DatagramSocket sock = controlSocket;
        InetAddress addr = targetAddr;
        if (sock == null || sock.isClosed() || addr == null) return;
        try {
            DatagramPacket pkt = new DatagramPacket(data, data.length, addr, controlPort);
            sock.send(pkt);
        } catch (Exception ignored) {
        }
    }

    private void runRtspLoop() {
        String baseUrl = "rtsp://" + host + ":" + rtspPort + "/webcam";
        while (running) {
            Socket tcp = null;
            DatagramSocket rtpSock = null;
            try {
                emitStatus("RTSP bağlanıyor: " + baseUrl + " ...");
                tcp = new Socket();
                tcp.connect(new InetSocketAddress(host, rtspPort), 4000);
                tcp.setSoTimeout(5000);

                OutputStream out = tcp.getOutputStream();
                BufferedInputStream in = new BufferedInputStream(tcp.getInputStream(), 16384);

                int cseq = 1;

                // DESCRIBE
                String descReq = "DESCRIBE " + baseUrl + " RTSP/1.0\r\n"
                        + "CSeq: " + (cseq++) + "\r\n"
                        + "Accept: application/sdp\r\n"
                        + "User-Agent: AlpRcKontrol\r\n\r\n";
                out.write(descReq.getBytes(StandardCharsets.US_ASCII));
                out.flush();

                RtspResponse descResp = readRtspResponse(in);
                if (descResp == null || descResp.statusCode != 200) {
                    emitStatus("RTSP DESCRIBE yanıtı: " + (descResp == null ? "yok" : descResp.statusCode)
                            + " (" + host + ":" + rtspPort + ")");
                    sleepQuiet(2000);
                    continue;
                }

                String trackUrl = extractTrackUrl(baseUrl, descResp.body);

                // Try UDP transport first (native to CooingDV cameras)
                rtpSock = new DatagramSocket();
                rtpSock.setSoTimeout(4000);
                int rtpPort = rtpSock.getLocalPort();
                int rtcpPort = rtpPort + 1;

                boolean useTcpInterleaved = false;
                String setupReq = "SETUP " + trackUrl + " RTSP/1.0\r\n"
                        + "CSeq: " + (cseq++) + "\r\n"
                        + "Transport: RTP/AVP;unicast;client_port=" + rtpPort + "-" + rtcpPort + "\r\n"
                        + "User-Agent: AlpRcKontrol\r\n\r\n";
                out.write(setupReq.getBytes(StandardCharsets.US_ASCII));
                out.flush();

                RtspResponse setupResp = readRtspResponse(in);
                if (setupResp != null && setupResp.statusCode == 461) {
                    // Fallback to TCP interleaved
                    useTcpInterleaved = true;
                    rtpSock.close();
                    rtpSock = null;
                    setupReq = "SETUP " + trackUrl + " RTSP/1.0\r\n"
                            + "CSeq: " + (cseq++) + "\r\n"
                            + "Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n"
                            + "User-Agent: AlpRcKontrol\r\n\r\n";
                    out.write(setupReq.getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    setupResp = readRtspResponse(in);
                }

                if (setupResp == null || setupResp.statusCode != 200) {
                    emitStatus("RTSP SETUP hatası: " + (setupResp == null ? "yok" : setupResp.statusCode));
                    sleepQuiet(2000);
                    continue;
                }

                String sessionId = extractSessionId(setupResp.headers);

                // PLAY
                StringBuilder playReq = new StringBuilder();
                playReq.append("PLAY ").append(baseUrl).append(" RTSP/1.0\r\n");
                playReq.append("CSeq: ").append(cseq++).append("\r\n");
                if (sessionId != null) {
                    playReq.append("Session: ").append(sessionId).append("\r\n");
                }
                playReq.append("Range: npt=0.000-\r\n");
                playReq.append("User-Agent: AlpRcKontrol\r\n\r\n");
                out.write(playReq.toString().getBytes(StandardCharsets.US_ASCII));
                out.flush();

                RtspResponse playResp = readRtspResponse(in);
                if (playResp == null || playResp.statusCode != 200) {
                    emitStatus("RTSP PLAY hatası: " + (playResp == null ? "yok" : playResp.statusCode));
                    sleepQuiet(2000);
                    continue;
                }

                active = true;
                emitStatus("RTSP bağlı (" + host + ":" + rtspPort + ") - Görüntü bekleniyor...");

                if (useTcpInterleaved) {
                    receiveRtpTcp(in);
                } else {
                    receiveRtpUdp(rtpSock, tcp, out, baseUrl, sessionId, cseq);
                }
            } catch (Exception e) {
                emitStatus("RTSP (" + host + ":" + rtspPort + "): " + e.getMessage());
                sleepQuiet(2000);
            } finally {
                if (rtpSock != null) {
                    try { rtpSock.close(); } catch (Exception ignored) {}
                }
                if (tcp != null) {
                    try { tcp.close(); } catch (Exception ignored) {}
                }
            }
        }
    }

    private void receiveRtpUdp(DatagramSocket rtpSock, Socket tcp, OutputStream rtspOut,
                               String baseUrl, String sessionId, int cseq) throws IOException {
        byte[] packetBuf = new byte[65536];
        RtpJpegAssembler assembler = new RtpJpegAssembler();
        long lastKeepalive = System.currentTimeMillis();
        int timeouts = 0;

        while (running) {
            DatagramPacket pkt = new DatagramPacket(packetBuf, packetBuf.length);
            try {
                rtpSock.receive(pkt);
                timeouts = 0;
                byte[] jpeg = assembler.feedRtpPacket(packetBuf, pkt.getLength());
                if (jpeg != null && streamListener != null) {
                    streamListener.onVideo(jpeg);
                }
            } catch (SocketTimeoutException te) {
                timeouts++;
                if (timeouts >= 3) {
                    throw te; // Trigger reconnect
                }
            }

            long now = System.currentTimeMillis();
            if (now - lastKeepalive > 20000 && !tcp.isClosed()) {
                lastKeepalive = now;
                try {
                    StringBuilder opt = new StringBuilder();
                    opt.append("OPTIONS ").append(baseUrl).append(" RTSP/1.0\r\n");
                    opt.append("CSeq: ").append(cseq++).append("\r\n");
                    if (sessionId != null) opt.append("Session: ").append(sessionId).append("\r\n");
                    opt.append("\r\n");
                    rtspOut.write(opt.toString().getBytes(StandardCharsets.US_ASCII));
                    rtspOut.flush();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void receiveRtpTcp(BufferedInputStream in) throws IOException {
        RtpJpegAssembler assembler = new RtpJpegAssembler();
        while (running) {
            int b = in.read();
            if (b < 0) break;
            if (b != '$') continue;
            int channel = in.read();
            int lenHi = in.read();
            int lenLo = in.read();
            if (channel < 0 || lenHi < 0 || lenLo < 0) break;
            int len = ((lenHi & 0xFF) << 8) | (lenLo & 0xFF);
            byte[] data = new byte[len];
            int off = 0;
            while (off < len) {
                int r = in.read(data, off, len - off);
                if (r < 0) return;
                off += r;
            }
            if (channel == 0) {
                byte[] jpeg = assembler.feedRtpPacket(data, len);
                if (jpeg != null && streamListener != null) {
                    streamListener.onVideo(jpeg);
                }
            }
        }
    }

    private class RtpJpegAssembler {
        private final ByteArrayOutputStream frameBuf = new ByteArrayOutputStream(32768);
        private long currentTimestamp = -1;
        private int currentType = 1;
        private int currentQ = 50;
        private int currentWidth = 0;
        private int currentHeight = 0;
        private int currentDri = 0;
        private byte[] frameQt = null;
        private int frameQtPrecision = 0;
        private boolean hasStart = false;

        byte[] feedRtpPacket(byte[] pkt, int len) {
            if (len < 12) return null;

            int vpxcc = pkt[0] & 0xFF;
            int version = (vpxcc >> 6) & 0x03;
            if (version != 2) return null;

            boolean hasPadding = ((vpxcc >> 5) & 1) != 0;
            boolean hasExt = ((vpxcc >> 4) & 1) != 0;
            int csrcCount = vpxcc & 0x0F;

            int mpt = pkt[1] & 0xFF;
            boolean marker = (mpt & 0x80) != 0;
            int payloadType = mpt & 0x7F;
            if (payloadType != 26) return null; // RFC 2435 JPEG PT = 26

            long timestamp = ((pkt[4] & 0xFFL) << 24)
                    | ((pkt[5] & 0xFFL) << 16)
                    | ((pkt[6] & 0xFFL) << 8)
                    | (pkt[7] & 0xFFL);

            int offset = 12 + csrcCount * 4;
            if (hasExt) {
                if (offset + 4 > len) return null;
                int extWords = ((pkt[offset + 2] & 0xFF) << 8) | (pkt[offset + 3] & 0xFF);
                offset += 4 + extWords * 4;
            }
            int end = len;
            if (hasPadding && end > offset) {
                int padLen = pkt[end - 1] & 0xFF;
                end -= padLen;
            }
            if (offset + 8 > end) return null;

            // RFC 2435 JPEG Main Header (8 bytes)
            int fragOffset = ((pkt[offset + 1] & 0xFF) << 16)
                    | ((pkt[offset + 2] & 0xFF) << 8)
                    | (pkt[offset + 3] & 0xFF);
            int type = pkt[offset + 4] & 0xFF;
            int q = pkt[offset + 5] & 0xFF;
            int width = (pkt[offset + 6] & 0xFF) * 8;
            int height = (pkt[offset + 7] & 0xFF) * 8;
            offset += 8;

            int dri = 0;
            if ((type & 0x40) != 0) {
                if (offset + 4 > end) return null;
                dri = ((pkt[offset] & 0xFF) << 8) | (pkt[offset + 1] & 0xFF);
                offset += 4;
            }

            if (fragOffset == 0) {
                frameBuf.reset();
                currentTimestamp = timestamp;
                currentType = type & 0x3F;
                currentQ = q;
                currentWidth = width;
                currentHeight = height;
                currentDri = dri;
                frameQt = null;
                frameQtPrecision = 0;
                hasStart = true;

                if (q >= 128) {
                    if (offset + 4 > end) {
                        hasStart = false;
                        return null;
                    }
                    int precision = pkt[offset + 1] & 0xFF;
                    int qtLen = ((pkt[offset + 2] & 0xFF) << 8) | (pkt[offset + 3] & 0xFF);
                    offset += 4;
                    if (qtLen > 0 && offset + qtLen <= end) {
                        byte[] qt = new byte[qtLen];
                        System.arraycopy(pkt, offset, qt, 0, qtLen);
                        frameQt = qt;
                        frameQtPrecision = precision;
                        cachedQt = qt;
                        cachedQtPrecision = precision;
                        offset += qtLen;
                    } else if (cachedQt != null) {
                        frameQt = cachedQt;
                        frameQtPrecision = cachedQtPrecision;
                    }
                }
            } else {
                if (!hasStart || timestamp != currentTimestamp) {
                    return null;
                }
            }

            if (offset < end) {
                frameBuf.write(pkt, offset, end - offset);
            }

            if (marker && hasStart) {
                hasStart = false;
                byte[] scanData = frameBuf.toByteArray();
                frameBuf.reset();
                return buildJpeg(scanData, currentType, currentQ, currentWidth, currentHeight,
                        currentDri, frameQt, frameQtPrecision);
            }
            return null;
        }
    }

    public static byte[] buildJpeg(byte[] scanData, int type, int q, int width, int height,
                                   int dri, byte[] customQt, int qtPrecision) {
        if (scanData == null || scanData.length < 4) return null;

        // If camera already sent a complete JPEG starting with SOI (FF D8)
        if ((scanData[0] & 0xFF) == 0xFF && (scanData[1] & 0xFF) == 0xD8) {
            return scanData;
        }
        if (width <= 0 || height <= 0) return null;

        ByteArrayOutputStream out = new ByteArrayOutputStream(scanData.length + 700);
        // SOI
        out.write(0xFF);
        out.write(0xD8);

        // DQT
        if (q >= 128 && customQt != null && customQt.length >= 64) {
            int lumaLen = ((qtPrecision & 1) != 0) ? 128 : 64;
            int chromaLen = ((qtPrecision & 2) != 0) ? 128 : 64;
            if (customQt.length >= lumaLen) {
                writeDqt(out, 0, (qtPrecision & 1) != 0 ? 1 : 0, customQt, 0, lumaLen);
            }
            if (customQt.length >= lumaLen + chromaLen) {
                writeDqt(out, 1, (qtPrecision & 2) != 0 ? 1 : 0, customQt, lumaLen, chromaLen);
            } else {
                writeDqt(out, 1, (qtPrecision & 1) != 0 ? 1 : 0, customQt, 0, Math.min(lumaLen, customQt.length));
            }
        } else {
            int clampedQ = Math.max(1, Math.min(99, q == 0 ? 50 : q));
            byte[] luma = makeQuantTable(JPEG_LUMA_QUANTIZER, clampedQ);
            byte[] chroma = makeQuantTable(JPEG_CHROMA_QUANTIZER, clampedQ);
            writeDqt(out, 0, 0, luma, 0, 64);
            writeDqt(out, 1, 0, chroma, 0, 64);
        }

        // Optional DRI
        if (dri > 0) {
            out.write(0xFF);
            out.write(0xDD);
            out.write(0x00);
            out.write(0x04);
            out.write((dri >> 8) & 0xFF);
            out.write(dri & 0xFF);
        }

        // SOF0
        out.write(0xFF);
        out.write(0xC0);
        out.write(0x00);
        out.write(0x11); // length 17
        out.write(0x08); // 8-bit precision
        out.write((height >> 8) & 0xFF);
        out.write(height & 0xFF);
        out.write((width >> 8) & 0xFF);
        out.write(width & 0xFF);
        out.write(0x03); // 3 components
        // Y component: 4:2:2 (0x21) for type 0, 4:2:0 (0x22) for type 1
        out.write(0x01);
        out.write((type == 0) ? 0x21 : 0x22);
        out.write(0x00); // QT 0
        // Cb component
        out.write(0x02);
        out.write(0x11);
        out.write(0x01); // QT 1
        // Cr component
        out.write(0x03);
        out.write(0x11);
        out.write(0x01); // QT 1

        // DHT (standard RFC 2435 Huffman tables)
        writeDht(out, 0x00, LUM_DC_CODELENS, LUM_DC_SYMBOLS);
        writeDht(out, 0x10, LUM_AC_CODELENS, LUM_AC_SYMBOLS);
        writeDht(out, 0x01, CHM_DC_CODELENS, CHM_DC_SYMBOLS);
        writeDht(out, 0x11, CHM_AC_CODELENS, CHM_AC_SYMBOLS);

        // SOS
        out.write(0xFF);
        out.write(0xDA);
        out.write(0x00);
        out.write(0x0C);
        out.write(0x03);
        out.write(0x01); out.write(0x00);
        out.write(0x02); out.write(0x11);
        out.write(0x03); out.write(0x11);
        out.write(0x00); out.write(0x3F); out.write(0x00);

        // Entropy-coded scan data
        out.write(scanData, 0, scanData.length);

        // Append EOI if missing
        int n = scanData.length;
        if (n < 2 || (scanData[n - 2] & 0xFF) != 0xFF || (scanData[n - 1] & 0xFF) != 0xD9) {
            out.write(0xFF);
            out.write(0xD9);
        }

        return out.toByteArray();
    }

    private static byte[] makeQuantTable(int[] base, int q) {
        int factor = (q < 50) ? (5000 / q) : (200 - 2 * q);
        byte[] table = new byte[64];
        for (int i = 0; i < 64; i++) {
            int val = (base[i] * factor + 50) / 100;
            if (val < 1) val = 1;
            if (val > 255) val = 255;
            table[i] = (byte) val;
        }
        return table;
    }

    private static void writeDqt(ByteArrayOutputStream out, int tableId, int precision,
                                 byte[] data, int off, int len) {
        out.write(0xFF);
        out.write(0xDB);
        int segLen = 3 + len;
        out.write((segLen >> 8) & 0xFF);
        out.write(segLen & 0xFF);
        out.write(((precision & 0x0F) << 4) | (tableId & 0x0F));
        out.write(data, off, len);
    }

    private static void writeDht(ByteArrayOutputStream out, int tableInfo,
                                 byte[] codelens, byte[] symbols) {
        out.write(0xFF);
        out.write(0xC4);
        int segLen = 3 + codelens.length + symbols.length;
        out.write((segLen >> 8) & 0xFF);
        out.write(segLen & 0xFF);
        out.write(tableInfo & 0xFF);
        out.write(codelens, 0, codelens.length);
        out.write(symbols, 0, symbols.length);
    }

    private static class RtspResponse {
        int statusCode;
        String headers;
        String body;
    }

    private RtspResponse readRtspResponse(InputStream in) throws IOException {
        ByteArrayOutputStream headerBuf = new ByteArrayOutputStream();
        int prev3 = 0, prev2 = 0, prev1 = 0;
        while (true) {
            int b = in.read();
            if (b < 0) return null;
            headerBuf.write(b);
            if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') {
                break;
            }
            prev3 = prev2;
            prev2 = prev1;
            prev1 = b;
            if (headerBuf.size() > 16384) return null;
        }

        String headerStr = headerBuf.toString("UTF-8");
        RtspResponse resp = new RtspResponse();
        resp.headers = headerStr;

        String[] lines = headerStr.split("\r\n");
        if (lines.length > 0) {
            String[] parts = lines[0].split(" ");
            if (parts.length >= 2) {
                try {
                    resp.statusCode = Integer.parseInt(parts[1].trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }

        int contentLen = 0;
        for (String line : lines) {
            if (line.toLowerCase(Locale.US).startsWith("content-length:")) {
                try {
                    contentLen = Integer.parseInt(line.substring(15).trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }

        if (contentLen > 0 && contentLen < 65536) {
            byte[] bodyBytes = new byte[contentLen];
            int off = 0;
            while (off < contentLen) {
                int r = in.read(bodyBytes, off, contentLen - off);
                if (r < 0) break;
                off += r;
            }
            resp.body = new String(bodyBytes, 0, off, StandardCharsets.UTF_8);
        } else {
            resp.body = "";
        }
        return resp;
    }

    private static String extractTrackUrl(String baseUrl, String sdp) {
        if (sdp == null || sdp.isEmpty()) return baseUrl;
        boolean inVideo = false;
        String videoControl = null;
        String anyControl = null;
        for (String raw : sdp.split("\r?\n")) {
            String line = raw.trim();
            if (line.startsWith("m=")) {
                inVideo = line.startsWith("m=video");
            } else if (line.startsWith("a=control:")) {
                String ctrl = line.substring("a=control:".length()).trim();
                if (!"*".equals(ctrl) && !ctrl.isEmpty()) {
                    anyControl = ctrl;
                    if (inVideo) videoControl = ctrl;
                }
            }
        }
        String chosen = videoControl != null ? videoControl : anyControl;
        if (chosen == null) return baseUrl;
        if (chosen.startsWith("rtsp://")) return chosen;
        if (baseUrl.endsWith("/")) return baseUrl + chosen;
        return baseUrl + "/" + chosen;
    }

    private static String extractSessionId(String headers) {
        if (headers == null) return null;
        for (String line : headers.split("\r?\n")) {
            if (line.toLowerCase(Locale.US).startsWith("session:")) {
                String val = line.substring("session:".length()).trim();
                int semi = val.indexOf(';');
                return semi >= 0 ? val.substring(0, semi).trim() : val;
            }
        }
        return null;
    }

    private void emitStatus(String msg) {
        if (statusCallback != null) {
            statusCallback.onStatus(msg);
        }
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
