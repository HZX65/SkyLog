package hev.htproxy;

/**
 * JNI bridge de hev-socks5-tunnel.
 * El nombre del paquete y de la clase deben coincidir con los registrados
 * dentro de libhev-socks5-tunnel.so (hev/htproxy/TProxyService).
 */
public final class TProxyService {

    static {
        System.loadLibrary("hev-socks5-tunnel");
    }

    private TProxyService() {
    }

    public static native void TProxyStartService(String configPath, int fd);

    public static native void TProxyStopService();

    public static native long[] TProxyGetStats();
}
