import java.lang.instrument.Instrumentation;

/** Test-only shallow-size probe. Never added to the mod JAR. */
public final class SizeAgent {
    static Instrumentation instrumentation;

    public static void premain(String arguments, Instrumentation value) {
        instrumentation = value;
    }
}
