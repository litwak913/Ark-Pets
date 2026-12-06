/** Copyright (c) 2022-2026, Harry Huang, Half Nothing
 * At GPL-3.0 License
 */
package cn.harryh.arkpets.concurrent;

import cn.harryh.arkpets.Const;
import cn.harryh.arkpets.utils.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


/** Resolves the native bootstrapper (apbs2) that starts the ArkPets instances on macOS and Windows.
 * <p>
 * The bootstrapper is injected by the Gradle task {@code injectBootstrapper}, into the macOS app
 * bundle as {@code Contents/MacOS/ArkPets} and into the app-image packed by the Windows installer
 * as {@code ArkPets.exe}. The task also renders the {@code launch.toml} of the app dir, which is
 * {@code <bundle>/Contents} on macOS and the install dir on Windows. The bootstrapper reads that
 * config to build the classpath and creates the JVM in-process, so it takes neither a classpath
 * nor a main class from the command line, and it appends the process arguments to the configured
 * ones before calling the main class.
 *
 * @see ProcessPool
 */
public final class BootstrapperResolver {
    /** The environment variable that marks a bootstrapper process as an instance spawned by the launcher. */
    public static final String childEnvName = "ARKPETS_BOOTSTRAPPER_CHILD";

    private static final String mainClassName = "cn.harryh.arkpets.BootstrapLauncher";
    private static final String launchConfigName = "launch.toml";
    private static final String libsDirName = "app";
    private static final String macOSDirName = "MacOS";
    private static final String macBootstrapperName = "ArkPets";
    private static final String windowsBootstrapperName = "ArkPets.exe";
    /** The max number of levels searched upwards for the app dir, which is 3 on macOS:
     * {@code <app dir>/runtime/Contents/Home}. */
    private static final int maxAppDirDepth = 3;
    private static final Pattern versionPattern = Pattern.compile("^\\s*ver\\s*=\\s*\"([^\"]*)\"", Pattern.MULTILINE);

    private BootstrapperResolver() {
    }

    /** Resolves the command that starts the given main class through the bootstrapper.
     * @param clazz The main class to be started.
     * @param jvmArgs The extra JVM options, which the bootstrapper is unable to accept.
     * @param args The arguments to be passed to the main class.
     * @return The command, or an empty {@link Optional} if the bootstrapper is unavailable.
     */
    public static Optional<List<String>> resolveCommand(Class<?> clazz, List<String> jvmArgs, List<String> args) {
        if (!Const.isMac && !Const.isWindows)
            return Optional.empty();
        if (clazz == null || !mainClassName.equals(clazz.getName())) {
            Logger.debug("Launcher", "The bootstrapper is not used, since the main class is not " + mainClassName);
            return Optional.empty();
        }
        if (jvmArgs != null && !jvmArgs.isEmpty()) {
            Logger.warn("Launcher", "The bootstrapper is not used, since it cannot accept the extra JVM options " + jvmArgs);
            return Optional.empty();
        }
        Optional<String> selfCommand = ProcessHandle.current().info().command();
        Optional<File> appDir = resolveAppDir(selfCommand, System.getProperty("java.home"));
        if (appDir.isEmpty()) {
            Logger.debug("Launcher", "The bootstrapper is not used, since the app dir cannot be resolved");
            return Optional.empty();
        }
        File bootstrapper = resolveBootstrapper(appDir.get());
        if (!validate(appDir.get(), bootstrapper, Const.appVersion.toString()))
            return Optional.empty();
        List<String> command = new ArrayList<>();
        command.add(bootstrapper.getAbsolutePath());
        if (args != null)
            command.addAll(args);
        return Optional.of(command);
    }

