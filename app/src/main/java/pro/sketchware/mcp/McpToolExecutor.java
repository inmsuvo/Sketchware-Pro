package pro.sketchware.mcp;

import android.content.Context;

import com.besome.sketch.beans.BlockBean;
import com.besome.sketch.beans.ProjectFileBean;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import a.a.a.Fx;
import a.a.a.ProjectBuilder;
import a.a.a.jC;
import a.a.a.kC;
import a.a.a.lC;
import a.a.a.wq;
import a.a.a.yq;
import mod.agus.jcoderz.editor.manage.library.locallibrary.ManageLocalLibrary;
import mod.hey.studios.build.BuildSettings;
import mod.hey.studios.compiler.kotlin.KotlinCompilerBridge;
import mod.hey.studios.project.ProjectSettings;
import mod.hey.studios.project.proguard.ProguardHandler;
import mod.hey.studios.project.stringfog.StringfogHandler;
import mod.hey.studios.util.Helper;
import mod.hilal.saif.android_manifest.AndroidManifestInjector;
import mod.jbk.build.BuildProgressReceiver;
import mod.jbk.build.BuiltInLibraries;
import pro.sketchware.SketchApplication;
import pro.sketchware.utility.FilePathUtil;
import pro.sketchware.utility.FileUtil;

/**
 * Executes all Sketchware Pro MCP tools (A-to-Z project info, settings, files,
 * logic/events, manifest, permissions, dependencies, shrinker/ResMinify, full APK build,
 * action log & undo). Every action is auto-approved and logged with undo snapshots.
 */
public final class McpToolExecutor {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Object BUILD_LOCK = new Object();

    private McpToolExecutor() {
    }

    public static JsonArray listTools() {
        JsonArray tools = new JsonArray();
        tools.add(toolDef("get_project_info", "Get project metadata: app name, package name, workspace name, version code/name, colors, sc_id.", obj()));
        tools.add(toolDef("update_project_info", "Update project metadata (app_name, package_name, project_name, version_code, version_name, color_primary, color_primary_dark, color_accent, color_control_highlight, color_control_normal).",
                props("app_name", "string", "package_name", "string", "project_name", "string", "version_code", "string", "version_name", "string", "color_primary", "string", "color_primary_dark", "string", "color_accent", "string")));
        tools.add(toolDef("get_project_settings", "Get all ProjectSettings (min_sdk, target_sdk, app_class, viewbinding, bridgeless_themes) and BuildSettings (dexer, java_ver, logcat, classpath).", obj()));
        tools.add(toolDef("update_project_settings", "Update ProjectSettings or BuildSettings key-value pairs.",
                props("scope", "string (project or build)", "key", "string", "value", "string"), "scope", "key", "value"));
        tools.add(toolDef("list_project_files", "List all Activities, Layouts, custom Java/Kotlin files, custom resources, and assets in the project.", obj()));
        tools.add(toolDef("read_generated_source", "Read generated Java, XML layout, or AndroidManifest.xml source code for any project file (e.g. MainActivity.java, main.xml, AndroidManifest.xml).",
                props("filename", "string"), "filename"));
        tools.add(toolDef("read_project_file", "Read a custom project file under java, resource, or assets directory.",
                props("area", "string (java|resource|assets)", "relative_path", "string"), "area", "relative_path"));
        tools.add(toolDef("write_project_file", "Create or overwrite a custom project file under java, resource, or assets directory.",
                props("area", "string (java|resource|assets)", "relative_path", "string", "content", "string"), "area", "relative_path", "content"));
        tools.add(toolDef("delete_project_file", "Delete a custom project file under java, resource, or assets directory.",
                props("area", "string (java|resource|assets)", "relative_path", "string"), "area", "relative_path"));
        tools.add(toolDef("get_event_code", "Get generated Java code for a specific activity event (e.g. activity_java_name=MainActivity.java, event_key=onCreate_initializeLogic).",
                props("activity_java_name", "string", "event_key", "string"), "activity_java_name", "event_key"));
        tools.add(toolDef("set_event_code", "Directly set Java code for an activity event as an Add Source Directly block.",
                props("activity_java_name", "string", "event_key", "string", "code", "string"), "activity_java_name", "event_key", "code"));
        tools.add(toolDef("get_manifest", "Read the live 3-way merged AndroidManifest.xml of the project.", obj()));
        tools.add(toolDef("set_manifest", "Edit AndroidManifest.xml using 3-way smart merge (auto-generated additions/removals still work while preserving your edits).",
                props("xml", "string"), "xml"));
        tools.add(toolDef("reset_manifest", "Reset custom AndroidManifest.xml back to Sketchware Pro auto-generated manifest.", obj()));
        tools.add(toolDef("get_permissions", "List all permissions configured in Permission Manager.", obj()));
        tools.add(toolDef("set_permissions", "Replace or add/remove permissions in Permission Manager (pass full list in permissions array).",
                props("permissions", "array of permission strings"), "permissions"));
        tools.add(toolDef("list_dependencies", "List enabled project Local Libraries and all available Local Libraries in /.sketchware/libs/local_libs/.", obj()));
        tools.add(toolDef("manage_local_library", "Enable or disable a local library dependency by name in the project.",
                props("library_name", "string", "enabled", "boolean"), "library_name", "enabled"));
        tools.add(toolDef("get_shrinker_config", "Get Code Shrinking config (enabled, r8, shrink, obfuscate, optimize, res_minify, stringfog, debug, proguard_rules).", obj()));
        tools.add(toolDef("update_shrinker_config", "Update Code Shrinking settings (enabled, r8, shrink, obfuscate, optimize, res_minify, stringfog, debug, proguard_rules).",
                props("enabled", "boolean", "r8", "boolean", "shrink", "boolean", "obfuscate", "boolean", "optimize", "boolean", "res_minify", "boolean", "stringfog", "boolean", "debug", "boolean", "proguard_rules", "string")));
        tools.add(toolDef("build_project", "Compile and build the Sketchware Pro APK natively on device, returning success status, APK path, stage progress, and exact compiler/AAPT2/R8 error logs if build fails.", obj()));
        tools.add(toolDef("get_action_log", "Get the list of all logged MCP actions for this project with undo availability.", obj()));
        tools.add(toolDef("undo_action", "Undo a previous MCP action by action_id (or omit action_id to undo the latest action).",
                props("action_id", "string")));
        return tools;
    }

