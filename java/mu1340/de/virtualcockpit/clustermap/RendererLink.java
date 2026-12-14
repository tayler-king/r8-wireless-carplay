package de.virtualcockpit.clustermap;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * altscreen_render's control link (its protocol.h, as upstream's AltscreenControlServer serves it):
 * this side listens on 127.0.0.1:19832, the renderer connects and sends 4-byte records [event,
 * epoch u24 big endian]: 0x81 a picture of the current stream is up, 0x82 the stream ended or the
 * hook went away, 0x83 a waiting picture is up (the Tegra sink has none). [0x02, epoch] asks for
 * the state; the renderer answers whenever it connects anyway. A lost link means no picture.
 */
final class RendererLink implements Runnable {
    static final int PORT = 19832;
    static final int VIDEO_ON = 0x81;
    static final int VIDEO_OFF = 0x82;
    static final int READINESS = 0x02;

    private final ClusterMap map;
    private final int port;
    private int epoch;

    RendererLink(ClusterMap map, int port) {
        this.map = map;
        this.port = port;
    }

    static boolean readFully(InputStream in, byte[] buffer) throws IOException {
        int at = 0;

        while (at < buffer.length) {
            int n = in.read(buffer, at, buffer.length - at);

            if (n < 0) {
                return false;
            }

            at += n;
        }

        return true;
    }

    /**
     * A loopback listener that rebinds at once after an HMI restart (as upstream's), else a plain one
     * (a class library without the unbound socket, or one that refuses it); the plain one's failure
     * is the caller's.
     */
    static ServerSocket listen(int port) throws IOException {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        ServerSocket server = null;

        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(loopback, port), 1);

            return server;
        } catch (Throwable unbound) {
            if (server != null) {
                try {
                    server.close();
                } catch (Throwable ignored) {
                    // never bound
                }
            }

            return new ServerSocket(port, 1, loopback);
        }
    }

    /**
     * The text of a listener's failure when it differs from the last one (a missing network retries
     * quietly).
     */
    static String changed(Throwable error, String last) {
        String text = String.valueOf(error);

        return text.equals(last) ? null : text;
    }

    public void run() {
        String last = null;

        for (; ; ) {
            ServerSocket server = null;

            try {
                server = listen(port);
                map.log("cluster map: renderer link on 127.0.0.1:" + port);
                last = null;

                for (; ; ) {
                    serve(server.accept());
                }
            } catch (Throwable error) {
                String text = changed(error, last);

                if (text != null) {
                    map.log("cluster map: renderer link: " + text);
                    last = text;
                }
            } finally {
                if (server != null) {
                    try {
                        server.close();
                    } catch (IOException ignored) {
                        // closing a listener that failed
                    }
                }
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException interrupted) {
                return;
            }
        }
    }

    void serve(Socket socket) {
        try {
            socket.setTcpNoDelay(true);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            map.log("cluster map: renderer connected");
            epoch = (epoch + 1) & 0xffffff;
            out.write(
                new byte[] {(byte) READINESS, (byte) (epoch >> 16), (byte) (epoch >> 8),
                            (byte) epoch});
            out.flush();
            byte[] record = new byte[4];

            while (readFully(in, record)) {
                int event = record[0] & 0xff;

                if (event == VIDEO_ON) {
                    map.videoChanged(true);
                }
                else if (event == VIDEO_OFF) {
                    map.videoChanged(false);
                }
            }
        } catch (Throwable error) {
            map.log("cluster map: renderer link lost: " + error);
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
                // the renderer is gone either way
            }
            map.videoChanged(false);
        }
    }

    static Thread start(ClusterMap map) {
        Thread thread = new Thread(new RendererLink(map, PORT), "cluster-map-renderer");

        thread.setDaemon(true);
        thread.start();

        return thread;
    }

}
