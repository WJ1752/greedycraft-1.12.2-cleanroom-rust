package greedycraft.abyssalcraft;

import com.google.common.io.ByteStreams;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLConnection;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class SupporterList {
    private SupporterList() {}

    public static InputStream open(URL url) throws IOException {
        if (Boolean.getBoolean("cleanroom.cache.offline")) {
            throw new SocketTimeoutException("Skipped supporter list in offline mode");
        }
        // DNS, proxies and a slow stream can exceed either individual socket timeout.
        // Only byte I/O runs on this daemon. AbyssalCraft still creates its GUI on the client thread.
        FutureTask<byte[]> download = new FutureTask<>(() -> read(url));
        Thread worker = new Thread(download, "AbyssalCraft supporter list");
        worker.setDaemon(true);
        worker.start();
        try {
            return new ByteArrayInputStream(download.get(1200, TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            download.cancel(true);
            throw new SocketTimeoutException("Supporter list deadline exceeded");
        } catch (InterruptedException e) {
            download.cancel(true);
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while fetching supporter list");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error) throw (Error) cause;
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException("Unable to fetch supporter list", cause);
        }
    }

    private static byte[] read(URL url) throws IOException {
        URLConnection connection = url.openConnection();
        connection.setConnectTimeout(750);
        connection.setReadTimeout(750);
        try (InputStream body = connection.getInputStream()) {
            return ByteStreams.toByteArray(body);
        } finally {
            if (connection instanceof HttpURLConnection) ((HttpURLConnection) connection).disconnect();
        }
    }
}
