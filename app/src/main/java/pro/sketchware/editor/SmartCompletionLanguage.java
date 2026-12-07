package pro.sketchware.editor;

import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.rosemoe.sora.lang.Language;
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager;
import io.github.rosemoe.sora.lang.completion.CompletionCancelledException;
import io.github.rosemoe.sora.lang.completion.CompletionHelper;
import io.github.rosemoe.sora.lang.completion.CompletionItemKind;
import io.github.rosemoe.sora.lang.completion.CompletionPublisher;
import io.github.rosemoe.sora.lang.completion.SimpleCompletionItem;
import io.github.rosemoe.sora.lang.format.Formatter;
import io.github.rosemoe.sora.lang.smartEnter.NewlineHandler;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.ContentReference;
import io.github.rosemoe.sora.widget.SymbolPairMatch;

/**
 * Delegating Sora Language wrapper that preserves full syntax highlighting & formatting
 * from JavaLanguage / TextMateLanguage while adding Android Studio-style smart auto-complete
 * for Java, Kotlin, and XML (SDK classes, dot-members, document symbols, XML tags/attrs, snippets).
 */
public class SmartCompletionLanguage implements Language {

    public static final int MODE_JAVA = 0;
    public static final int MODE_KOTLIN = 1;
    public static final int MODE_XML = 2;

    private static final Pattern IDENTIFIER_PATTERN = Pattern.compile("\\b[A-Za-z_][A-Za-z0-9_]{2,}\\b");

    private static final String[] ANDROID_CLASSES = {
            "Activity", "AppCompatActivity", "Fragment", "DialogFragment", "Service", "BroadcastReceiver",
            "Intent", "PendingIntent", "Bundle", "Context", "Application", "SharedPreferences",
            "View", "ViewGroup", "LayoutInflater", "LinearLayout", "RelativeLayout", "FrameLayout",
            "ConstraintLayout", "CoordinatorLayout", "ScrollView", "RecyclerView", "ListView",
            "TextView", "EditText", "Button", "ImageView", "ImageButton", "CheckBox", "Switch",
            "ProgressBar", "SeekBar", "WebView", "Toolbar", "CardView", "MaterialCardView",
            "MaterialButton", "FloatingActionButton", "Snackbar", "Toast", "AlertDialog",
            "MaterialAlertDialogBuilder", "BottomSheetDialog", "PopupMenu",
            "Handler", "Looper", "Thread", "ExecutorService", "Executors", "Runnable",
            "Uri", "File", "FileInputStream", "FileOutputStream", "BufferedReader", "InputStreamReader",
            "Bitmap", "BitmapFactory", "Canvas", "Paint", "Color", "Drawable", "Typeface",
            "Log", "Build", "Environment", "Settings", "ClipboardManager", "NotificationManager",
            "String", "StringBuilder", "Integer", "Long", "Double", "Boolean", "Object", "Exception",
            "ArrayList", "List", "HashMap", "Map", "HashSet", "Set", "Collections", "Arrays",
            "JSONObject", "JSONArray", "Gson", "OkHttpClient", "Request", "Response",
            "SketchwareUtil", "FileUtil", "RequestNetwork", "R"
    };

    private static final String[] DOT_MEMBERS = {
            "setText(", "getText()", "getText().toString()", "setTextColor(", "setTextSize(",
            "setVisibility(View.VISIBLE)", "setVisibility(View.GONE)", "setVisibility(View.INVISIBLE)",
            "setEnabled(", "setClickable(", "setBackgroundColor(", "setBackgroundResource(",
            "setImageResource(", "setOnClickListener(", "setOnLongClickListener(",
            "findViewById(R.id.", "startActivity(", "finish()", "getApplicationContext()",
            "getResources()", "getString(R.string.", "getSharedPreferences(", "getSystemService(",
            "putExtra(", "getStringExtra(", "getIntExtra(", "getBooleanExtra(", "setAction(", "setData(",
            "makeText(", "show()", "dismiss()", "cancel()", "toString()", "equals(", "equalsIgnoreCase(",
            "length()", "isEmpty()", "trim()", "contains(", "startsWith(", "endsWith(", "replace(",
            "split(", "substring(", "toLowerCase()", "toUpperCase()", "format(",
            "size()", "add(", "addAll(", "get(", "set(", "remove(", "clear()", "put(", "containsKey(",
            "append(", "post(", "postDelayed(", "runOnUiThread(", "execute(", "start()",
            "d(TAG, ", "e(TAG, ", "w(TAG, ", "i(TAG, ", "toast(", "toastError("
    };

