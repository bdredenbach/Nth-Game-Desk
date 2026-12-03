import dalvik.system.PathClassLoader;
import java.lang.reflect.InvocationTargetException;

public class ProbeLoader {
    public static void main(String[] args) throws Throwable {
        PathClassLoader loader = new PathClassLoader(args[0], args[1], ClassLoader.getSystemClassLoader());
        try {
            Class.forName("BufferProbe", true, loader).getMethod("run", String.class).invoke(null, args[2]);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