    public static JsonObject execute(String scId, String toolName, JsonObject args) {
        if (args == null) args = new JsonObject();
        try {
            return switch (toolName) {
                case "get_project_info" -> getProjectInfo(scId);
                case "update_project_info" -> updateProjectInfo(scId, args);
                case "get_project_settings" -> getProjectSettings(scId);
                case "update_project_settings" -> updateProjectSettings(scId, args);
                case "list_project_files" -> listProjectFiles(scId);
                case "read_generated_source" -> readGeneratedSource(scId, args);
                case "read_project_file" -> readProjectFile(scId, args);
                case "write_project_file" -> writeProjectFile(scId, args);
                case "delete_project_file" -> deleteProjectFile(scId, args);
                case "get_event_code" -> getEventCode(scId, args);
                case "set_event_code" -> setEventCode(scId, args);
                case "get_manifest" -> getManifest(scId);
                case "set_manifest" -> setManifest(scId, args);
                case "reset_manifest" -> resetManifest(scId);
                case "get_permissions" -> getPermissions(scId);
                case "set_permissions" -> setPermissions(scId, args);
                case "list_dependencies" -> listDependencies(scId);
                case "manage_local_library" -> manageLocalLibrary(scId, args);
                case "get_shrinker_config" -> getShrinkerConfig(scId);
                case "update_shrinker_config" -> updateShrinkerConfig(scId, args);
                case "build_project" -> buildProject(scId);
                case "get_action_log" -> getActionLog(scId);
                case "undo_action" -> undoAction(scId, args);
                default -> errorResult(scId, toolName, "Unknown tool: " + toolName);
            };
        } catch (Throwable t) {
            String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            McpActionLog.record(scId, toolName, "Error: " + msg, null, false, msg);
            return toolTextResult(GSON.toJson(mapOf("success", false, "error", msg)), true);
        }
    }

    // ------------------------------------------------------------------
    // Project Info & Settings
    // ------------------------------------------------------------------
    private static JsonObject getProjectInfo(String scId) {
        HashMap<String, Object> info = lC.b(scId);
        McpActionLog.record(scId, "get_project_info", "Read project metadata", null, true, null);
        return toolTextResult(GSON.toJson(info != null ? info : new HashMap<>()), false);
    }

    private static JsonObject updateProjectInfo(String scId, JsonObject args) {
        String projectFilePath = wq.c(scId) + File.separator + "project";
        List<McpActionLog.FileSnapshot> snaps = Collections.singletonList(McpActionLog.captureSnapshot(projectFilePath));
        HashMap<String, Object> info = lC.b(scId);
        if (info == null) {
            return errorResult(scId, "update_project_info", "Project not found: " + scId);
        }
        List<String> changed = new ArrayList<>();
        Map<String, String> keyMap = new HashMap<>();
        keyMap.put("app_name", "my_app_name");
        keyMap.put("package_name", "my_sc_pkg_name");
        keyMap.put("project_name", "my_ws_name");
        keyMap.put("version_code", "sc_ver_code");
        keyMap.put("version_name", "sc_ver_name");
        keyMap.put("color_primary", "color_primary");
        keyMap.put("color_primary_dark", "color_primary_dark");
        keyMap.put("color_accent", "color_accent");
        keyMap.put("color_control_highlight", "color_control_highlight");
        keyMap.put("color_control_normal", "color_control_normal");

        for (Map.Entry<String, String> e : keyMap.entrySet()) {
            if (args.has(e.getKey()) && !args.get(e.getKey()).isJsonNull()) {
                info.put(e.getValue(), args.get(e.getKey()).getAsString());
                changed.add(e.getKey());
            }
        }
        lC.b(scId, info);
        String summary = "Updated project info: " + String.join(", ", changed);
        McpActionLog.Entry entry = McpActionLog.record(scId, "update_project_info", summary, snaps, true, null);
        return toolTextResult(GSON.toJson(mapOf("success", true, "action_id", entry.id, "updated_fields", changed)), false);
    }

