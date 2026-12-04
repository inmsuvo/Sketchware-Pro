package pro.sketchware.mcp;

import android.content.Context;

import com.besome.sketch.beans.BlockBean;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import a.a.a.jC;
import a.a.a.yq;
import mod.hey.studios.project.ProjectSettings;
import pro.sketchware.utility.FileUtil;

/**
 * Manages direct full-class Java edits (triggered from "Edit <ClassName>" at the top of Event tab).
 * Persists custom class code so APK builds use it directly, and also syncs edits inside
 * {@code initializeLogic()} back to {@code onCreate_initializeLogic} using {@link EventBlockCodeMerger}
 * so untouched visual blocks remain visual blocks while extra edited code appears in ASD blocks.
 */
public final class DirectJavaClassManager {

    private DirectJavaClassManager() {
    }

    public static File getCustomClassFile(String scId, String javaName) {
        return new File(
                FileUtil.getExternalStorageDir()
                        + "/.sketchware/data/" + scId + "/direct_java/" + javaName
        );
    }

    public static boolean hasCustomClass(String scId, String javaName) {
        if (scId == null || javaName == null) return false;
        File f = getCustomClassFile(scId, javaName);
        return f.exists() && !FileUtil.readFile(f.getAbsolutePath()).trim().isEmpty();
    }

    public static String getCustomClass(String scId, String javaName) {
        File f = getCustomClassFile(scId, javaName);
        return f.exists() ? FileUtil.readFile(f.getAbsolutePath()) : "";
    }

    public static void setCustomClass(String scId, String javaName, String code) {
        File f = getCustomClassFile(scId, javaName);
        FileUtil.writeFile(f.getAbsolutePath(), code != null ? code : "");
    }

    public static void clearCustomClass(String scId, String javaName) {
        File f = getCustomClassFile(scId, javaName);
        if (f.exists()) {
            FileUtil.deleteFile(f.getAbsolutePath());
        }
    }

    /**
     * Extracts the body of {@code private void initializeLogic() { ... }} from {@code fullJavaCode}
     * and merges it against existing {@code onCreate_initializeLogic} visual blocks.
     */
    public static void syncInitializeLogicBlocks(Context context, String scId, String javaName, String fullJavaCode) {
        if (context == null || scId == null || javaName == null || fullJavaCode == null) return;
        try {
            String body = extractMethodBody(fullJavaCode, "initializeLogic");
            if (body == null) return;

            ArrayList<BlockBean> currentBlocks = jC.a(scId).a(javaName, "onCreate_initializeLogic");
            if (currentBlocks == null) currentBlocks = new ArrayList<>();

            yq yq = new yq(context.getApplicationContext(), scId);
            yq.a(jC.c(scId), jC.b(scId), jC.a(scId));

            String actName = javaName.endsWith(".java") ? javaName.substring(0, javaName.length() - 5) : javaName;
            boolean isFragment = actName.toLowerCase().contains("fragment");
            ProjectSettings ps = new ProjectSettings(scId);
            boolean isVb = ProjectSettings.SETTING_GENERIC_VALUE_TRUE.equals(
                    ps.getValue(ProjectSettings.SETTING_ENABLE_VIEWBINDING, "false")
            );

            List<EventBlockCodeMerger.BlockSegment> segments = EventBlockCodeMerger.extractSegments(
                    currentBlocks, actName, yq.N, isVb, isFragment
            );
            ArrayList<BlockBean> merged = EventBlockCodeMerger.mergeEditedJavaWithBlocks(segments, body, 10);
            jC.a(scId).a(javaName, "onCreate_initializeLogic", merged);
            jC.a(scId).f();
        } catch (Exception ignored) {
        }
    }

    /**
     * Finds `void <methodName>() { ... }` and returns its inner body using brace matching.
     */
    public static String extractMethodBody(String source, String methodName) {
        String marker = "void " + methodName + "(";
        int idx = source.indexOf(marker);
        if (idx < 0) return null;
        int openBrace = source.indexOf('{', idx + marker.length());
        if (openBrace < 0) return null;

        int depth = 0;
        boolean inString = false;
        boolean inChar = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;

        for (int i = openBrace; i < source.length(); i++) {
            char c = source.charAt(i);
            char next = (i + 1 < source.length()) ? source.charAt(i + 1) : '\0';

            if (inLineComment) {
                if (c == '\n') inLineComment = false;
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                }
                continue;
            }
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (inChar) {
                if (c == '\\') {
                    i++;
                } else if (c == '\'') {
                    inChar = false;
                }
                continue;
            }

            if (c == '/' && next == '/') {
                inLineComment = true;
                i++;
            } else if (c == '/' && next == '*') {
                inBlockComment = true;
                i++;
            } else if (c == '"') {
                inString = true;
            } else if (c == '\'') {
                inChar = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(openBrace + 1, i).trim();
                }
            }
        }
        return null;
    }
}
