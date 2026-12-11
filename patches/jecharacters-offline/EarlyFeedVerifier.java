import java.io.*;
import java.net.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Load and invoke the complete patched vendor class before any coremod transformer exists. */
public final class EarlyFeedVerifier {
    public static void main(String[] args) throws Exception {
        AtomicInteger connections = new AtomicInteger();
        URL.setURLStreamHandlerFactory(protocol -> {
            if (!protocol.equals("http") && !protocol.equals("https")) return null;
            return new URLStreamHandler() {
                @Override protected URLConnection openConnection(URL url) {
                    connections.incrementAndGet(); throw new AssertionError("Early feed attempted HTTP");
                }
            };
        });
        System.setProperty("cleanroom.cache.offline", "true");
        PrintStream previous = System.err; ByteArrayOutputStream errors = new ByteArrayOutputStream();
        try (PrintStream sink = new PrintStream(errors)) {
            System.setErr(sink);
            Class.forName("me.towdium.jecharacters.util.FeedFetcher").getMethod("fetch").invoke(null);
        } finally { System.setErr(previous); }
        if (connections.get() != 0 || errors.size() != 0) throw new AssertionError("Unexpected early feed I/O");
        System.out.println("PASS: full installed FeedFetcher class on Java 25 -Xverify:all; no transformer; 0 HTTP; 0 stderr");
    }
}
