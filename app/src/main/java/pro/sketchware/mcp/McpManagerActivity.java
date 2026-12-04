package pro.sketchware.mcp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.besome.sketch.lib.base.BaseAppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;
import pro.sketchware.databinding.ActivityMcpManagerBinding;
import pro.sketchware.utility.SketchwareUtil;

public class McpManagerActivity extends BaseAppCompatActivity
        implements McpActionLog.Listener, SketchwareMcpServer.StatusListener {

    private ActivityMcpManagerBinding binding;
    private String scId;
    private ActionLogAdapter adapter;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMcpManagerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        scId = getIntent().getStringExtra("sc_id");

        setSupportActionBar(binding.toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.mcp_manager_title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        binding.toolbar.setNavigationOnClickListener(v -> onBackPressed());

        adapter = new ActionLogAdapter(entry -> confirmAndUndo(entry));
        binding.actionLogRecycler.setLayoutManager(new LinearLayoutManager(this));
        binding.actionLogRecycler.setAdapter(adapter);

        SketchwareMcpServer server = SketchwareMcpServer.getInstance();
        binding.portInput.setText(String.valueOf(server.getPort()));

        binding.btnToggleServer.setOnClickListener(v -> toggleServer());
        binding.btnCopyUrl.setOnClickListener(v -> copyText("MCP Endpoint", server.getEndpointUrl()));
        binding.btnCopyConfig.setOnClickListener(v -> {
            String json = "{\n  \"mcpServers\": {\n    \"sketchware-pro\": {\n      \"url\": \""
                    + server.getEndpointUrl() + "\"\n    }\n  }\n}";
            copyText("MCP Config", json);
        });
        binding.btnClearLog.setOnClickListener(v -> {
            ioExecutor.execute(() -> McpActionLog.clear(scId));
        });

        McpActionLog.addListener(this);
        server.addStatusListener(this);

        updateServerUi();
        reloadLog();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        McpActionLog.removeListener(this);
        SketchwareMcpServer.getInstance().removeStatusListener(this);
        ioExecutor.shutdown();
    }

    private void toggleServer() {
        SketchwareMcpServer server = SketchwareMcpServer.getInstance();
        if (server.isRunning()) {
            ioExecutor.execute(server::stop);
            return;
        }
        int port = SketchwareMcpServer.DEFAULT_PORT;
        try {
            String raw = binding.portInput.getText() != null ? binding.portInput.getText().toString().trim() : "";
            if (!raw.isEmpty()) port = Integer.parseInt(raw);
            if (port < 1024 || port > 65535) {
                SketchwareUtil.toastError("Port must be between 1024 and 65535");
                return;
            }
        } catch (NumberFormatException e) {
            SketchwareUtil.toastError("Invalid port number");
            return;
        }
        final int finalPort = port;
        ioExecutor.execute(() -> {
            try {
                server.start(scId, finalPort);
                runOnUiThread(() -> SketchwareUtil.toast("MCP Server started on 127.0.0.1:" + finalPort));
            } catch (Exception e) {
                runOnUiThread(() -> SketchwareUtil.toastError("Failed to start MCP Server: " + e.getMessage()));
            }
        });
    }

    private void confirmAndUndo(McpActionLog.Entry entry) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Undo Action?")
                .setMessage("Revert \"" + entry.tool + "\" (" + entry.summary + ") and restore previous files?")
                .setPositiveButton("Undo", (d, w) -> {
                    ioExecutor.execute(() -> {
                        String err = McpActionLog.undo(scId, entry.id);
                        runOnUiThread(() -> {
                            if (err == null) {
                                SketchwareUtil.toast("Action undone & files restored");
                            } else {
                                SketchwareUtil.toastError(err);
                            }
                        });
                    });
                })
                .setNegativeButton(R.string.common_word_cancel, null)
                .show();
    }

    private void updateServerUi() {
        SketchwareMcpServer server = SketchwareMcpServer.getInstance();
        boolean running = server.isRunning();
        binding.serverStatusText.setText(running
                ? "RUNNING • " + server.getEndpointUrl()
                : "STOPPED • Localhost 127.0.0.1");
        binding.btnToggleServer.setText(running ? R.string.mcp_manager_stop : R.string.mcp_manager_start);
        binding.portInput.setEnabled(!running);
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
