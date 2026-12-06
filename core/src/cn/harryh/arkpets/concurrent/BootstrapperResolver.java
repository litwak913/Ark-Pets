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


/** Resolves the native bootstrapper (apbs2) that starts the ArkPets instances on macOS.
 * <p>
 * The bootstrapper is injected into the macOS app bundle as {@code Contents/MacOS/ArkPets} by the
 * Gradle task {@code injectBootstrapper}, which also renders {@code Contents/launch.toml}. It reads
 * that config to build the classpath and creates the JVM in-process, so it takes neither a classpath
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
    private static final String bootstrapperName = "ArkPets";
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
        if (!Const.isMac)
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
            Logger.debug("Launcher", "The bootstrapper is not used, since the app dir of the bundle cannot be resolved");
            return Optional.empty();
        }
        File bootstrapper = resolveBootstrapper(appDir.get(), selfCommand);
        if (!validate(appDir.get(), bootstrapper, Const.appVersion.toString()))
            return Optional.empty();
        List<String> command = new ArrayList<>();
        command.add(bootstrapper.getAbsolutePath());
        if (args != null)
            command.addAll(args);
        return Optional.of(command);
    }

    /** Resolves the app dir of the bundle, which is the dir containing {@code launch.toml}.
     * <p>
     * The executable of the current process is preferred, since the launcher itself is started by the
     * bootstrapper in a bundled distribution. Otherwise, the app dir is derived from the home of the
     * JVM, which is {@code <app dir>/runtime/Contents/Home} when the bundled JVM is in use.
     * @param selfCommand The executable of the current process, if available.
     * @param javaHome The value of the system property {@code java.home}.
     * @return The app dir, or an empty {@link Optional} if it cannot be resolved.
     */
    static Optional<File> resolveAppDir(Optional<String> selfCommand, String javaHome) {
        if (selfCommand != null && selfCommand.isPresent() && !selfCommand.get().isEmpty()) {
            File macOSDir = new File(selfCommand.get()).getParentFile();
            if (macOSDir != null && macOSDirName.equals(macOSDir.getName())) {
                File appDir = macOSDir.getParentFile();
                if (appDir != null && new File(appDir, launchConfigName).isFile())
                    return Optional.of(appDir);
            }
        }
        if (javaHome != null && !javaHome.isEmpty()) {
            // <app dir>/runtime/Contents/Home
            File appDir = new File(javaHome).getParentFile();               // <app dir>/runtime/Contents
            appDir = appDir == null ? null : appDir.getParentFile();        // <app dir>/runtime
            appDir = appDir == null ? null : appDir.getParentFile();        // <app dir>
            if (appDir != null && new File(appDir, launchConfigName).isFile())
                return Optional.of(appDir);
        }
        return Optional.empty();
    }

    /** Resolves the bootstrapper executable inside the given app dir.
     * @param appDir The app dir of the bundle.
     * @param selfCommand The executable of the current process, if available.
     * @return The bootstrapper executable, which may not exist.
     */
    static File resolveBootstrapper(File appDir, Optional<String> selfCommand) {
        if (selfCommand != null && selfCommand.isPresent() && !selfCommand.get().isEmpty()) {
            File self = new File(selfCommand.get());
            File parent = self.getParentFile();
            if (parent != null && macOSDirName.equals(parent.getName()) && parent.getParentFile() != null
                    && parent.getParentFile().getAbsolutePath().equals(appDir.getAbsolutePath()))
                return self;
        }
        return new File(new File(appDir, macOSDirName), bootstrapperName);
    }

    /** Checks whether the given bootstrapper is ready to start an instance of the expected version.
     * @param appDir The app dir of the bundle.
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
     * @param launchConfig The {@code launch.toml} file of the bundle.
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