    private static final String[] KOTLIN_KEYWORDS = {
            "fun ", "val ", "var ", "class ", "data class ", "sealed class ", "object ",
            "companion object", "interface ", "enum class ", "override fun ", "private fun ",
            "suspend fun ", "lateinit var ", "by lazy { }", "when (", "return", "if (", "else",
            "for (", "while (", "try {", "catch (e: Exception) {", "finally {", "import ", "package ",
            "null", "true", "false", "this", "super", "is ", "as ", "in ",
            "let { ", "apply { ", "also { ", "run { ", "with(", "listOf(", "mutableListOf(",
            "mapOf(", "mutableMapOf(", "arrayListOf(", "CoroutineScope(Dispatchers.IO).launch { ",
            "withContext(Dispatchers.Main) { "
    };

    private static final String[][] JAVA_SNIPPETS = {
            {"logd", "Log.d(TAG, ...)", "Log.d(\"TAG\", \"\");"},
            {"loge", "Log.e(TAG, ...)", "Log.e(\"TAG\", \"\", e);"},
            {"toast", "Toast.makeText(...).show()", "Toast.makeText(getApplicationContext(), \"\", Toast.LENGTH_SHORT).show();"},
            {"onclick", "setOnClickListener lambda", "setOnClickListener(v -> {\n    \n});"},
            {"intent", "Start Activity Intent", "Intent intent = new Intent(getApplicationContext(), MainActivity.class);\nstartActivity(intent);"},
            {"runui", "runOnUiThread lambda", "runOnUiThread(() -> {\n    \n});"},
            {"trycatch", "try / catch block", "try {\n    \n} catch (Exception e) {\n    e.printStackTrace();\n}"},
            {"fori", "Indexed for loop", "for (int i = 0; i < ; i++) {\n    \n}"}
    };

    private static final String[][] KOTLIN_SNIPPETS = {
            {"logd", "Log.d(TAG, ...)", "Log.d(\"TAG\", \"\")"},
            {"toast", "Toast.makeText(...).show()", "Toast.makeText(applicationContext, \"\", Toast.LENGTH_SHORT).show()"},
            {"onclick", "setOnClickListener { }", "setOnClickListener {\n    \n}"},
            {"intent", "Start Activity Intent", "startActivity(Intent(this, MainActivity::class.java))"},
            {"launch", "CoroutineScope launch", "CoroutineScope(Dispatchers.IO).launch {\n    \n}"},
            {"trycatch", "try / catch block", "try {\n    \n} catch (e: Exception) {\n    e.printStackTrace()\n}"}
    };

    private static final String[] XML_TAGS = {
            "LinearLayout", "RelativeLayout", "FrameLayout", "ConstraintLayout", "CoordinatorLayout",
            "ScrollView", "NestedScrollView", "HorizontalScrollView", "RecyclerView", "ListView",
            "TextView", "EditText", "Button", "ImageView", "ImageButton", "CheckBox", "RadioButton",
            "RadioGroup", "Switch", "ProgressBar", "SeekBar", "WebView", "View", "include",
            "com.google.android.material.card.MaterialCardView",
            "com.google.android.material.button.MaterialButton",
            "com.google.android.material.materialswitch.MaterialSwitch",
            "com.google.android.material.floatingactionbutton.FloatingActionButton",
            "com.google.android.material.appbar.AppBarLayout",
            "com.google.android.material.appbar.MaterialToolbar",
            "com.google.android.material.textfield.TextInputLayout",
            "com.google.android.material.textfield.TextInputEditText",
            "manifest", "uses-permission", "application", "activity", "service", "receiver",
            "provider", "intent-filter", "action", "category", "data", "meta-data", "queries",
            "resources", "string", "color", "style", "item", "dimen", "string-array", "selector", "shape"
    };

