package pro.sketchware.util.library;

import java.io.File;

import mod.jbk.build.BuiltInLibraries;
import mod.jbk.build.BuiltInLibraries.BuiltInLibrary;
import pro.sketchware.utility.FileUtil;

public class BuiltInLibraryUtils {

    /**
     * Returns the known dependencies for a given built-in library.
     * For dynamically extracted built-in libraries (e.g. Jetpack Compose from compose.zip),
     * returns an empty array instead of throwing.
     */
    public static String[] getKnownDependencies(String libraryName) {
        for (BuiltInLibrary library : BuiltInLibraries.KNOWN_BUILT_IN_LIBRARIES) {
            if (library.getName().equals(libraryName)) {
                return library.getDependencyNames().toArray(new String[0]);
            }
        }
        return new String[0];
    }

    /**
     * Returns the package name of a given built-in library, falling back to its extracted
     * {@code config} file or empty string for dynamic built-in libraries.
     */
    public static String getPackageName(String libraryName) {
        for (BuiltInLibrary library : BuiltInLibraries.KNOWN_BUILT_IN_LIBRARIES) {
            if (library.getName().equals(libraryName)) {
                return library.getPackageName().orElse("");
            }
        }
        File cfg = new File(BuiltInLibraries.getLibraryPath(libraryName), "config");
        if (cfg.exists()) {
            return FileUtil.readFile(cfg.getAbsolutePath()).trim();
        }
        return "";
    }

    /**
     * Returns whether a given built-in library has resources that need to be mapped to an R.java file.
     * Falls back to checking the extracted {@code res/} directory for dynamic built-in libraries.
     */
    public static boolean hasResources(String libraryName) {
        for (BuiltInLibrary library : BuiltInLibraries.KNOWN_BUILT_IN_LIBRARIES) {
            if (library.getName().equals(libraryName)) {
                return library.hasResources();
            }
        }
        File resDir = new File(BuiltInLibraries.getLibraryPath(libraryName), "res");
        String[] list = resDir.isDirectory() ? resDir.list() : null;
        return list != null && list.length > 0;
    }
}