    private static JsonObject getProjectSettings(String scId) {
        ProjectSettings ps = new ProjectSettings(scId);
        BuildSettings bs = new BuildSettings(scId);

        Map<String, Object> projectMap = new HashMap<>();
        projectMap.put(ProjectSettings.SETTING_MINIMUM_SDK_VERSION, ps.getValue(ProjectSettings.SETTING_MINIMUM_SDK_VERSION, "21"));
        projectMap.put(ProjectSettings.SETTING_TARGET_SDK_VERSION, ps.getValue(ProjectSettings.SETTING_TARGET_SDK_VERSION, "28"));
        projectMap.put(ProjectSettings.SETTING_APPLICATION_CLASS, ps.getValue(ProjectSettings.SETTING_APPLICATION_CLASS, ".SketchApplication"));
        projectMap.put(ProjectSettings.SETTING_ENABLE_BRIDGELESS_THEMES, ps.getValue(ProjectSettings.SETTING_ENABLE_BRIDGELESS_THEMES, "false"));
        projectMap.put(ProjectSettings.SETTING_ENABLE_VIEWBINDING, ps.getValue(ProjectSettings.SETTING_ENABLE_VIEWBINDING, "false"));
        projectMap.put(ProjectSettings.SETTING_DISABLE_OLD_METHODS, ps.getValue(ProjectSettings.SETTING_DISABLE_OLD_METHODS, "false"));
        projectMap.put(ProjectSettings.SETTING_NEW_XML_COMMAND, ps.getValue(ProjectSettings.SETTING_NEW_XML_COMMAND, "false"));

        Map<String, Object> buildMap = new HashMap<>();
        buildMap.put(BuildSettings.SETTING_DEXER, bs.getValue(BuildSettings.SETTING_DEXER, BuildSettings.SETTING_DEXER_D8));
        buildMap.put(BuildSettings.SETTING_JAVA_VERSION, bs.getValue(BuildSettings.SETTING_JAVA_VERSION, BuildSettings.SETTING_JAVA_VERSION_1_8));
        buildMap.put(BuildSettings.SETTING_NO_HTTP_LEGACY, bs.getValue(BuildSettings.SETTING_NO_HTTP_LEGACY, "false"));
        buildMap.put(BuildSettings.SETTING_NO_WARNINGS, bs.getValue(BuildSettings.SETTING_NO_WARNINGS, "false"));
        buildMap.put(BuildSettings.SETTING_ENABLE_LOGCAT, bs.getValue(BuildSettings.SETTING_ENABLE_LOGCAT, "false"));
        buildMap.put(BuildSettings.SETTING_CLASSPATH, bs.getValue(BuildSettings.SETTING_CLASSPATH, ""));
        buildMap.put(BuildSettings.SETTING_ANDROID_JAR_PATH, bs.getValue(BuildSettings.SETTING_ANDROID_JAR_PATH, ""));

        McpActionLog.record(scId, "get_project_settings", "Read project & build settings", null, true, null);
        return toolTextResult(GSON.toJson(mapOf("project_settings", projectMap, "build_settings", buildMap)), false);
    }

    private static JsonObject updateProjectSettings(String scId, JsonObject args) {
        String scope = getStringArg(args, "scope", "project");
        String key = getStringArg(args, "key", "");
        String value = getStringArg(args, "value", "");
        if (key.isEmpty()) return errorResult(scId, "update_project_settings", "key is required");

        ProjectSettings settings = "build".equalsIgnoreCase(scope) ? new BuildSettings(scId) : new ProjectSettings(scId);
        List<McpActionLog.FileSnapshot> snaps = Collections.singletonList(McpActionLog.captureSnapshot(settings.getPath()));
        settings.setValue(key, value);

        String summary = "Set " + scope + " setting " + key + "=" + value;
        McpActionLog.Entry entry = McpActionLog.record(scId, "update_project_settings", summary, snaps, true, null);
        return toolTextResult(GSON.toJson(mapOf("success", true, "action_id", entry.id, "scope", scope, "key", key, "value", value)), false);
    }

