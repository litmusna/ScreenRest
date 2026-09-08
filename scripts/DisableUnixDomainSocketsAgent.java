import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class DisableUnixDomainSocketsAgent {
    private DisableUnixDomainSocketsAgent() {}

    public static void premain(String arguments, Instrumentation instrumentation) throws Exception {
        Class<?> unixDomainSockets = Class.forName(
            "sun.nio.ch.UnixDomainSockets",
            true,
            ClassLoader.getPlatformClassLoader()
        );
        Field supported = unixDomainSockets.getDeclaredField("supported");
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        Method staticFieldBase = unsafeClass.getMethod("staticFieldBase", Field.class);
        Method staticFieldOffset = unsafeClass.getMethod("staticFieldOffset", Field.class);
        Method putBoolean = unsafeClass.getMethod(
            "putBoolean",
            Object.class,
            long.class,
            boolean.class
        );
        Object fieldBase = staticFieldBase.invoke(unsafe, supported);
        long fieldOffset = (long) staticFieldOffset.invoke(unsafe, supported);
        putBoolean.invoke(unsafe, fieldBase, fieldOffset, false);
    }
}
