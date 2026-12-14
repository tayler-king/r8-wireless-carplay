package de.virtualcockpit.clustermap;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * The hook's bus (hook/framework/bus_protocol.h): this side listens on 127.0.0.1:19810 and the hook
 * in dio_manager connects. Frames are a 16-byte big-endian header ('CPHB', seq u32, type u16, flags
 * u8, 0, length u32) and the payload. This side sends, on connect and on change: CMD_ALT_CFG
 * (0x011B, binary [u8 cluster stream on][u8 0: the phone's cards unless route guidance runs in the
 * cockpit][u8 2: the cards on the right]), which the hook reads before it advertises the cluster
 * display to the next phone; and CMD_ALT_ZONE (0x0111, binary [u8 view area 0 full / 1 Sport / 2
 * Classic][u16 little-endian duration ms]), which it turns into the phone's updateViewArea.
 *
 * <p>When the route guidance archive (carplay-rgi.jar) is installed, its bus rides on this socket
 * ({@link RgiBus}): every frame the hook sends also goes to that bus (route guidance, 0x0020, among
 * them), and the frames that bus sends go to the hook, numbered in this side's sequence. Without it
 * the hook's events are read and dropped (route guidance is counted).
 */
final class HookBus implements Runnable {
    static final int PORT = 19810;
    static final int MAGIC = 0x43504842;
    static final int HEADER = 16;
    static final int MAX_PAYLOAD = 128 * 1024;
    static final int EVT_HELLO = 0x0001;
    static final int EVT_RGD_UPDATE = 0x0020;
    static final int CMD_ALT_ZONE = 0x0111;
    static final int CMD_ALT_ZONE_ACK = 0x0112;
    static final int CMD_ALT_CFG = 0x011B;
    static final int FLAG_STICKY = 0x01;
    static final int FLAG_BINARY = 0x02;
    static final int ZONE_DURATION_MS = 250;
    static final int URL_MODE_MAP_WHEN_RGI = 0;
    static final int LAYOUT_RIGHT = 2;
    static final long RGI_POLL_MS = 1000;

    private final ClusterMap map;
    private final int port;
    private final RgiBus rgi;
    private OutputStream out;
    private int seq;
    private int routeUpdates;

    HookBus(ClusterMap map, int port) {
        this(map, port, RgiBus.CLASS);
    }

    /** RGI_BUS: the route guidance bus class to carry when it is loadable, or null for none. */
    HookBus(ClusterMap map, int port, String rgiBus) {
        this.map = map;
        this.port = port;
        RgiBus attached = null;

        try {
            attached = RgiBus.attach(map, rgiBus);
        } catch (Throwable error) {
            map.log("cluster map: route guidance bus: " + error);
        }
        this.rgi = attached;
    }

    static int u16(byte[] b, int at) {
        return (b[at] & 0xff) << 8 | (b[at + 1] & 0xff);
    }

    static int u32(byte[] b, int at) {
        return (b[at] & 0xff) << 24
               | (b[at + 1] & 0xff) << 16
               | (b[at + 2] & 0xff) << 8
               | (b[at + 3] & 0xff);
    }

    static byte[] frame(int seq, int type, int flags, byte[] payload) {
        byte[] f = new byte[HEADER + payload.length];
        int[] words = {MAGIC, seq};

        for (int w = 0; w < 2; w++) {
            for (int i = 0; i < 4; i++) {
                f[w * 4 + i] = (byte) (words[w] >>> (24 - 8 * i));
            }
        }

        f[8] = (byte) (type >> 8);
        f[9] = (byte) type;
        f[10] = (byte) flags;
        f[11] = 0;

        for (int i = 0; i < 4; i++) {
            f[12 + i] = (byte) (payload.length >>> (24 - 8 * i));
        }

        System.arraycopy(payload, 0, f, HEADER, payload.length);

        return f;
    }

    static byte[] zonePayload(int zone) {
        return new byte[] {
                   (byte) zone, (byte) (ZONE_DURATION_MS & 0xff), (byte) (ZONE_DURATION_MS >> 8)
        };
    }

    static byte[] configPayload(boolean enabled) {
        return new byte[] {
                   (byte) (enabled ? 1 : 0), (byte) URL_MODE_MAP_WHEN_RGI, (byte) LAYOUT_RIGHT
        };
    }

    /**
     * Sends a frame; a no-op while the hook is not connected (it gets the current state when it
     * connects).
     */
    private synchronized boolean send(int type, int flags, byte[] payload) {
        if (out == null) {
            return false;
        }

        try {
            out.write(frame(++seq, type, flags, payload));
            out.flush();

            return true;
        } catch (IOException error) {
            map.log("cluster map: bus write failed: " + error);
            out = null;

            return false;
        }
    }