    private static final String[] XML_ATTRS = {
            "android:id=\"@+id/\"",
            "android:layout_width=\"match_parent\"",
            "android:layout_width=\"wrap_content\"",
            "android:layout_height=\"match_parent\"",
            "android:layout_height=\"wrap_content\"",
            "android:layout_weight=\"1\"",
            "android:orientation=\"vertical\"",
            "android:orientation=\"horizontal\"",
            "android:gravity=\"center\"",
            "android:layout_gravity=\"center\"",
            "android:padding=\"16dp\"",
            "android:paddingHorizontal=\"16dp\"",
            "android:paddingVertical=\"8dp\"",
            "android:layout_margin=\"8dp\"",
            "android:layout_marginTop=\"8dp\"",
            "android:layout_marginBottom=\"8dp\"",
            "android:text=\"\"",
            "android:textSize=\"16sp\"",
            "android:textColor=\"?attr/colorOnSurface\"",
            "android:textStyle=\"bold\"",
            "android:hint=\"\"",
            "android:inputType=\"text\"",
            "android:singleLine=\"true\"",
            "android:maxLines=\"1\"",
            "android:background=\"\"",
            "android:visibility=\"visible\"",
            "android:visibility=\"gone\"",
            "android:clickable=\"true\"",
            "android:focusable=\"true\"",
            "android:src=\"@drawable/\"",
            "android:scaleType=\"centerCrop\"",
            "android:name=\"\"",
            "android:exported=\"true\"",
            "android:exported=\"false\"",
            "android:theme=\"@style/AppTheme\"",
            "android:label=\"@string/app_name\"",
            "android:icon=\"@mipmap/ic_launcher\"",
            "app:cardCornerRadius=\"16dp\"",
            "app:cardElevation=\"0dp\"",
            "app:cardBackgroundColor=\"?attr/colorSurfaceContainer\"",
            "app:tint=\"?attr/colorPrimary\"",
            "app:icon=\"@drawable/\"",
            "app:layout_behavior=\"@string/appbar_scrolling_view_behavior\"",
            "xmlns:android=\"http://schemas.android.com/apk/res/android\"",
            "xmlns:app=\"http://schemas.android.com/apk/res-auto\"",
            "xmlns:tools=\"http://schemas.android.com/tools\""
    };

    private final Language delegate;
    private final int mode;

    public SmartCompletionLanguage(@NonNull Language delegate, int mode) {
        this.delegate = delegate;
        this.mode = mode;
    }

    public int getMode() {
        return mode;
    }

    @NonNull
    @Override
    public AnalyzeManager getAnalyzeManager() {
        return delegate.getAnalyzeManager();
    }

    @Override
    public int getInterruptionLevel() {
        return delegate.getInterruptionLevel();
    }

    @Override
    public void requireAutoComplete(
            @NonNull ContentReference content,
            @NonNull CharPosition position,
            @NonNull CompletionPublisher publisher,
            @NonNull Bundle extraArguments
    ) throws CompletionCancelledException {
        try {
            delegate.requireAutoComplete(content, position, publisher, extraArguments);
        } catch (CompletionCancelledException e) {
            throw e;
        } catch (Throwable ignored) {
        }

        if (mode == MODE_XML) {
            completeXml(content, position, publisher);
        } else {
            completeJvm(content, position, publisher, mode == MODE_KOTLIN);
        }
    }

