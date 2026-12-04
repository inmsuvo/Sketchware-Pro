package pro.sketchware.mcp;

import android.content.Context;
import android.os.Build;
import android.system.Os;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manages an inbuilt Cloudflare Quick Tunnel (cloudflared) directly inside Sketchware Pro.
 * Downloads the matching ABI binary into app private filesDir on first use,
 * launches `cloudflared tunnel --no-autoupdate --protocol http2 --url http://127.0.0.1:<port>`,
 * and parses the live public `https://*.trycloudflare.com` URL.
 */
public final class CloudflareTunnelManager {

    public interface Listener {
        void onTunnelStateChanged(boolean running, String statusText, String publicBaseUrl);
    }

    private static final Pattern TRY_CF_URL = Pattern.compile("https://[a-zA-Z0-9-]+\\.trycloudflare\\.com");
    private static final CloudflareTunnelManager INSTANCE = new CloudflareTunnelManager();

    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile Process process;
    private volatile boolean running;
    private volatile String statusText = "OFFLINE";
    private volatile String publicBaseUrl = "";

    private CloudflareTunnelManager() {
    }

    public static CloudflareTunnelManager getInstance() {
        return INSTANCE;
    }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public boolean isRunning() {
        return running;
    }

    public String getStatusText() {
        return statusText;
    }

    public String getPublicBaseUrl() {
        return publicBaseUrl;
    }

    public String getPublicMcpUrl() {
        return (publicBaseUrl != null && !publicBaseUrl.isEmpty()) ? publicBaseUrl + "/mcp" : "";
    }

    private void emit(boolean isRunning, String status, String baseUrl) {
        this.running = isRunning;
        this.statusText = status;
        this.publicBaseUrl = baseUrl != null ? baseUrl : "";
        for (Listener l : listeners) {
            try {
                l.onTunnelStateChanged(this.running, this.statusText, this.publicBaseUrl);
            } catch (Exception ignored) {
            }
        }
    }

    public void start(Context context, int localPort) {
        if (running) return;
        final Context appCtx = context.getApplicationContext();
        emit(true, "Preparing Cloudflare Quick Tunnel...", "");

        executor.execute(() -> {
            try {
                File bin = ensureBinary(appCtx);
                if (!running) return;

                emit(true, "Connecting to Cloudflare edge...", "");
                ProcessBuilder pb = new ProcessBuilder(
                        bin.getAbsolutePath(),
                        "tunnel",
                        "--no-autoupdate",
                        "--protocol", "http2",
                        "--url", "http://127.0.0.1:" + localPort
                );
                pb.redirectErrorStream(true);
                // Ensure HOME/TMPDIR are writable on Android
                pb.environment().put("HOME", appCtx.getFilesDir().getAbsolutePath());
                pb.environment().put("TMPDIR", appCtx.getCacheDir().getAbsolutePath());

                Process proc = pb.start();
                this.process = proc;

                try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        Matcher m = TRY_CF_URL.matcher(line);
                        if (m.find()) {
                            String url = m.group();
                            emit(true, "ONLINE • " + url + "/mcp", url);
                        }
                    }
                }

                int exitCode = proc.waitFor();
                if (running) {
                    emit(false, "Tunnel stopped (exit " + exitCode + ")", "");
                }
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                emit(false, "Tunnel error: " + msg, "");
            } finally {
                Process p = this.process;
                this.process = null;
                if (p != null) {
                    try {
                        p.destroy();
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }

    public void stop() {
        running = false;
        Process p = this.process;
        this.process = null;
        if (p != null) {
            try {
                p.destroy();
            } catch (Exception ignored) {
            }
        }
        emit(false, "OFFLINE", "");
    }

    private File ensureBinary(Context ctx) throws Exception {
        File bin = new File(ctx.getFilesDir(), "cloudflared");
        if (bin.exists() && bin.length() > 1_000_000L) {
            makeExecutable(bin);
            return bin;
        }

        String downloadUrl = resolveDownloadUrl();
        emit(true, "Downloading cloudflared...", "");

        File tmp = new File(ctx.getFilesDir(), "cloudflared.tmp");
        if (tmp.exists()) tmp.delete();

        HttpURLConnection conn = openWithRedirects(downloadUrl);
        int code = conn.getResponseCode();
        if (code != 200) {
            throw new IOException("Download failed: HTTP " + code);
        }

        long total = conn.getContentLengthLong();
        long downloaded = 0;
        int lastPct = -1;
        try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (!running) {
                    tmp.delete();
                    throw new IOException("Cancelled");
                }
                out.write(buf, 0, n);
                downloaded += n;
                if (total > 0) {
                    int pct = (int) ((downloaded * 100L) / total);
                    if (pct != lastPct && pct % 5 == 0) {
                        lastPct = pct;
                        emit(true, "Downloading cloudflared (" + pct + "%)...", "");
                    }
                }
            }
        } finally {
            conn.disconnect();
        }

        if (bin.exists()) bin.delete();
        if (!tmp.renameTo(bin)) {
            throw new IOException("Failed to install cloudflared binary");
        }
        makeExecutable(bin);
        return bin;
    }

    private static void makeExecutable(File file) {
        try {
            Os.chmod(file.getAbsolutePath(), 0755);
        } catch (Throwable ignored) {
            file.setExecutable(true, false);
        }
    }

    private static HttpURLConnection openWithRedirects(String urlStr) throws IOException {
        String current = urlStr;
        for (int i = 0; i < 6; i++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(20_000);
            conn.setReadTimeout(60_000);
            conn.setRequestProperty("User-Agent", "Sketchware-Pro-MCP");
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null) throw new IOException("Redirect without Location header");
                current = loc;
            } else {
                return conn;
            }
        }
        throw new IOException("Too many redirects while downloading cloudflared");
    }

    private static String resolveDownloadUrl() {
        String abis = Arrays.toString(Build.SUPPORTED_ABIS);
        if (abis.contains("arm64-v8a")) {
            return "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm64";
        } else if (abis.contains("armeabi-v7a")) {
            return "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm";
        } else if (abis.contains("x86_64")) {
            return "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64";
        } else {
            return "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-386";
        }
    }
}
