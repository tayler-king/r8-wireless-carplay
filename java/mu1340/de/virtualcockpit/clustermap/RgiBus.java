package de.virtualcockpit.clustermap;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * The route guidance archive's bus, when that archive is installed: carplay-rgi.jar (upstream's
 * CarPlay route guidance ported to the R8) talks to the same hook over the same bus,
 * 127.0.0.1:19810, and only one side can listen there. {@link HookBus} owns the socket and carries
 * that archive's bus, com.luka.carplay.bus.CarplayBus, as its external transport.
 *
 * <p>The contract (CarplayBus of java_patch_mu1340): {@code getInstance()}; {@code
 * attachExternal()}, after which it never listens itself; {@code externalConnected()} and {@code
 * externalDisconnected()} for each hook connection; {@code deliver(type, flags, payload, len)} for
 * every frame the hook sends; {@code poll(timeoutMs)} for the next whole frame it sends (16-byte
 * header and payload; null after the timeout), which HookBus writes to the hook under its own
 * sequence numbers.
 *
 * <p>All by reflection, so this archive needs nothing of the other and works alone. The first
 * failure switches the adapter off for good and HookBus carries on as it does without route
 * guidance.
 */
final class RgiBus {
    /** The route guidance archive's bus class. */
    static final String CLASS = "com.luka.carplay.bus.CarplayBus";

    private final ClusterMap log;
    private final Object bus;
    private final Method connected;
    private final Method disconnected;
    private final Method deliver;
    private final Method poll;
    private volatile boolean failed;

    private RgiBus(ClusterMap log, Object bus, Class type) throws NoSuchMethodException {
        this.log = log;
        this.bus = bus;
        connected = type.getMethod("externalConnected", new Class[0]);
        disconnected = type.getMethod("externalDisconnected", new Class[0]);
        deliver =
            type.getMethod(
                "deliver", new Class[] {Integer.TYPE, Integer.TYPE, byte[].class, Integer.TYPE});
        poll = type.getMethod("poll", new Class[] {Long.TYPE});

        if (poll.getReturnType() != byte[].class) {
            throw new NoSuchMethodException("poll(long) returns " + poll.getReturnType());
        }
    }

    /**
     * The bus of className attached as this socket's passenger, or null (not installed, or not that
     * contract).
     */
    static RgiBus attach(ClusterMap log, String className) {
        if (className == null) {
            return null;
        }

        Class type;

        try {
            type = Class.forName(className);
        } catch (ClassNotFoundException absent) {
            return null;
        } catch (Throwable error) {
            log.log("cluster map: route guidance bus not loadable: " + error);

            return null;
        }
        try {
            Object bus = type.getMethod("getInstance", new Class[0]).invoke(null, new Object[0]);
            RgiBus rgi = new RgiBus(log, bus, type);

            type.getMethod("attachExternal", new Class[0]).invoke(bus, new Object[0]);
            log.log("cluster map: carrying the route guidance bus (" + className + ")");

            return rgi;
        } catch (Throwable error) {
            log.log("cluster map: route guidance bus not carried: " + cause(error));

            return null;
        }
    }

    boolean failed() {
        return failed;
    }

    void connected() {
        call(connected, new Object[0]);
    }

    void disconnected() {
        call(disconnected, new Object[0]);
    }

    void deliver(int type, int flags, byte[] payload) {
        call(
            deliver,
            new Object[] {new Integer(type), new Integer(flags), payload,
                          new Integer(payload.length)});
    }

    /** The next frame for the hook, or null. */
    byte[] poll(long timeoutMs) {
        return (byte[]) call(poll, new Object[] {new Long(timeoutMs)});
    }

    private Object call(Method method, Object[] arguments) {
        if (failed) {
            return null;
        }

        try {
            return method.invoke(bus, arguments);
        } catch (Throwable error) {
            failed = true;
            log.log(
                "cluster map: route guidance bus off after " + method.getName() + ": " +
                cause(error));

            return null;
        }
    }

    private static Throwable cause(Throwable error) {
        return error instanceof InvocationTargetException
               && ((InvocationTargetException) error).getTargetException() != null
        ? ((InvocationTargetException) error).getTargetException()
        : error;
    }

}
