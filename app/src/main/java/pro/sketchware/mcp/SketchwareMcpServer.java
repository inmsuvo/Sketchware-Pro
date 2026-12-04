package pro.sketchware.mcp;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Embedded localhost MCP (Model Context Protocol) JSON-RPC 2.0 server.
 * Listens on 127.0.0.1:<port> with endpoints:
 *  - POST /mcp       (Streamable HTTP MCP JSON-RPC 2.0)
 *  - POST /messages  (SSE-compatible JSON-RPC 2.0)
 *  - GET  /health    (Server status JSON)
 */
public final class SketchwareMcpServer {

    public interface StatusListener {
        void onStatusChanged(boolean running, int port, String scId, String error);
    }

    public static final int DEFAULT_PORT = 8765;
    private static final Gson GSON = new Gson();
    private static final SketchwareMcpServer INSTANCE = new SketchwareMcpServer();

    private final CopyOnWriteArrayList<StatusListener> listeners = new CopyOnWriteArrayList<>();
    private volatile ServerSocket serverSocket;
    private volatile ExecutorService workerPool;
    private volatile Thread acceptThread;
    private volatile boolean running;
    private volatile int currentPort = DEFAULT_PORT;
    private volatile String activeScId;

    private SketchwareMcpServer() {
    }

    public static SketchwareMcpServer getInstance() {
        return INSTANCE;
    }