    // ------------------------------------------------------------------
    // Project Files & Source Code
    // ------------------------------------------------------------------
    private static JsonObject listProjectFiles(String scId) {
        List<String> activities = new ArrayList<>();
        List<String> layouts = new ArrayList<>();
        try {
            for (ProjectFileBean bean : jC.b(scId).b()) {
                activities.add(bean.getJavaName());
            }
            for (ProjectFileBean bean : jC.b(scId).c()) {
                layouts.add(bean.getXmlName());
            }
        } catch (Exception ignored) {
        }
        FilePathUtil fpu = new FilePathUtil();
        Map<String, Object> result = new HashMap<>();
        result.put("activities", activities);
        result.put("layouts", layouts);
        result.put("custom_java", listRelativeFiles(new File(fpu.getPathJava(scId))));
        result.put("custom_resources", listRelativeFiles(new File(fpu.getPathResource(scId))));
        result.put("assets", listRelativeFiles(new File(fpu.getPathAssets(scId))));

        McpActionLog.record(scId, "list_project_files", "Listed project files", null, true, null);
        return toolTextResult(GSON.toJson(result), false);
    }

    private static JsonObject readGeneratedSource(String scId, JsonObject args) {
        String filename = getStringArg(args, "filename", "AndroidManifest.xml");
        Context ctx = SketchApplication.getContext();
        String source = new yq(ctx, scId).getFileSrc(filename, jC.b(scId), jC.a(scId), jC.c(scId));
        McpActionLog.record(scId, "read_generated_source", "Read generated " + filename, null, true, null);
        return toolTextResult(source != null ? source : "", false);
    }

    private static File resolveProjectAreaFile(String scId, String area, String relativePath) {
        FilePathUtil fpu = new FilePathUtil();
        String baseDir = switch (area == null ? "" : area.toLowerCase()) {
            case "java" -> fpu.getPathJava(scId);
            case "resource", "res" -> fpu.getPathResource(scId);
            case "assets", "asset" -> fpu.getPathAssets(scId);
            default -> throw new IllegalArgumentException("Invalid area (use java, resource, or assets): " + area);
        };
        if (relativePath == null || relativePath.trim().isEmpty() || relativePath.contains("..")) {
            throw new IllegalArgumentException("Invalid relative_path: " + relativePath);
        }
        return new File(baseDir, relativePath);
    }

    private static JsonObject readProjectFile(String scId, JsonObject args) {
        String area = getStringArg(args, "area", "java");
        String rel = getStringArg(args, "relative_path", "");
        File file = resolveProjectAreaFile(scId, area, rel);
        if (!file.exists()) {
            return errorResult(scId, "read_project_file", "File not found: " + area + "/" + rel);
        }
        String content = FileUtil.readFile(file.getAbsolutePath());
        McpActionLog.record(scId, "read_project_file", "Read " + area + "/" + rel, null, true, null);
        return toolTextResult(content, false);
    }

    private static JsonObject writeProjectFile(String scId, JsonObject args) {
        String area = getStringArg(args, "area", "java");
        String rel = getStringArg(args, "relative_path", "");
        String content = getStringArg(args, "content", "");
        File file = resolveProjectAreaFile(scId, area, rel);
        List<McpActionLog.FileSnapshot> snaps = Collections.singletonList(McpActionLog.captureSnapshot(file));
        FileUtil.writeFile(file.getAbsolutePath(), content);
        McpActionLog.Entry entry = McpActionLog.record(scId, "write_project_file", "Wrote " + area + "/" + rel, snaps, true, null);
        return toolTextResult(GSON.toJson(mapOf("success", true, "action_id", entry.id, "path", file.getAbsolutePath())), false);
    }

    private static JsonObject deleteProjectFile(String scId, JsonObject args) {
        String area = getStringArg(args, "area", "java");
        String rel = getStringArg(args, "relative_path", "");
        File file = resolveProjectAreaFile(scId, area, rel);
        if (!file.exists()) {
            return errorResult(scId, "delete_project_file", "File not found: " + area + "/" + rel);
        }
        List<McpActionLog.FileSnapshot> snaps = Collections.singletonList(McpActionLog.captureSnapshot(file));
        FileUtil.deleteFile(file.getAbsolutePath());
        McpActionLog.Entry entry = McpActionLog.record(scId, "delete_project_file", "Deleted " + area + "/" + rel, snaps, true, null);
        return toolTextResult(GSON.toJson(mapOf("success", true, "action_id", entry.id)), false);
    }

    // ------------------------------------------------------------------
    // Logic / Events (Direct Java)
    // ------------------------------------------------------------------
    private static JsonObject getEventCode(String scId, JsonObject args) {
        String javaName = getStringArg(args, "activity_java_name", "MainActivity.java");
        String eventKey = getStringArg(args, "event_key", "onCreate_initializeLogic");
        ArrayList<BlockBean> blocks = jC.a(scId).a(javaName, eventKey);
        if (blocks == null) blocks = new ArrayList<>();

        Context ctx = SketchApplication.getContext();
        yq yq = new yq(ctx, scId);
        yq.a(jC.c(scId), jC.b(scId), jC.a(scId));
        String actName = javaName.endsWith(".java") ? javaName.substring(0, javaName.length() - 5) : javaName;
        ProjectSettings ps = new ProjectSettings(scId);
        boolean vb = ProjectSettings.SETTING_GENERIC_VALUE_TRUE.equals(
                ps.getValue(ProjectSettings.SETTING_ENABLE_VIEWBINDING, "false"));
        String code = new Fx(actName, yq.N, blocks, vb).a();
        McpActionLog.record(scId, "get_event_code", "Read event " + javaName + ":" + eventKey, null, true, null);
        return toolTextResult(code != null ? code : "", false);
    }

