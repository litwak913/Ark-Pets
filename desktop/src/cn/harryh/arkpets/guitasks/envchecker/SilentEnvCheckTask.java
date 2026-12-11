/** Copyright (c) 2022-2026, Harry Huang
 * At GPL-3.0 License
 */
package cn.harryh.arkpets.guitasks.envchecker;

import cn.harryh.arkpets.utils.Logger;
import javafx.application.Platform;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;


/** The silent environment check task.
 * Unlike the interactive {@code CheckEnvironmentTask}, this task runs all
 * the available checks silently in the background, collects every failure
 * item (instead of aborting at the first one) and reports them together,
 * without popping up any dialog or applying any fix.
 * @since ArkPets 3.15
 */
public class SilentEnvCheckTask {
    private static final AtomicBoolean running = new AtomicBoolean(false);
    private final Consumer<List<EnvCheckTask>> onFinished;

    /** Initializes a silent environment check task.
     * @param onFinished The callback to receive the failure items, where an
     *                   empty list means that all checks passed. It will be
     *                   invoked on the JavaFX Application Thread.
     * @since ArkPets 3.15
     */
    public SilentEnvCheckTask(Consumer<List<EnvCheckTask>> onFinished) {
        this.onFinished = onFinished;
    }

    /** Gets whether a silent environment check is currently running.
     * @return True if a silent environment check is running.
     * @since ArkPets 3.15
     */
    public static boolean isRunning() {
        return running.get();
    }

    /** Starts the check in a background daemon thread.
     * Does nothing if another silent check is already running.
     * @since ArkPets 3.15
     */
    public void start() {
        if (!running.compareAndSet(false, true)) {
            Logger.warn("EnvCheck", "A silent environment check is already running, skipped");
            return;
        }
        Thread thread = new Thread(this::run, "SilentEnvCheck");
        thread.setDaemon(true);
        thread.start();
    }

    private void run() {
        try {
            List<EnvCheckTask> failures = new ArrayList<>();
            // Instantiates the tasks here (rather than on the JavaFX
            // Application Thread), since some of their constructors perform
            // blocking RPC such as DBus connection.
            for (EnvCheckTask task : EnvCheckTask.getAvailableTasks()) {
                Logger.info("EnvCheck", "Running Check " + task);
                boolean result;
                try {
                    result = task.run();
                } catch (Exception e) {
                    Logger.error("EnvCheck", "An exception occurred during checking " + task + ", details see below.", e);
                    result = false;
                }
                if (!result)
                    failures.add(task);
            }
            final List<EnvCheckTask> result = List.copyOf(failures);
            Platform.runLater(() -> {
                try {
                    onFinished.accept(result);
                } catch (Exception e) {
                    Logger.error("EnvCheck", "Failed to handle the environment check result, details see below.", e);
                }
            });
        } finally {
            running.set(false);
        }
    }
}