    /**
     * Writes a whole frame of the route guidance bus to the hook, renumbered in this side's sequence.
     */
    synchronized boolean sendFrame(byte[] f) {
        if (out == null) {
            return false;
        }

        if (f.length < HEADER || u32(f, 0) != MAGIC || u32(f, 12) != f.length - HEADER) {
            map.log("cluster map: route guidance bus sent a bad frame; dropped");

            return false;
        }

        int n = ++seq;

        for (int i = 0; i < 4; i++) {
            f[4 + i] = (byte) (n >>> (24 - 8 * i));
        }

        try {
            out.write(f);
            out.flush();

            return true;
        } catch (IOException error) {
            map.log("cluster map: bus write failed: " + error);
            out = null;

            return false;
        }
    }

    /** Asks the hook for view area ZONE. */
    void sendZone(int zone) {
        if (send(CMD_ALT_ZONE, FLAG_BINARY, zonePayload(zone))) {
            map.log("cluster map: asked the hook for view area " + zone);
        }
    }

    /** Tells the hook whether to offer the phone the cluster display at all. */
    void sendConfig(boolean enabled) {
        if (send(CMD_ALT_CFG, FLAG_BINARY | FLAG_STICKY, configPayload(enabled))) {
            map.log("cluster map: cluster stream " + (enabled ? "on" : "off") + " for the hook");
        }
    }

    public void run() {
        if (rgi != null) {
            startRgiWriter();
        }

        String last = null;

        for (; ; ) {
            ServerSocket server = null;

            try {
                server = RendererLink.listen(port);
                map.log("cluster map: hook bus on 127.0.0.1:" + port);
                last = null;

                for (; ; ) {
                    serve(server.accept());
                }
            } catch (Throwable error) {
                String text = RendererLink.changed(error, last);

                if (text != null) {
                    map.log("cluster map: hook bus: " + text);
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
        boolean carried = false;

        try {
            socket.setTcpNoDelay(true);
            InputStream in = socket.getInputStream();

            synchronized (this) {
                out = socket.getOutputStream();
            }

            map.log("cluster map: hook connected to the bus");
            sendConfig(map.enabled());
            sendZone(map.zone());

            if (rgi != null) {
                rgi.connected();
                carried = true;
            }

            byte[] header = new byte[HEADER];

            while (RendererLink.readFully(in, header)) {
                int length = u32(header, 12);

                if (u32(header, 0) != MAGIC || length < 0 || length > MAX_PAYLOAD) {
                    map.log("cluster map: bad bus frame; dropping the hook");
                    break;
                }

                byte[] payload = new byte[length];

                if (!RendererLink.readFully(in, payload)) {
                    break;
                }

                int type = u16(header, 8);

                if (type == EVT_HELLO) {
                    map.log("cluster map: hook says " + new String(payload, "UTF-8").trim());
                }
                else if (type == CMD_ALT_ZONE_ACK && length >= 5) {
                    int status =
                        (payload[1] & 0xff)
                        | (payload[2] & 0xff) << 8
                            | (payload[3] & 0xff) << 16
                            | (payload[4] & 0xff) << 24;

                    map.log("cluster map: phone view area " + (payload[0] & 0xff) + " status " +
                            status);
                }
                else if (type == EVT_RGD_UPDATE &&
                         (++routeUpdates == 1 || routeUpdates % 100 == 0)) {
                    map.log("cluster map: route guidance update " + routeUpdates);
                }

                if (carried) {
                    rgi.deliver(type, header[10] & 0xff, payload);
                }
            }
        } catch (Throwable error) {
            map.log("cluster map: hook bus lost: " + error);
        } finally {
            synchronized (this) {
                out = null;
            }

            if (carried) {
                rgi.disconnected();
            }

            try {
                socket.close();
            } catch (IOException ignored) {
                // the hook reconnects by itself
            }
        }
    }

    /**
     * One daemon for the bus's lifetime: the route guidance bus's frames to whichever hook is
     * connected.
     */
    private void startRgiWriter() {
        Thread writer =
            new Thread(
                new Runnable() {
            public void run() {
                while (!rgi.failed()) {
                    byte[] f = rgi.poll(RGI_POLL_MS);

                    if (f != null) {
                        sendFrame(f);
                    }
                }
            }
        },
                "cluster-map-rgi-bus");

        writer.setDaemon(true);
        writer.start();
    }

    static HookBus start(ClusterMap map) {
        HookBus bus = new HookBus(map, PORT);

        map.attach(bus);
        Thread thread = new Thread(bus, "cluster-map-bus");

        thread.setDaemon(true);
        thread.start();

        return bus;
    }

}