    public void addStatusListener(StatusListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeStatusListener(StatusListener listener) {
        listeners.remove(listener);
    }

    public boolean isRunning() {
        return running;
    }

    public int getPort() {
        return currentPort;
    }

    public String getActiveScId() {
        return activeScId;
    }

    public String getEndpointUrl() {
        return "http://127.0.0.1:" + currentPort + "/mcp";
    }

    public synchronized void start(String scId, int port) throws IOException {
        if (running) {
            if (port == currentPort && scId != null && scId.equals(activeScId)) {
                notifyStatus(null);
                return;
            }
            stop();
        }
        this.activeScId = scId;
        this.currentPort = port;
        this.serverSocket = new ServerSocket(port, 32, InetAddress.getByName("127.0.0.1"));
        this.workerPool = Executors.newCachedThreadPool();
        this.running = true;

        this.acceptThread = new Thread(() -> {
            while (running && serverSocket != null && !serverSocket.isClosed()) {
                try {
                    Socket client = serverSocket.accept();
                    ExecutorService pool = workerPool;
                    if (pool != null && !pool.isShutdown()) {
                        pool.execute(() -> handleClient(client));
                    } else {
                        client.close();
                    }
                } catch (IOException e) {
                    if (running) {
                        // Ignore transient socket close errors on shutdown
                    }
                }
            }
        }, "Sketchware-MCP-Accept");
        this.acceptThread.setDaemon(true);
        this.acceptThread.start();
        notifyStatus(null);
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        if (workerPool != null) {
            workerPool.shutdownNow();
            workerPool = null;
        }
        notifyStatus(null);
    }

    private void notifyStatus(String error) {
        for (StatusListener l : listeners) {
            try {
                l.onStatusChanged(running, currentPort, activeScId, error);
            } catch (Exception ignored) {
            }
        }
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(300_000); // Allow long builds (up to 5 minutes)
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;

            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0].toUpperCase(Locale.US);
            String path = parts[1];
            int qIdx = path.indexOf('?');
            if (qIdx >= 0) path = path.substring(0, qIdx);

            Map<String, String> headers = new HashMap<>();
            String headerLine;
            while ((headerLine = readLine(in)) != null && !headerLine.isEmpty()) {
                int colon = headerLine.indexOf(':');
                if (colon > 0) {
                    headers.put(headerLine.substring(0, colon).trim().toLowerCase(Locale.US),
                            headerLine.substring(colon + 1).trim());
                }
            }

            if ("OPTIONS".equals(method)) {
                writeHttpResponse(out, 204, "No Content", "text/plain", new byte[0]);
                return;
            }

            if ("GET".equals(method) && ("/health".equals(path) || "/".equals(path))) {
                JsonObject health = new JsonObject();
                health.addProperty("status", "ok");
                health.addProperty("server", "Sketchware-Pro-MCP");
                health.addProperty("sc_id", activeScId);
                health.addProperty("port", currentPort);
                health.addProperty("endpoint", getEndpointUrl());
                health.addProperty("auto_approve", true);
                health.addProperty("tools_count", McpToolExecutor.listTools().size());
                writeHttpResponse(out, 200, "OK", "application/json", GSON.toJson(health).getBytes(StandardCharsets.UTF_8));
                return;
            }

            int contentLength = 0;
            String cl = headers.get("content-length");
            if (cl != null) {
                try {
                    contentLength = Integer.parseInt(cl);
                } catch (NumberFormatException ignored) {
                }
            }
            byte[] bodyBytes = readExactBytes(in, contentLength);
            String body = new String(bodyBytes, StandardCharsets.UTF_8).trim();

            if ("POST".equals(method) && ("/mcp".equals(path) || "/messages".equals(path) || "/".equals(path))) {
                String jsonResponse = handleJsonRpc(body);
                if (jsonResponse == null) {
                    writeHttpResponse(out, 202, "Accepted", "application/json", new byte[0]);
                } else {
                    writeHttpResponse(out, 200, "OK", "application/json", jsonResponse.getBytes(StandardCharsets.UTF_8));
                }
                return;
            }

            writeHttpResponse(out, 404, "Not Found", "application/json",
                    "{\"error\":\"Not found. Use POST /mcp or GET /health\"}".getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private String handleJsonRpc(String body) {
        JsonElement id = null;
        try {
            JsonObject req = JsonParser.parseString(body).getAsJsonObject();
            id = req.has("id") ? req.get("id") : null;
            String method = req.has("method") ? req.get("method").getAsString() : "";
            JsonObject params = (req.has("params") && req.get("params").isJsonObject())
                    ? req.getAsJsonObject("params")
                    : new JsonObject();

            if (method.startsWith("notifications/")) {
                return null; // Notifications expect no JSON-RPC response body
            }

            JsonObject result;
            switch (method) {
                case "initialize": {
                    result = new JsonObject();
                    result.addProperty("protocolVersion", "2024-11-05");
                    JsonObject caps = new JsonObject();
                    caps.add("tools", new JsonObject());
                    result.add("capabilities", caps);
                    JsonObject serverInfo = new JsonObject();
                    serverInfo.addProperty("name", "sketchware-pro-mcp");
                    serverInfo.addProperty("version", "1.0.0");
                    result.add("serverInfo", serverInfo);
                    break;
                }
                case "ping": {
                    result = new JsonObject();
                    break;
                }
                case "tools/list": {
                    result = new JsonObject();
                    result.add("tools", McpToolExecutor.listTools());
                    break;
                }
                case "tools/call": {
                    String toolName = params.has("name") ? params.get("name").getAsString() : "";
                    JsonObject toolArgs = (params.has("arguments") && params.get("arguments").isJsonObject())
                            ? params.getAsJsonObject("arguments")
                            : new JsonObject();
                    result = McpToolExecutor.execute(activeScId, toolName, toolArgs);
                    break;
                }
                default: {
                    return jsonRpcError(id, -32601, "Method not found: " + method);
                }
            }

            JsonObject resp = new JsonObject();
            resp.addProperty("jsonrpc", "2.0");
            if (id != null) resp.add("id", id);
            resp.add("result", result);
            return GSON.toJson(resp);
        } catch (Exception e) {
            return jsonRpcError(id, -32603, e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    private static String jsonRpcError(JsonElement id, int code, String message) {
        JsonObject err = new JsonObject();
        err.addProperty("code", code);
        err.addProperty("message", message);
        JsonObject resp = new JsonObject();
        resp.addProperty("jsonrpc", "2.0");
        if (id != null) resp.add("id", id);
        resp.add("error", err);
        return GSON.toJson(resp);
    }

    private static void writeHttpResponse(OutputStream out, int code, String status, String contentType, byte[] body) throws IOException {
        String header = "HTTP/1.1 " + code + " " + status + "\r\n"
                + "Content-Type: " + contentType + "; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Content-Type, Authorization, Mcp-Session-Id\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        if (body.length > 0) out.write(body);
        out.flush();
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

    private static byte[] readExactBytes(InputStream in, int length) throws IOException {
        if (length <= 0) return new byte[0];
        byte[] buf = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(buf, offset, length - offset);
            if (read == -1) break;
            offset += read;
        }
        return buf;
    }
}