    private static JsonObject setEventCode(String scId, JsonObject args) {
        String javaName = getStringArg(args, "activity_java_name", "MainActivity.java");
        String eventKey = getStringArg(args, "event_key", "onCreate_initializeLogic");
        String code = getStringArg(args, "code", "");

        String logicFilePath = FileUtil.getExternalStorageDir() + "/.sketchware/data/" + scId + "/logic";
        List<McpActionLog.FileSnapshot> snaps = Collections.singletonList(McpActionLog.captureSnapshot(logicFilePath));

        ArrayList<BlockBean> blocks = new ArrayList<>();
        if (!code.trim().isEmpty()) {
            BlockBean asd = new BlockBean("10", "add source directly %s.inputOnly", " ", "", "addSourceDirectly");
            asd.parameters.add(code);
            blocks.add(asd);
        }
        jC.a(scId).a(javaName, eventKey, blocks);
        jC.a(scId).f();

        McpActionLog.Entry entry = McpActionLog.record(scId, "set_event_code", "Edited event " + javaName + ":" + eventKey, snaps, true, null);
        return toolTextResult(GSON.toJson(mapOf("success", true, "action_id", entry.id, "activity", javaName, "event", eventKey)), false);
    }

    // ------------------------------------------------------------------
    // Manifest & Permissions
    // ------------------------------------------------------------------
    private static JsonObject getManifest(String scId) {
        Context ctx = SketchApplication.getContext();
        String manifest = new yq(ctx, scId).getFileSrc("AndroidManifest.xml", jC.b(scId), jC.a(scId), jC.c(scId));
        McpActionLog.record(scId, "get_manifest", "Read AndroidManifest.xml", null, true, null);
        return toolTextResult(manifest != null ? manifest : "", false);
    }

    private static JsonObject setManifest(String scId, JsonObject args) {
        String xml = getStringArg(args, "xml", "");
        if (xml.trim().isEmpty()) return errorResult(scId, "set_manifest", "xml content is required");

        List<McpActionLog.FileSnapshot> snaps = Arrays.asList(
                McpActionLog.captureSnapshot(AndroidManifestInjector.getPathCustomAndroidManifest(scId)),
                McpActionLog.captureSnapshot(AndroidManifestInjector.getPathCustomAndroidManifestBase(scId))
        );

        Context ctx = SketchApplication.getContext();
        String rawAuto;
        AndroidManifestInjector.setSkipCustomMerge(true);
        try {
            rawAuto = new yq(ctx, scId).getFileSrc("AndroidManifest.xml", jC.b(scId), jC.a(scId), jC.c(scId));
        } finally {
            AndroidManifestInjector.setSkipCustomMerge(false);
        }
        AndroidManifestInjector.setCustomAndroidManifest(scId, xml, rawAuto);

        McpActionLog.Entry entry = McpActionLog.record(scId, "set_manifest", "Updated AndroidManifest.xml (3-way merge)", snaps, true, null);
        return toolTextResult(GSON.toJson(mapOf("success", true, "action_id", entry.id)), false);
    }

    private static JsonObject resetManifest(String scId) {
        List<McpActionLog.FileSnapshot> snaps = Arrays.asList(
                McpActionLog.captureSnapshot(AndroidManifestInjector.getPathCustomAndroidManifest(scId)),
                McpActionLog.captureSnapshot(AndroidManifestInjector.getPathCustomAndroidManifestBase(scId))
        );
        AndroidManifestInjector.clearCustomAndroidManifest(scId);
        McpActionLog.Entry entry = McpActionLog.record(scId, "reset_manifest", "Reset AndroidManifest.xml to auto", snaps, true, null);
        return toolTextResult(GSON.toJson(mapOf("success", true, "action_id", entry.id)), false);
    }

    private static JsonObject getPermissions(String scId) {
        String permPath = new FilePathUtil().getPathPermission(scId);
        List<String> perms = new ArrayList<>();
        if (FileUtil.isExistFile(permPath)) {
            ArrayList<String> parsed = GSON.fromJson(FileUtil.readFile(permPath), Helper.TYPE_STRING);
            if (parsed != null) perms = parsed;
        }
        McpActionLog.record(scId, "get_permissions", "Read permissions (" + perms.size() + ")", null, true, null);
        return toolTextResult(GSON.toJson(mapOf("permissions", perms)), false);
    }

