package pro.sketchware.editor;

import android.content.Context;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.LinkedHashMap;
import java.util.Map;

import io.github.rosemoe.sora.widget.CodeEditor;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Context-aware code snippet inserter and Go-to-Line navigator for {@code SrcCodeEditor}.
 * Automatically adapts snippets for Kotlin/Compose, Java, XML, and ProGuard (.pro) files.
 */
public final class EditorSnippetsHelper {

    private EditorSnippetsHelper() {
    }

    public static void showInsertSnippetDialog(Context context, CodeEditor editor, int languageId, String fileTitle) {
        Map<String, String> snippets = getSnippetsFor(languageId, fileTitle);
        String[] labels = snippets.keySet().toArray(new String[0]);

        new MaterialAlertDialogBuilder(context)
                .setTitle("Insert Code Snippet")
                .setItems(labels, (dialog, which) -> {
                    String code = snippets.get(labels[which]);
                    if (code != null && editor != null) {
                        editor.insertText(code, code.length());
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    public static void showGoToLineDialog(Context context, CodeEditor editor) {
        if (editor == null) return;
        int totalLines = Math.max(1, editor.getText().getLineCount());

        EditText input = new EditText(context);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("1 - " + totalLines);

        FrameLayout wrapper = new FrameLayout(context);
        int pad = Math.round(20 * context.getResources().getDisplayMetrics().density);
        wrapper.setPadding(pad, pad / 2, pad, 0);
        wrapper.addView(input);

        new MaterialAlertDialogBuilder(context)
                .setTitle("Go to Line (1 - " + totalLines + ")")
                .setView(wrapper)
                .setPositiveButton("Go", (dialog, which) -> {
                    String raw = input.getText().toString().trim();
                    if (raw.isEmpty()) return;
                    try {
                        int line = Integer.parseInt(raw);
                        int clamped = Math.max(1, Math.min(line, totalLines)) - 1;
                        editor.jumpToLine(clamped);
                    } catch (NumberFormatException e) {
                        SketchwareUtil.toastError("Invalid line number");
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static Map<String, String> getSnippetsFor(int languageId, String fileTitle) {
        Map<String, String> map = new LinkedHashMap<>();
        boolean isProguard = fileTitle != null && (fileTitle.endsWith(".pro") || fileTitle.toLowerCase().contains("proguard"));

        if (isProguard) {
            map.put("Keep Gson SerializedName fields",
                    "-keepclassmembers class * {\n    @com.google.gson.annotations.SerializedName <fields>;\n}\n");
            map.put("Keep Parcelable CREATOR",
                    "-keepclassmembers class * implements android.os.Parcelable {\n    public static final android.os.Parcelable$Creator CREATOR;\n}\n");
            map.put("Keep WebView @JavascriptInterface",
                    "-keepclassmembers class * {\n    @android.webkit.JavascriptInterface <methods>;\n}\n");
            map.put("Keep Model / Data package",
                    "-keep class com.yourapp.model.** { *; }\n");
            map.put("Kotlin & Compose Safe Rules",
                    "-dontwarn kotlin.**\n-dontwarn kotlinx.**\n-dontwarn androidx.compose.**\n-keep class kotlin.Metadata { *; }\n");
            return map;
        }

        if (languageId == 1) { // Kotlin / Compose
            map.put("Compose Screen (@Composable)",
                    "@Composable\nfun MyScreen() {\n    Column(\n        modifier = Modifier.fillMaxSize().padding(16.dp),\n        verticalArrangement = Arrangement.spacedBy(12.dp)\n    ) {\n        Text(\"Hello Compose\", style = MaterialTheme.typography.headlineSmall)\n    }\n}\n");
            map.put("Compose rememberState",
                    "var value by remember { mutableStateOf(\"\") }\n");
            map.put("Compose LazyColumn List",
                    "LazyColumn(\n    modifier = Modifier.fillMaxSize(),\n    contentPadding = PaddingValues(16.dp),\n    verticalArrangement = Arrangement.spacedBy(8.dp)\n) {\n    items(itemsList) { item ->\n        Card(modifier = Modifier.fillMaxWidth()) {\n            Text(text = item.toString(), modifier = Modifier.padding(16.dp))\n        }\n    }\n}\n");
            map.put("Compose LaunchedEffect",
                    "LaunchedEffect(Unit) {\n    // Run suspend work once\n}\n");
            map.put("Compose Scaffold + TopAppBar",
                    "Scaffold(\n    topBar = {\n        TopAppBar(title = { Text(\"Title\") })\n    }\n) { innerPadding ->\n    Column(modifier = Modifier.padding(innerPadding).fillMaxSize()) {\n    }\n}\n");
            map.put("Coroutine IO -> Main",
                    "CoroutineScope(Dispatchers.IO).launch {\n    // Background work\n    withContext(Dispatchers.Main) {\n        // Update UI\n    }\n}\n");
            return map;
        }

        if (languageId == 2) { // XML
            map.put("MaterialCardView",
                    "<com.google.android.material.card.MaterialCardView\n    android:layout_width=\"match_parent\"\n    android:layout_height=\"wrap_content\"\n    android:layout_margin=\"12dp\"\n    app:cardCornerRadius=\"16dp\"\n    app:contentPadding=\"16dp\">\n\n</com.google.android.material.card.MaterialCardView>\n");
            map.put("TextInputLayout + EditText",
                    "<com.google.android.material.textfield.TextInputLayout\n    android:layout_width=\"match_parent\"\n    android:layout_height=\"wrap_content\"\n    android:hint=\"Enter text\">\n    <com.google.android.material.textfield.TextInputEditText\n        android:layout_width=\"match_parent\"\n        android:layout_height=\"wrap_content\" />\n</com.google.android.material.textfield.TextInputLayout>\n");
            map.put("LinearLayout (Vertical)",
                    "<LinearLayout\n    android:layout_width=\"match_parent\"\n    android:layout_height=\"wrap_content\"\n    android:orientation=\"vertical\"\n    android:padding=\"16dp\">\n\n</LinearLayout>\n");
            map.put("RecyclerView",
                    "<androidx.recyclerview.widget.RecyclerView\n    android:id=\"@+id/recycler_view\"\n    android:layout_width=\"match_parent\"\n    android:layout_height=\"match_parent\" />\n");
            return map;
        }

        // Java
        map.put("Background Thread -> UI Thread",
                "new Thread(() -> {\n    // Background work\n    runOnUiThread(() -> {\n        // Update UI\n    });\n}).start();\n");
        map.put("Material AlertDialog",
                "new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)\n    .setTitle(\"Title\")\n    .setMessage(\"Message\")\n    .setPositiveButton(\"OK\", (d, w) -> {\n    })\n    .setNegativeButton(\"Cancel\", null)\n    .show();\n");
        map.put("SharedPreferences Read/Write",
                "android.content.SharedPreferences prefs = getSharedPreferences(\"app_prefs\", MODE_PRIVATE);\nprefs.edit().putString(\"key\", \"value\").apply();\nString saved = prefs.getString(\"key\", \"\");\n");
        map.put("Start Activity Intent",
                "android.content.Intent intent = new android.content.Intent(this, TargetActivity.class);\nintent.putExtra(\"key\", \"value\");\nstartActivity(intent);\n");
        map.put("Toast Message",
                "android.widget.Toast.makeText(getApplicationContext(), \"Message\", android.widget.Toast.LENGTH_SHORT).show();\n");
        return map;
    }
}
