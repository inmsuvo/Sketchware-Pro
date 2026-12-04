package pro.sketchware.mcp;

import android.content.Context;
import android.os.Build;
import android.system.Os;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manages an inbuilt Cloudflare Quick Tunnel (cloudflared) directly inside Sketchware Pro.
 * Solves Android's missing /etc/resolv.conf for Go binaries by:
 *  1) Running a tiny local HTTP CONNECT proxy using Android's native DNS for HTTPS_PROXY (api.trycloudflare.com).
 *  2) Resolving Cloudflare edge IPs natively in Java and passing --edge <ip>:7844.
 *  3) Setting SSL_CERT_DIR=/system/etc/security/cacerts and --protocol http2.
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
    private volatile LocalConnectProxy connectProxy;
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
            LocalConnectProxy proxy = null;
            try {
                File bin = ensureBinary(appCtx);
                if (!running) return;

                // Start local HTTP CONNECT proxy so Go's api.trycloudflare.com lookup uses Android native DNS
                proxy = new LocalConnectProxy();
                proxy.start();
                this.connectProxy = proxy;

                emit(true, "Resolving Cloudflare edge...", "");
                List<String> edgeAddrs = resolveCloudflareEdges();

                emit(true, "Connecting to Cloudflare edge...", "");
                List<String> cmd = new ArrayList<>();
                cmd.add(bin.getAbsolutePath());
                cmd.add("tunnel");
                cmd.add("--no-autoupdate");
                cmd.add("--protocol");
                cmd.add("http2");
                cmd.add("--edge-ip-version");
                cmd.add("4");
                for (String edge : edgeAddrs) {
                    cmd.add("--edge");
                    cmd.add(edge);
                }
                cmd.add("--url");
                cmd.add("http://127.0.0.1:" + localPort);

                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.redirectErrorStream(true);
                String proxyUrl = "http://127.0.0.1:" + proxy.getPort();
                pb.environment().put("HOME", appCtx.getFilesDir().getAbsolutePath());
                pb.environment().put("TMPDIR", appCtx.getCacheDir().getAbsolutePath());
                pb.environment().put("SSL_CERT_DIR", "/system/etc/security/cacerts");
                pb.environment().put("HTTPS_PROXY", proxyUrl);
                pb.environment().put("HTTP_PROXY", proxyUrl);
                pb.environment().put("https_proxy", proxyUrl);
                pb.environment().put("http_proxy", proxyUrl);
                pb.environment().put("NO_PROXY", "127.0.0.1,localhost");
                pb.environment().put("no_proxy", "127.0.0.1,localhost");

                Process proc = pb.start();
                this.process = proc;

                String lastErrorLine = "";
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String trimmed = line.trim();
                        if (!trimmed.isEmpty() && (trimmed.contains("ERR") || trimmed.contains("error") || trimmed.contains("failed"))) {
                            lastErrorLine = trimmed;
                        }
                        Matcher m = TRY_CF_URL.matcher(line);
                        if (m.find()) {
                            String url = m.group();
                            emit(true, "ONLINE • " + url + "/mcp", url);
                        }
                    }
                }

                int exitCode = proc.waitFor();
                if (running) {
                    String detail = lastErrorLine.isEmpty() ? ("exit " + exitCode) : ("exit " + exitCode + ": " + truncate(lastErrorLine, 120));
                    emit(false, "Tunnel stopped (" + detail + ")", "");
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
                if (proxy != null) {
                    proxy.stop();
                }
                if (this.connectProxy == proxy) {
                    this.connectProxy = null;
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
        LocalConnectProxy proxy = this.connectProxy;
        this.connectProxy = null;
        if (proxy != null) {
            proxy.stop();
        }
        emit(false, "OFFLINE", "");
    }

    private static List<String> resolveCloudflareEdges() {
        List<String> edges = new ArrayList<>();
        String[] hosts = {"region1.v2.argotunnel.com", "region2.v2.argotunnel.com"};
        for (String host : hosts) {
            try {
                InetAddress[] addrs = InetAddress.getAllByName(host);
                for (InetAddress addr : addrs) {
                    if (addr instanceof Inet4Address) {
                        edges.add(addr.getHostAddress() + ":7844");
                        if (edges.size() >= 2) break;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (edges.isEmpty()) {
            // Known Cloudflare Argo Tunnel edge IPs fallback
            edges.add("198.41.192.167:7844");
            edges.add("198.41.200.113:7844");
        }
        return edges;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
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

    /**
     * Minimal HTTP CONNECT proxy on 127.0.0.1 so Go binaries (cloudflared) can resolve
     * HTTPS endpoints via Android's native DNS without needing /etc/resolv.conf.
     */
    private static final class LocalConnectProxy {
        private ServerSocket serverSocket;
        private ExecutorService pool;
        private volatile boolean active;

        void start() throws IOException {
            serverSocket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            pool = Executors.newCachedThreadPool();
            active = true;
            Thread accept = new Thread(() -> {
                while (active && !serverSocket.isClosed()) {
                    try {
                        Socket client = serverSocket.accept();
                        pool.execute(() -> handle(client));
                    } catch (IOException ignored) {
                    }
                }
            }, "CF-Connect-Proxy");
            accept.setDaemon(true);
            accept.start();
        }

        int getPort() {
            return serverSocket != null ? serverSocket.getLocalPort() : 0;
        }

        void stop() {
            active = false;
            if (serverSocket != null) {
                try {
                    serverSocket.close();
                } catch (IOException ignored) {
                }
            }
            if (pool != null) {
                pool.shutdownNow();
            }
        }

        private void handle(Socket client) {
            try (Socket c = client) {
                BufferedInputStream in = new BufferedInputStream(c.getInputStream());
                OutputStream out = c.getOutputStream();
                String reqLine = readLine(in);
                if (reqLine == null) return;
                // Drain remaining request headers
                String h;
                while ((h = readLine(in)) != null && !h.isEmpty()) {
                    // skip
                }
                String[] parts = reqLine.split(" ");
                if (parts.length < 2 || !"CONNECT".equalsIgnoreCase(parts[0])) {
                    out.write("HTTP/1.1 405 Method Not Allowed\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    return;
                }
                String target = parts[1];
                int colon = target.lastIndexOf(':');
                String host = colon > 0 ? target.substring(0, colon) : target;
                int port = colon > 0 ? Integer.parseInt(target.substring(colon + 1)) : 443;

                try (Socket remote = new Socket(InetAddress.getByName(host), port)) {
                    out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    Thread t = new Thread(() -> pipe(remote, c));
                    t.setDaemon(true);
                    t.start();
                    pipe(in, remote.getOutputStream());
                }
            } catch (Exception ignored) {
            }
        }

        private static void pipe(Socket from, Socket to) {
            try {
                pipe(from.getInputStream(), to.getOutputStream());
            } catch (Exception ignored) {
            }
        }

        private static void pipe(InputStream in, OutputStream out) {
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    out.flush();
                }
            } catch (Exception ignored) {
            }
        }

        private static String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\n') break;
                if (b != '\r') baos.write(b);
            }
            if (b == -1 && baos.size() == 0) return null;
            return baos.toString(StandardCharsets.UTF_8.name());
        }
    }
}
