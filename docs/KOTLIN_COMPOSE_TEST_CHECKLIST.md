# Kotlin & Jetpack Compose Test Checklist

1. **No `.kt` files**: Build a pure Java project -> verify `kotlinc` is skipped cleanly with zero overhead.
2. **Empty classpath guard**: Verify `KotlinCompiler` never passes `-cp` and skips `-classpath` when classpath is empty.
3. **Mixed Java + Kotlin interop**: Create a Kotlin class/object in Java Manager, reference it from `MainActivity.java` (and reference `MainActivity` / `R` from `.kt`), then build -> verify both compile and run.
4. **Syntax error reporting**: Introduce a Kotlin syntax error -> verify build fails with readable `file:line:col: error: ...` message; verify warnings do NOT fail the build.
5. **Incremental compilation**: Rebuild without modifying `.kt` files -> verify log shows `reusing cached classes` and skips `kotlinc`.
6. **Stale class cleanup**: Delete or rename a `.kt` file -> verify rebuild wipes `kotlin_classes_cache` and leaves no stale `.class` files.
7. **Memory isolation (`OutOfMemoryError`)**: Large project compilation runs on isolated 8MB-stack thread and surfaces clean error instead of crashing app.
8. **Jetpack Compose setup**: Enable **Enable Jetpack Compose** in Project Settings -> verify Compose compiler plugin JAR (`kotlin-compose-compiler-plugin-embeddable-<KotlinVersion>.jar`) + Compose AARs (`runtime`, `ui`, `foundation`, `material3`, `activity-compose`, `lifecycle-runtime-ktx`, `savedstate-ktx`) download, extract, dex, and auto-enable.
9. **Compose Activity template**: Create a `Compose Activity` in Java Manager, register in Manifest, and build -> verify `ComponentActivity` + `setContent { ... }` compiles and renders on device.
