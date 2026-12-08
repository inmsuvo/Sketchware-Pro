package pro.sketchware.mcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;

/**
 * Foreground Service keeping the Sketchware Pro localhost MCP Server alive in background.
 */
public class McpServerService extends Service {

    public static final String ACTION_START = "pro.sketchware.mcp.ACTION_START";
    public static final String ACTION_STOP = "pro.sketchware.mcp.ACTION_STOP";
    public static final String EXTRA_SC_ID = "sc_id";
    public static final String EXTRA_PORT = "port";
    public static final String EXTRA_API_KEY = "api_key";

    private static final String CHANNEL_ID = "sketchware_mcp_server_channel";
    private static final int NOTIFICATION_ID = 8765;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            CloudflareTunnelManager.getInstance().stop();
            SketchwareMcpServer.getInstance().stop();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        android.content.SharedPreferences sp = getSharedPreferences("sw_mcp_service_state", MODE_PRIVATE);
        final String scId;
        final int port;
        final String apiKey;
        if (intent != null && intent.hasExtra(EXTRA_SC_ID)) {
            scId = intent.getStringExtra(EXTRA_SC_ID);
            port = intent.getIntExtra(EXTRA_PORT, SketchwareMcpServer.DEFAULT_PORT);
            String rawKey = intent.getStringExtra(EXTRA_API_KEY);
            apiKey = rawKey != null ? rawKey : "";
            sp.edit().putString("sc_id", scId != null ? scId : "").putInt("port", port).putString("api_key", apiKey).apply();
        } else {
            scId = sp.getString("sc_id", SketchwareMcpServer.getInstance().getActiveScId());
            port = sp.getInt("port", SketchwareMcpServer.DEFAULT_PORT);
            apiKey = sp.getString("api_key", SketchwareMcpServer.getInstance().getApiKey());
        }

        Notification notification = buildNotification(scId, port);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }

        executor.execute(() -> {
            try {
                SketchwareMcpServer.getInstance().start(scId, port, apiKey);
            } catch (Exception e) {
                SketchwareMcpServer.getInstance().stop();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
        });

        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        CloudflareTunnelManager.getInstance().stop();
        SketchwareMcpServer.getInstance().stop();
        executor.shutdownNow();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Sketchware Pro MCP Server",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Keeps the localhost AI Agent MCP server running in the background.");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildNotification(String scId, int port) {
        Intent openIntent = new Intent(this, McpManagerActivity.class);
        if (scId != null) openIntent.putExtra("sc_id", scId);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentPi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Intent stopIntent = new Intent(this, McpServerService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stopIntent, piFlags);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_mtrl_code)
                .setContentTitle("MCP Server Running")
                .setContentText("http://127.0.0.1:" + port + "/mcp (Project " + (scId != null ? scId : "") + ")")
                .setOngoing(true)
                .setContentIntent(contentPi)
                .addAction(0, "Stop", stopPi)
                .build();
    }
}