    private static JsonObject setPermissions(String scId, JsonObject args) {
        String permPath = new FilePathUtil().getPathPermission(scId);
        List<McpActionLog.FileSnapshot> snaps = Collections.singletonList(McpActionLog.captureSnapshot(permPath));
        List<String> perms = new ArrayList<>();
        if (args.has("permissions") && args.get("permissions").isJsonArray()) {
            for (JsonElement el : args.getAsJsonArray("permissions")) {
                if (el.isJsonPrimitive()) perms.add(el.getAsString());
            }
        }
        FileUtil.writeFile(permPath, GSON.toJson(perms));
        McpActionLog.Entry entry = McpActionLog.record(scId, "set_permissions", "Updated permissions (" + perms.size() + ")", snaps, true, null);
        return toolTextResult(GSON.toJson(mapOf("success", true, "action_id", entry.id, "count", perms.size())), false);
    }

    // ------------------------------------------------------------------
    // Dependencies & Local Libraries
    // ------------------------------------------------------------------
    private static JsonObject listDependencies(String scId) {
        ManageLocalLibrary mll = new ManageLocalLibrary(scId);
        List<String> enabledLibs = new ArrayList<>();
        for (HashMap<String, Object> item : mll.list) {
            Object name = item.get("name");
            if (name != null) enabledLibs.add(name.toString());
        }
        List<String> availableLibs = new ArrayList<>();
        File localLibsDir = new File(FileUtil.getExternalStorageDir(), ".sketchware/libs/local_libs");
        File[] dirs = localLibsDir.listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                if (d.isDirectory()) availableLibs.add(d.getName());
            }
            Collections.sort(availableLibs);
        }
        McpActionLog.record(scId, "list_dependencies", "Listed local dependencies", null, true, null);
        return toolTextResult(GSON.toJson(mapOf("enabled_local_libraries", enabledLibs, "available_local_libraries", availableLibs)), false);
    }

    private static JsonObject manageLocalLibrary(String scId, JsonObject args) {
        String libName = getStringArg(args, "library_name", "");
        boolean enabled = args.has("enabled") && args.get("enabled").getAsBoolean();
        if (libName.isEmpty()) return errorResult(scId, "manage_local_library", "library_name is required");

        FilePathUtil fpu = new FilePathUtil();
        String configPath = fpu.getPathLocalLibrary(scId);
        List<McpActionLog.FileSnapshot> snaps = Collections.singletonList(McpActionLog.captureSnapshot(configPath));

        ManageLocalLibrary mll = new ManageLocalLibrary(scId);
        ArrayList<HashMap<String, Object>> list = new ArrayList<>(mll.list);
        list.removeIf(m -> libName.equals(String.valueOf(m.get("name"))));

        if (enabled) {
            File libDir = new File(FileUtil.getExternalStorageDir(), ".sketchware/libs/local_libs/" + libName);
            if (!libDir.exists() || !libDir.isDirectory()) {
                return errorResult(scId, "manage_local_library", "Local library not found in .sketchware/libs/local_libs/: " + libName);
            }
            HashMap<String, Object> item = new HashMap<>();
            item.put("name", libName);
            File dex = new File(libDir, "classes.dex");
            if (dex.exists()) item.put("dexPath", dex.getAbsolutePath());
            File jar = new File(libDir, "classes.jar");
            if (jar.exists()) item.put("jarPath", jar.getAbsolutePath());
            File res = new File(libDir, "res");
            if (res.exists()) item.put("resPath", res.getAbsolutePath());
            File assets = new File(libDir, "assets");
            if (assets.exists()) item.put("assetsPath", assets.getAbsolutePath());
            File pg = new File(libDir, "proguard.txt");
            if (pg.exists()) item.put("pgRulesPath", pg.getAbsolutePath());
            File config = new File(libDir, "config");
            if (config.exists()) item.put("packageName", FileUtil.readFile(config.getAbsolutePath()).trim());
            list.add(item);
        }

        FileUtil.writeFile(configPath, GSON.toJson(list));
        String summary = (enabled ? "Enabled" : "Disabled") + " local library: " + libName;
        McpActionLog.Entry entry = McpActionLog.record(scId, "manage_local_library", summary, snaps, true, null);
        return toolTextResult(GSON.toJson(mapOf("success", true, "action_id", entry.id, "library_name", libName, "enabled", enabled)), false);
    }

    // ------------------------------------------------------------------
    // Code Shrinking / Res Minify / StringFog
    // ------------------------------------------------------------------
    private static JsonObject getShrinkerConfig(String scId) {
        ProguardHandler pg = new ProguardHandler(scId);
        StringfogHandler sf = new StringfogHandler(scId);
        Map<String, Object> res = new HashMap<>();
        res.put("enabled", pg.isShrinkingEnabled());
        res.put("r8", pg.isR8Enabled());
        res.put("shrink", pg.isShrinkEnabled());
        res.put("obfuscate", pg.isObfuscateEnabled());
        res.put("optimize", pg.isOptimizeEnabled());
        res.put("res_minify", pg.isResMinifyEnabled());
        res.put("stringfog", sf.isStringfogEnabled());
        res.put("debug", pg.isDebugModeEnabled());
        res.put("proguard_rules", FileUtil.readFile(pg.getCustomProguardRules()));
        McpActionLog.record(scId, "get_shrinker_config", "Read code shrinking & Res Minify config", null, true, null);
        return toolTextResult(GSON.toJson(res), false);
    }

    private static JsonObject updateShrinkerConfig(String scId, JsonObject args) {
        ProguardHandler pg = new ProguardHandler(scId);
        StringfogHandler sf = new StringfogHandler(scId);
        String pgCfgPath = FileUtil.getExternalStorageDir() + "/.sketchware/data/" + scId + "/proguard";
        String sfCfgPath = FileUtil.getExternalStorageDir() + "/.sketchware/data/" + scId + "/stringfog";
        List<McpActionLog.FileSnapshot> snaps = Arrays.asList(
                McpActionLog.captureSnapshot(pgCfgPath),
                McpActionLog.captureSnapshot(sfCfgPath),
                McpActionLog.captureSnapshot(pg.getCustomProguardRules())
        );

        if (args.has("enabled")) pg.setProguardEnabled(args.get("enabled").getAsBoolean());
        if (args.has("r8")) pg.setR8Enabled(args.get("r8").getAsBoolean());
        if (args.has("shrink")) pg.setShrinkEnabled(args.get("shrink").getAsBoolean());
        if (args.has("obfuscate")) pg.setObfuscateEnabled(args.get("obfuscate").getAsBoolean());
        if (args.has("optimize")) pg.setOptimizeEnabled(args.get("optimize").getAsBoolean());
        if (args.has("res_minify")) pg.setResMinifyEnabled(args.get("res_minify").getAsBoolean());
        if (args.has("stringfog")) sf.setStringfogEnabled(args.get("stringfog").getAsBoolean());
        if (args.has("debug")) pg.setDebugModeEnabled(args.get("debug").getAsBoolean());
        if (args.has("proguard_rules")) FileUtil.writeFile(pg.getCustomProguardRules(), args.get("proguard_rules").getAsString());

        McpActionLog.Entry entry = McpActionLog.record(scId, "update_shrinker_config", "Updated code shrinker config", snaps, true, null);
        return toolTextResult(GSON.toJson(mapOf("success", true, "action_id", entry.id)), false);
    }

    // ------------------------------------------------------------------
    // Full Native Build Pipeline (Compile + Return Exact Error Logs!)
    // ------------------------------------------------------------------
    private static JsonObject buildProject(String scId) {
        synchronized (BUILD_LOCK) {
            List<String> stages = new ArrayList<>();
            final String[] currentStage = {"Initializing"};
            BuildProgressReceiver receiver = (progress, step) -> {
                currentStage[0] = progress;
                stages.add("[" + step + "] " + progress);
            };

            long startMs = System.currentTimeMillis();
            try {
                Context ctx = SketchApplication.getContext();
                yq q = new yq(ctx, scId);
                q.c(ctx);

                receiver.onProgress("Preparing resources & generating source", 2);
                kC kC = jC.d(scId);
                kC.b(q.resDirectoryPath + File.separator + "drawable-xhdpi");
                kC.c(q.resDirectoryPath + File.separator + "raw");
                kC.a(q.assetsPath + File.separator + "fonts");

                ProjectBuilder builder = new ProjectBuilder(receiver, ctx, q);
                var fileManager = jC.b(scId);
                var dataManager = jC.a(scId);
                var libraryManager = jC.c(scId);

                q.a(libraryManager, fileManager, dataManager);
                builder.buildBuiltInLibraryInformation();
                q.b(fileManager, dataManager, libraryManager, builder.getBuiltInLibraryManager());
                q.f();
                q.e();

                builder.maybeExtractAapt2();

                receiver.onProgress("Extracting built-in libraries", 3);
                BuiltInLibraries.extractCompileAssets(receiver);

                receiver.onProgress("Compiling & linking resources with AAPT2", 8);
                builder.compileResources();

                receiver.onProgress("Generating ViewBinding", 11);
                builder.generateViewBinding();

                KotlinCompilerBridge.compileKotlinCodeIfPossible(receiver, builder);

                receiver.onProgress("Compiling Java code", 13);
                builder.compileJavaCode();

                new StringfogHandler(scId).start(receiver, builder);
                new ProguardHandler(scId).start(receiver, builder);

                receiver.onProgress(builder.getDxRunningText(), 17);
                builder.createDexFilesFromClasses();

                receiver.onProgress("Merging DEX files", 18);
                builder.getDexFilesReady();

                receiver.onProgress("Building APK", 19);
                builder.buildApk();

                receiver.onProgress("Signing APK", 20);
                builder.signDebugApk();

                long elapsedMs = System.currentTimeMillis() - startMs;
                File apk = new File(q.finalToInstallApkPath);
                McpActionLog.record(scId, "build_project", "Build succeeded (" + (elapsedMs / 1000.0) + "s)", null, true, null);
                return toolTextResult(GSON.toJson(mapOf(
                        "success", true,
                        "apk_path", q.finalToInstallApkPath,
                        "apk_size_bytes", apk.exists() ? apk.length() : 0,
                        "duration_ms", elapsedMs,
                        "stages", stages
                )), false);
            } catch (Throwable t) {
                long elapsedMs = System.currentTimeMillis() - startMs;
                StringWriter sw = new StringWriter();
                t.printStackTrace(new PrintWriter(sw));
                String errorMsg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                McpActionLog.record(scId, "build_project", "Build failed at: " + currentStage[0], null, false, errorMsg);
                return toolTextResult(GSON.toJson(mapOf(
                        "success", false,
                        "failed_stage", currentStage[0],
                        "error", errorMsg,
                        "stacktrace", sw.toString(),
                        "duration_ms", elapsedMs,
                        "stages", stages
                )), true);
            }
        }
    }

    // ------------------------------------------------------------------
    // Action Log & Undo
    // ------------------------------------------------------------------
    private static JsonObject getActionLog(String scId) {
        List<McpActionLog.Entry> entries = McpActionLog.getEntries(scId);
        JsonArray arr = new JsonArray();
        for (McpActionLog.Entry e : entries) {
            JsonObject o = new JsonObject();
            o.addProperty("id", e.id);
            o.addProperty("timestamp", e.timestamp);
            o.addProperty("tool", e.tool);
            o.addProperty("summary", e.summary);
            o.addProperty("success", e.success);
            o.addProperty("undone", e.undone);
            o.addProperty("can_undo", e.canUndo());
            if (e.error != null) o.addProperty("error", e.error);
            arr.add(o);
        }
        return toolTextResult(GSON.toJson(arr), false);
    }

    private static JsonObject undoAction(String scId, JsonObject args) {
        String actionId = getStringArg(args, "action_id", "");
        String err = McpActionLog.undo(scId, actionId.isEmpty() ? null : actionId);
        if (err != null) {
            return toolTextResult(GSON.toJson(mapOf("success", false, "error", err)), true);
        }
        return toolTextResult(GSON.toJson(mapOf("success", true, "undone_action_id", actionId.isEmpty() ? "latest" : actionId)), false);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------
    private static List<String> listRelativeFiles(File root) {
        List<String> out = new ArrayList<>();
        if (root == null || !root.exists()) return out;
        collectFiles(root, root, out);
        Collections.sort(out);
        return out;
    }

    private static void collectFiles(File root, File current, List<String> out) {
        File[] list = current.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) {
                collectFiles(root, f, out);
            } else {
                String rel = f.getAbsolutePath().substring(root.getAbsolutePath().length());
                if (rel.startsWith(File.separator)) rel = rel.substring(1);
                out.add(rel);
            }
        }
    }

    private static String getStringArg(JsonObject args, String key, String def) {
        return (args != null && args.has(key) && !args.get(key).isJsonNull())
                ? args.get(key).getAsString()
                : def;
    }

    private static JsonObject errorResult(String scId, String tool, String msg) {
        McpActionLog.record(scId, tool, "Error: " + msg, null, false, msg);
        return toolTextResult(GSON.toJson(mapOf("success", false, "error", msg)), true);
    }

    private static JsonObject toolTextResult(String text, boolean isError) {
        JsonObject contentItem = new JsonObject();
        contentItem.addProperty("type", "text");
        contentItem.addProperty("text", text != null ? text : "");
        JsonArray content = new JsonArray();
        content.add(contentItem);

        JsonObject result = new JsonObject();
        result.add("content", content);
        if (isError) result.addProperty("isError", true);
        return result;
    }

    private static JsonObject toolDef(String name, String description, JsonObject properties, String... required) {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", properties);
        if (required != null && required.length > 0) {
            JsonArray req = new JsonArray();
            for (String r : required) req.add(r);
            schema.add("required", req);
        }
        JsonObject def = new JsonObject();
        def.addProperty("name", name);
        def.addProperty("description", description);
        def.add("inputSchema", schema);
        return def;
    }

    private static JsonObject obj() {
        return new JsonObject();
    }

    private static JsonObject props(String... kv) {
        JsonObject p = new JsonObject();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            JsonObject field = new JsonObject();
            String typeSpec = kv[i + 1];
            if (typeSpec.startsWith("array")) {
                field.addProperty("type", "array");
                field.addProperty("description", typeSpec);
            } else if (typeSpec.startsWith("boolean")) {
                field.addProperty("type", "boolean");
            } else {
                field.addProperty("type", "string");
                if (!typeSpec.equals("string")) field.addProperty("description", typeSpec);
            }
            p.add(kv[i], field);
        }
        return p;
    }

    private static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }
}
