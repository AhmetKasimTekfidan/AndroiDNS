import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.reflect.Method;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.util.HashMap;
import tr.org.androidns.core.*;

/**
 * Telefondaki motoru Linux'ta gerçek bir TUN aygıtıyla çalıştırır.
 * Kullanım: Harness <aygıt> <yöntem> [ayar=değer ...]   Her satırda (stdin) istatistik yazar.
 */
public class Harness implements Network {
    static final Linker LINKER = Linker.nativeLinker();
    static final Arena ARENA = Arena.global();
    static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT;
    static final ValueLayout.OfLong LONG = ValueLayout.JAVA_LONG;

    static MethodHandle bind(String name, FunctionDescriptor type, Linker.Option... options) {
        return LINKER.downcallHandle(LINKER.defaultLookup().find(name).orElseThrow(), type, options);
    }

    static final MethodHandle OPEN = bind("open", FunctionDescriptor.of(INT, ValueLayout.ADDRESS, INT), Linker.Option.firstVariadicArg(2));
    static final MethodHandle IOCTL = bind("ioctl", FunctionDescriptor.of(INT, INT, LONG, ValueLayout.ADDRESS), Linker.Option.firstVariadicArg(2));
    static final MethodHandle READ = bind("read", FunctionDescriptor.of(LONG, INT, ValueLayout.ADDRESS, LONG));
    static final MethodHandle WRITE = bind("write", FunctionDescriptor.of(LONG, INT, ValueLayout.ADDRESS, LONG));
    static final MethodHandle SETSOCKOPT = bind("setsockopt", FunctionDescriptor.of(INT, INT, INT, INT, ValueLayout.ADDRESS, INT));

    final int tun;
    final MemorySegment input = ARENA.allocate(65536);

    Harness(String name) throws Throwable {
        tun = (int) OPEN.invokeExact(ARENA.allocateFrom("/dev/net/tun"), 2);
        MemorySegment request = ARENA.allocate(40);
        request.setString(0, name);
        request.set(ValueLayout.JAVA_SHORT, 16, (short) 0x1001);          // IFF_TUN | IFF_NO_PI
        int result = (int) IOCTL.invokeExact(tun, 0x400454caL, request);  // TUNSETIFF
        if (result < 0) throw new IllegalStateException("TUN açılamadı");
    }

    @Override public int read(byte[] buffer) {
        try {
            int size = (int) (long) READ.invokeExact(tun, input, 65536L);
            if (size > 0) MemorySegment.copy(input, ValueLayout.JAVA_BYTE, 0, buffer, 0, size);
            return size;
        } catch (Throwable error) { throw new RuntimeException(error); }
    }

    @Override public void write(byte[] packet) {
        try (Arena arena = Arena.ofConfined()) {
            long result = (long) WRITE.invokeExact(tun, arena.allocateFrom(ValueLayout.JAVA_BYTE, packet), (long) packet.length);
        } catch (Throwable error) { throw new RuntimeException(error); }
    }

    @Override public void protect(SocketChannel channel) { }   // Yönlendirme kuralı yalnızca deneme kullanıcısını TUN'a sokar.
    @Override public void protect(DatagramChannel channel) { }

    @Override public void setTtl(SocketChannel channel, int ttl) {
        try (Arena arena = Arena.ofConfined()) {
            Method descriptor = channel.getClass().getDeclaredMethod("getFDVal");
            descriptor.setAccessible(true);
            int fd = (int) descriptor.invoke(channel);
            MemorySegment value = arena.allocateFrom(INT, ttl);
            int v4 = (int) SETSOCKOPT.invokeExact(fd, 0, 2, value, 4);
            int v6 = (int) SETSOCKOPT.invokeExact(fd, 41, 16, value, 4);
            if (v4 < 0 && v6 < 0) throw new java.io.IOException("TTL");
        } catch (Throwable error) { throw new RuntimeException(error); }
    }

    public static void main(String[] args) throws Throwable {
        Settings settings = SettingsKt.getDEFAULT_SETTINGS();
        for (Preset preset : SettingsKt.getPRESETS()) if (preset.getId().equals(args[1])) settings = SettingsKt.withPreset(settings, preset);
        HashMap<String, String> values = new HashMap<>(SettingsKt.toMap(settings));
        for (int i = 2; i < args.length; i++) values.put(args[i].split("=", 2)[0], args[i].split("=", 2)[1]);
        Stats stats = new Stats();
        Tunnel tunnel = new Tunnel(new Harness(args[0]), stats, new Engine(SettingsKt.settingsFrom(values)), Files.createTempDirectory("dpi").toFile());
        tunnel.start();
        System.out.println("hazir");
        while (System.in.read() >= 0) {
            Snapshot now = stats.snapshot();
            System.out.println(now.getTotals() + " " + now.getSites());
        }
        System.exit(0);
    }
}
