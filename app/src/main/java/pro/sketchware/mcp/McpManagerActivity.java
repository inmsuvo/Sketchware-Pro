package pro.sketchware.mcp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.besome.sketch.lib.base.BaseAppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;
import pro.sketchware.databinding.ActivityMcpManagerBinding;
import pro.sketchware.utility.SketchwareUtil;

public class McpManagerActivity extends BaseAppCompatActivity
        implements McpActionLog.Listener, SketchwareMcpServer.StatusListener, CloudflareTunnelManager.Listener {

    private static final String PREFS_NAME = "sketchware_mcp_prefs";
    private static final String KEY_API_KEY = "mcp_api_key";
    private static final String KEY_PORT = "mcp_port";

    private ActivityMcpManagerBinding binding;
    private String scId;
    private ActionLogAdapter adapter;
    private SharedPreferences prefs;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMcpManagerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        scId = getIntent().getStringExtra("sc_id");
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        setSupportActionBar(binding.toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.mcp_manager_title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        binding.toolbar.setNavigationOnClickListener(v -> onBackPressed());

        adapter = new ActionLogAdapter(this::confirmAndUndo);
        binding.actionLogRecycler.setLayoutManager(new LinearLayoutManager(this));
        binding.actionLogRecycler.setAdapter(adapter);

        String savedKey = prefs.getString(KEY_API_KEY, "");
        if (savedKey == null || savedKey.isEmpty()) {
            savedKey = generateApiKey();
            prefs.edit().putString(KEY_API_KEY, savedKey).apply();
        }
        int savedPort = prefs.getInt(KEY_PORT, SketchwareMcpServer.DEFAULT_PORT);

        SketchwareMcpServer server = SketchwareMcpServer.getInstance();
        binding.portInput.setText(String.valueOf(server.isRunning() ? server.getPort() : savedPort));
        binding.apiKeyInput.setText(server.isRunning() ? server.getApiKey() : savedKey);

        binding.btnToggleServer.setOnClickListener(v -> toggleServer());
        binding.btnToggleTunnel.setOnClickListener(v -> toggleTunnel());
        binding.btnRegenKey.setOnClickListener(v -> {
            if (server.isRunning()) {
                SketchwareUtil.toast("Stop server first to change API key");
                return;
            }
            String fresh = generateApiKey();
            binding.apiKeyInput.setText(fresh);
            prefs.edit().putString(KEY_API_KEY, fresh).apply();
            SketchwareUtil.toast("New API key generated");
        });
        binding.btnCopyUrl.setOnClickListener(v -> {
            String pub = CloudflareTunnelManager.getInstance().getPublicMcpUrl();
            String url = !pub.isEmpty() ? pub : server.getEndpointUrl();
            copyText("MCP Endpoint", url);
        });
        binding.btnCopyKey.setOnClickListener(v -> copyText("X-API-Key", currentApiKeyText()));
        binding.btnCopyConfig.setOnClickListener(v -> {
            String pub = CloudflareTunnelManager.getInstance().getPublicMcpUrl();
            String url = !pub.isEmpty() ? pub : server.getEndpointUrl();
            String key = currentApiKeyText();
            String json = "{\n  \"mcpServers\": {\n    \"sketchware-pro\": {\n      \"url\": \""
                    + url + "\",\n      \"headers\": {\n        \"X-API-Key\": \""
                    + key + "\"\n      }\n    }\n  }\n}";
            copyText("MCP Config", json);
        });
        binding.btnClearLog.setOnClickListener(v -> ioExecutor.execute(() -> McpActionLog.clear(scId)));

        McpActionLog.addListener(this);
        server.addStatusListener(this);
        CloudflareTunnelManager.getInstance().addListener(this);

        updateServerUi();
        updateTunnelUi();
        reloadLog();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        McpActionLog.removeListener(this);
        SketchwareMcpServer.getInstance().removeStatusListener(this);
        CloudflareTunnelManager.getInstance().removeListener(this);
        ioExecutor.shutdown();
    }

    private String currentApiKeyText() {
        return binding.apiKeyInput.getText() != null ? binding.apiKeyInput.getText().toString().trim() : "";
    }

    private int parsePortOrDefault() {
        try {
            String raw = binding.portInput.getText() != null ? binding.portInput.getText().toString().trim() : "";
            int p = raw.isEmpty() ? SketchwareMcpServer.DEFAULT_PORT : Integer.parseInt(raw);
            return (p >= 1024 && p <= 65535) ? p : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String generateApiKey() {
        byte[] bytes = new byte[12];
        new SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder("swp_");
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private void startServerService(int port) {
        String key = currentApiKeyText();
        prefs.edit().putInt(KEY_PORT, port).putString(KEY_API_KEY, key).apply();
        Intent startIntent = new Intent(this, McpServerService.class);
        startIntent.setAction(McpServerService.ACTION_START);
        startIntent.putExtra(McpServerService.EXTRA_SC_ID, scId);
        startIntent.putExtra(McpServerService.EXTRA_PORT, port);
        startIntent.putExtra(McpServerService.EXTRA_API_KEY, key);
        ContextCompat.startForegroundService(this, startIntent);
    }

    private void toggleServer() {
        SketchwareMcpServer server = SketchwareMcpServer.getInstance();
        if (server.isRunning()) {
            Intent stopIntent = new Intent(this, McpServerService.class);
            stopIntent.setAction(McpServerService.ACTION_STOP);
            startService(stopIntent);
            return;
        }
        int port = parsePortOrDefault();
        if (port < 0) {
            SketchwareUtil.toastError("Port must be between 1024 and 65535");
            return;
        }
        startServerService(port);
        SketchwareUtil.toast("Starting MCP Service on 127.0.0.1:" + port);
    }

    private void toggleTunnel() {
        CloudflareTunnelManager tunnel = CloudflareTunnelManager.getInstance();
        if (tunnel.isRunning()) {
            tunnel.stop();
            return;
        }
        int port = parsePortOrDefault();
        if (port < 0) {
            SketchwareUtil.toastError("Port must be between 1024 and 65535");
            return;
        }
        if (!SketchwareMcpServer.getInstance().isRunning()) {
            startServerService(port);
        }
        tunnel.start(this, port);
    }

    private void confirmAndUndo(McpActionLog.Entry entry) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Undo Action?")
                .setMessage("Revert \"" + entry.tool + "\" (" + entry.summary + ") and restore previous files?")
                .setPositiveButton("Undo", (d, w) -> ioExecutor.execute(() -> {
                    String err = McpActionLog.undo(scId, entry.id);
                    runOnUiThread(() -> {
                        if (err == null) {
                            SketchwareUtil.toast("Action undone & files restored");
                        } else {
                            SketchwareUtil.toastError(err);
                        }
                    });
                }))
                .setNegativeButton(R.string.common_word_cancel, null)
                .show();
    }

    private void updateServerUi() {
        SketchwareMcpServer server = SketchwareMcpServer.getInstance();
        boolean running = server.isRunning();
        binding.serverStatusText.setText(running
                ? "RUNNING (Foreground Service) • " + server.getEndpointUrl()
                : "STOPPED • Localhost 127.0.0.1");
        binding.btnToggleServer.setText(running ? R.string.mcp_manager_stop : R.string.mcp_manager_start);
        binding.portInput.setEnabled(!running);
        binding.apiKeyInput.setEnabled(!running);
        binding.btnRegenKey.setEnabled(!running);
    }

    private void updateTunnelUi() {
        CloudflareTunnelManager tunnel = CloudflareTunnelManager.getInstance();
        binding.tunnelStatusText.setText("Cloudflare Tunnel: " + tunnel.getStatusText());
        binding.btnToggleTunnel.setText(tunnel.isRunning() ? "Stop Tunnel" : "Go Online (Quick Tunnel)");
    }

    private void reloadLog() {
        ioExecutor.execute(() -> {
            List<McpActionLog.Entry> entries = McpActionLog.getEntries(scId);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                adapter.submit(entries);
                binding.emptyLogText.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
    }

    private void copyText(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            SketchwareUtil.toast(label + " copied");
        }
    }

    @Override
    public void onLogUpdated(String updatedScId) {
        if (scId != null && scId.equals(updatedScId)) {
            reloadLog();
        }
    }

    @Override
    public void onStatusChanged(boolean running, int port, String activeScId, String error) {
        runOnUiThread(this::updateServerUi);
    }

    @Override
    public void onTunnelStateChanged(boolean running, String statusText, String publicBaseUrl) {
        runOnUiThread(this::updateTunnelUi);
    }

    private interface UndoClickListener {
        void onUndoClick(McpActionLog.Entry entry);
    }

    private static final class ActionLogAdapter extends RecyclerView.Adapter<ActionLogAdapter.VH> {
        private final List<McpActionLog.Entry> items = new ArrayList<>();
        private final UndoClickListener undoListener;

        ActionLogAdapter(UndoClickListener undoListener) {
            this.undoListener = undoListener;
        }

        void submit(List<McpActionLog.Entry> newItems) {
            items.clear();
            items.addAll(newItems);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_mcp_action_log, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            McpActionLog.Entry e = items.get(position);
            String badge = e.undone ? "UNDONE" : (e.success ? "OK" : "ERROR");
            h.title.setText(e.tool + "  •  " + badge);
            h.subtitle.setText("[" + e.timestamp + "] " + e.summary + (e.error != null ? "\n" + e.error : ""));
            h.btnUndo.setVisibility(e.canUndo() ? View.VISIBLE : View.GONE);
            h.btnUndo.setOnClickListener(v -> undoListener.onUndoClick(e));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView subtitle;
            final MaterialButton btnUndo;

            VH(View itemView) {
                super(itemView);
                title = itemView.findViewById(R.id.log_title);
                subtitle = itemView.findViewById(R.id.log_subtitle);
                btnUndo = itemView.findViewById(R.id.btn_undo_action);
            }
        }
    }
}