    /** Resolves the app dir, which is the dir containing {@code launch.toml}.
     * <p>
     * The executable of the current process is preferred, since the launcher itself is started by the
     * bootstrapper in a bundled distribution. Otherwise, the app dir is derived from the home of the
     * bundled JVM, which is {@code <app dir>/runtime} on Windows and {@code <app dir>/runtime/Contents/Home}
     * on macOS.
     * @param selfCommand The executable of the current process, if available.
     * @param javaHome The value of the system property {@code java.home}.
     * @return The app dir, or an empty {@link Optional} if it cannot be resolved.
     */
    static Optional<File> resolveAppDir(Optional<String> selfCommand, String javaHome) {
        if (selfCommand != null && selfCommand.isPresent() && !selfCommand.get().isEmpty()) {
            // <app dir>[/Contents/MacOS]/ArkPets[.exe]
            File dir = new File(selfCommand.get()).getParentFile();
            Optional<File> appDir = findAppDir(dir, maxAppDirDepth - 1);
            if (appDir.isPresent())
                return appDir;
        }
        if (javaHome != null && !javaHome.isEmpty())
            return findAppDir(new File(javaHome), maxAppDirDepth);
        return Optional.empty();
    }

    /** Searches the given dir and its parents for the one containing {@code launch.toml}.
     * @param dir The dir to start from, may be {@code null}.
     * @param maxDepth The max number of parent levels to search.
     * @return The app dir, or an empty {@link Optional} if it is not found within the given depth.
     */
    private static Optional<File> findAppDir(File dir, int maxDepth) {
        File current = dir;
        for (int depth = 0; current != null && depth <= maxDepth; depth++) {
            if (new File(current, launchConfigName).isFile())
                return Optional.of(current);
            current = current.getParentFile();
        }
        return Optional.empty();
    }

    /** Resolves the bootstrapper executable inside the given app dir.
     * @param appDir The app dir.
     * @return The bootstrapper executable, which may not exist.
     */
    static File resolveBootstrapper(File appDir) {
        if (Const.isWindows)
            return new File(appDir, windowsBootstrapperName);
        return new File(new File(appDir, macOSDirName), macBootstrapperName);
    }

    /** Checks whether the given bootstrapper is ready to start an instance of the expected version.
     * @param appDir The app dir.
     * @param bootstrapper The bootstrapper executable.
     * @param expectedVersion The version of the running app.
     * @return {@code true} if the bootstrapper is usable.
     */
    static boolean validate(File appDir, File bootstrapper, String expectedVersion) {
        if (bootstrapper == null || !bootstrapper.isFile() || !bootstrapper.canExecute()) {
            Logger.debug("Launcher", "The bootstrapper is not used, since " + bootstrapper + " is not an executable file");
            return false;
        }
        File launchConfig = new File(appDir, launchConfigName);
        if (!launchConfig.isFile()) {
            Logger.debug("Launcher", "The bootstrapper is not used, since " + launchConfig + " does not exist");
            return false;
        }
        Optional<String> version = readLaunchVersion(launchConfig);
        if (version.isEmpty()) {
            Logger.debug("Launcher", "The bootstrapper is not used, since the version cannot be read from " + launchConfig);
            return false;
        }
        if (!expectedVersion.equals(version.get())) {
            Logger.warn("Launcher", "The bootstrapper is not used, since " + launchConfig + " declares version "
                    + version.get() + " instead of " + expectedVersion);
            return false;
        }
        File mainJar = new File(new File(appDir, libsDirName), "desktop-" + version.get() + ".jar");
        if (!mainJar.isFile()) {
            Logger.debug("Launcher", "The bootstrapper is not used, since " + mainJar + " does not exist");
            return false;
        }
        return true;
    }

    /** Reads the ArkPets version declared by the given launch config.
     * @param launchConfig The {@code launch.toml} file of the app dir.
     * @return The declared version, or an empty {@link Optional} if it cannot be read.
     */
    static Optional<String> readLaunchVersion(File launchConfig) {
        try {
            String content = Files.readString(launchConfig.toPath(), StandardCharsets.UTF_8);
            Matcher matcher = versionPattern.matcher(content);
            if (matcher.find())
                return Optional.of(matcher.group(1));
        } catch (IOException e) {
            Logger.debug("Launcher", "Failed to read " + launchConfig + ": " + e.getMessage());
        }
        return Optional.empty();
    }
}
