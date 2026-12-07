package mod.hey.studios.compiler.kotlin;

import java.io.File;

import a.a.a.ProjectBuilder;
import a.a.a.yq;
import mod.jbk.build.BuildProgressReceiver;
import mod.hey.studios.project.ProjectSettings;
import mod.jbk.build.BuiltInLibraries;
import pro.sketchware.util.library.BuiltInLibraryManager;
import pro.sketchware.utility.FileUtil;

public class KotlinCompilerBridge {
    public static void compileKotlinCodeIfPossible(BuildProgressReceiver receiver, ProjectBuilder builder) throws Throwable {
        if (KotlinCompilerUtil.areAnyKtFilesPresent(builder)) {
            receiver.onProgress("Kotlin is compiling...", 12);
            new KotlinCompiler(builder).compile();
        }
    }

    public static void maybeAddKotlinBuiltInLibraryDependenciesIfPossible(ProjectBuilder builder, BuiltInLibraryManager builtInLibraryManager) {
        boolean composeEnabled = ProjectSettings.SETTING_GENERIC_VALUE_TRUE.equals(
                builder.settings.getValue(ProjectSettings.SETTING_ENABLE_COMPOSE, ProjectSettings.SETTING_GENERIC_VALUE_FALSE)
        );
        if (KotlinCompilerUtil.areAnyKtFilesPresent(builder) || composeEnabled) {
            builtInLibraryManager.addLibrary(BuiltInLibraries.JETBRAINS_KOTLIN_STDLIB);
        }
        if (composeEnabled) {
            // Link all required runtime libraries that are ALREADY built into Sketchware Pro's libs.zip / dexs.zip
            builtInLibraryManager.addLibrary(BuiltInLibraries.ANDROIDX_ACTIVITY);
            builtInLibraryManager.addLibrary(BuiltInLibraries.ANDROIDX_CUSTOMVIEW_POOLINGCONTAINER);
            builtInLibraryManager.addLibrary(BuiltInLibraries.ANDROIDX_EMOJI2);
            builtInLibraryManager.addLibrary(BuiltInLibraries.ANDROIDX_STARTUP_RUNTIME);
            builtInLibraryManager.addLibrary(BuiltInLibraries.ANDROIDX_GRAPHICS_SHAPES_ANDROID);
            builtInLibraryManager.addLibrary(BuiltInLibraries.JETBRAINS_KOTLINX_COROUTINES_ANDROID);
            builtInLibraryManager.addLibrary(BuiltInLibraries.ANDROIDX_LIFECYCLE_PROCESS);
            builtInLibraryManager.addLibrary(BuiltInLibraries.ANDROIDX_CORE_RUNTIME);
            for (String composeLib : BuiltInLibraries.getExtractedComposeLibraryNames()) {
                builtInLibraryManager.addLibrary(composeLib);
            }
        }
    }

    public static void maybeAddKotlinFilesToClasspath(StringBuilder classpath, yq workspace) {
        if (FileUtil.isExistFile(workspace.compiledClassesPath)) {
            classpath.append(workspace.compiledClassesPath);
            classpath.append(":");
        }
    }

    public static String getKotlinHome(yq workspace) {
        return workspace.binDirectoryPath + File.separator + "kotlin_home";
    }
}
