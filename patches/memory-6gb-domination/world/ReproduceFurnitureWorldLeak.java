import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Paths;

/** One differential process, isolated baseline/candidate class loaders. */
public final class ReproduceFurnitureWorldLeak {
    public static void main(String[] args) throws Exception {
        for (int i = 1; i <= 2; i++) {
            URL[] urls = new URL[args.length - 1];
            urls[0] = Paths.get(args[0]).toUri().toURL();
            urls[1] = Paths.get(args[i]).toUri().toURL();
            for (int j = 3; j < args.length; j++) urls[j - 1] = Paths.get(args[j]).toUri().toURL();
            try (URLClassLoader loader = new URLClassLoader(urls, null)) {
                Class<?> scenario = Class.forName("qa.world.WorldLeakScenario", true, loader);
                scenario.getMethod("run", boolean.class).invoke(null, i == 2);
            }
        }
        System.out.println("ONE_FOCUSED_ROUND PASS; Minecraft not launched; no WS measurement");
    }
}
