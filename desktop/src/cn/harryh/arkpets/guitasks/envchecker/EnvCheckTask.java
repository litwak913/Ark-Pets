package cn.harryh.arkpets.guitasks.envchecker;

import cn.harryh.arkpets.Const;

import java.util.ArrayList;
import java.util.List;


public abstract class EnvCheckTask {
    public abstract String getFailureReason();

    public abstract String getFailureDetail();

    public abstract boolean tryFix();

    public abstract boolean canFix();

    public boolean needConfirmFix() {
        return false;
    }

    public String getFixReason() {
        return "";
    }

    public String getFixDetail() {
        return "";
    }

    public abstract boolean run();

    @Override
    public String toString() {
        String name = getClass().getSimpleName();
        return name.isEmpty() ? getClass().getSuperclass().getSimpleName() : name;
    }

    /** Gets the environment check tasks applicable to the current platform.
     * Note that the returned tasks may perform blocking RPC (e.g., DBus) both
     * in their constructors and in {@code run()}, therefore they should be
     * instantiated and executed outside the JavaFX Application Thread.
     * @return A list of the available check tasks, possibly empty.
     * @since ArkPets 3.15
     */
    public static List<EnvCheckTask> getAvailableTasks() {
        ArrayList<EnvCheckTask> list = new ArrayList<>();
        if (Const.isWindows) {
            // TODO
        }
        if (Const.isLinux) {
            String desktop = System.getenv("XDG_CURRENT_DESKTOP");
            String type = System.getenv("XDG_SESSION_TYPE");
            if (desktop != null && type != null) {
                if (type.equals("wayland") && desktop.equals("GNOME")) {
                    list.add(new GNOMEPluginCheckTask());
                } else if (type.equals("wayland") && desktop.equals("KDE")) {
                    list.add(new KWinPluginCheckTask());
                } else {
                    list.add(new X11CompositorCheckTask());
                }
            }
        }
        if (Const.isMac) {
            list.add(new AccessibilityCheckTask());
        }
        return list;
    }
}
