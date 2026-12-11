package cn.harryh.arkpets.guitasks.envchecker;

import cn.harryh.arkpets.natives.HIServices;
import cn.harryh.arkpets.utils.Logger;


public class AccessibilityCheckTask extends EnvCheckTask{
    @Override
    public String getFailureReason() {
        return "启用辅助功能";
    }

    @Override
    public String getFailureDetail() {
        return "ArkPets 的部分功能需要启用辅助功能权限才能使用。\n请在打开的“辅助功能”窗口中找到 ArkPets，并启用辅助功能权限。";
    }

    @Override
    public boolean tryFix() {
        // Guide the user to the System Preferences pane, the permission
        // itself can only be granted manually by the user.
        try {
            Runtime.getRuntime().exec("open x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility");
        } catch (Exception e) {
            Logger.error("EnvCheck", "Failed to open System Preferences Page");
        }
        // Always returns false, as the permission cannot be granted programmatically.
        return false;
    }

    @Override
    public boolean canFix() {
        return true;
    }

    @Override
    public boolean run() {
        return HIServices.INSTANCE.AXIsProcessTrusted() != 0;
    }
}