    private void completeJvm(ContentReference content, CharPosition position, CompletionPublisher publisher, boolean isKotlin) {
        String prefix = CompletionHelper.computePrefix(content, position, ch ->
                Character.isJavaIdentifierPart(ch));
        String lineText = content.getLine(position.line).toString();
        int col = Math.min(position.column, lineText.length());
        int beforePrefixIdx = col - prefix.length() - 1;
        boolean afterDot = beforePrefixIdx >= 0 && lineText.charAt(beforePrefixIdx) == '.';

        if (prefix.isEmpty() && !afterDot) return;
        String lower = prefix.toLowerCase(Locale.US);
        Set<String> seen = new LinkedHashSet<>();

        if (afterDot) {
            for (String m : DOT_MEMBERS) {
                if (m.toLowerCase(Locale.US).startsWith(lower) && seen.add(m)) {
                    publisher.addItem(new SimpleCompletionItem(m, "Method", prefix.length(), m)
                            .kind(CompletionItemKind.Method));
                }
            }
            return;
        }

        // Snippets
        String[][] snippets = isKotlin ? KOTLIN_SNIPPETS : JAVA_SNIPPETS;
        for (String[] sn : snippets) {
            if (sn[0].startsWith(lower) && seen.add(sn[0])) {
                publisher.addItem(new SimpleCompletionItem(sn[0], sn[1], prefix.length(), sn[2])
                        .kind(CompletionItemKind.Snippet));
            }
        }

        // Kotlin keywords
        if (isKotlin) {
            for (String kw : KOTLIN_KEYWORDS) {
                if (kw.toLowerCase(Locale.US).startsWith(lower) && seen.add(kw)) {
                    publisher.addItem(new SimpleCompletionItem(kw.trim(), "Keyword", prefix.length(), kw)
                            .kind(CompletionItemKind.Keyword));
                }
            }
        }

        // Android SDK & Java classes
        for (String cls : ANDROID_CLASSES) {
            if (cls.toLowerCase(Locale.US).startsWith(lower) && seen.add(cls)) {
                publisher.addItem(new SimpleCompletionItem(cls, "Android / SDK", prefix.length(), cls)
                        .kind(CompletionItemKind.Class));
            }
        }

        // Live identifiers from current document (variables, fields, methods)
        String fullText = content.toString();
        Matcher matcher = IDENTIFIER_PATTERN.matcher(fullText);
        int addedLocal = 0;
        while (matcher.find() && addedLocal < 40) {
            String token = matcher.group();
            if (!token.equals(prefix) && token.toLowerCase(Locale.US).startsWith(lower) && seen.add(token)) {
                publisher.addItem(new SimpleCompletionItem(token, "Local symbol", prefix.length(), token)
                        .kind(CompletionItemKind.Variable));
                addedLocal++;
            }
        }
    }

    private void completeXml(ContentReference content, CharPosition position, CompletionPublisher publisher) {
        String prefix = CompletionHelper.computePrefix(content, position, ch ->
                Character.isLetterOrDigit(ch) || ch == '_' || ch == ':' || ch == '-' || ch == '.');
        if (prefix.isEmpty()) return;

        String lineText = content.getLine(position.line).toString();
        int col = Math.min(position.column, lineText.length());
        int beforePrefixIdx = col - prefix.length() - 1;
        boolean isTag = beforePrefixIdx >= 0 && lineText.charAt(beforePrefixIdx) == '<';

        String lower = prefix.toLowerCase(Locale.US);
        Set<String> seen = new LinkedHashSet<>();

        if (isTag) {
            for (String tag : XML_TAGS) {
                if (tag.toLowerCase(Locale.US).contains(lower) && seen.add(tag)) {
                    publisher.addItem(new SimpleCompletionItem(tag, "XML Tag", prefix.length(), tag)
                            .kind(CompletionItemKind.Class));
                }
            }
        } else {
            for (String attr : XML_ATTRS) {
                if (attr.toLowerCase(Locale.US).contains(lower) && seen.add(attr)) {
                    publisher.addItem(new SimpleCompletionItem(attr, "XML Attribute", prefix.length(), attr)
                            .kind(CompletionItemKind.Property));
                }
            }
        }
    }

    @Override
    public int getIndentAdvance(@NonNull ContentReference content, int line, int column) {
        return delegate.getIndentAdvance(content, line, column);
    }

    @Override
    public boolean useTab() {
        return delegate.useTab();
    }

    @NonNull
    @Override
    public Formatter getFormatter() {
        return delegate.getFormatter();
    }

    @Override
    public SymbolPairMatch getSymbolPairs() {
        return delegate.getSymbolPairs();
    }

    @Nullable
    @Override
    public NewlineHandler[] getNewlineHandlers() {
        return delegate.getNewlineHandlers();
    }

    @Override
    public void destroy() {
        delegate.destroy();
    }
}
