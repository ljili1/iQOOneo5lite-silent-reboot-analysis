package com.doubao.nosilentreboot;

import android.os.Binder;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * 只在 system_server 里生效。
 * 拦截 PowerManagerService$BinderService.reboot(...)：
 * 当 reboot 的 reason 里包含 "silent" 时，直接吞掉这次调用（不重启），
 * 其他任何重启原因一律放行。
 *
 * 厂商夜间静默重启调用链：
 *   com.vivo.sps:rms (uid 1000) -> PowerManagerService.reboot("silent")
 * 所以这里既不依赖包名，也不动系统文件，换包名也照样拦。
 */
public class Hook implements IXposedHookLoadPackage {

    private static final String TAG = "NoSilentReboot";
    private static final String TARGET = "com.android.server.power.PowerManagerService$BinderService";

    @Override
    public void handleLoadPackage(LoadPackageParam lpparam) {
        if (!"android".equals(lpparam.packageName)) return;

        try {
            Class<?> clazz = XposedHelpers.findClass(TARGET, lpparam.classLoader);
            XposedBridge.hookAllMethods(clazz, "reboot", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    String reason = findReason(param.args);
                    if (reason == null) return;
                    if (!reason.toLowerCase().contains("silent")) return;

                    int uid = -1;
                    try {
                        uid = Binder.getCallingUid();
                    } catch (Throwable ignored) {
                    }

                    XposedBridge.log(TAG + ": 已拦截 reboot  reason=\"" + reason + "\""
                            + "  callerUid=" + uid + "(" + uidName(uid) + ")"
                            + "  method=" + (param.method == null ? "?" : param.method.getName()));
                    param.setResult(null);
                }
            });
            XposedBridge.log(TAG + ": 已挂载 " + TARGET + ".reboot，reason 含 silent 的重启将被拦截");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": 挂载失败 " + t);
        }
    }

    /** 取参数里最后一个 String，即 reason（兼容 reboot(String) 和 reboot(boolean,String,boolean)） */
    private static String findReason(Object[] args) {
        if (args == null) return null;
        for (int i = args.length - 1; i >= 0; i--) {
            if (args[i] instanceof String) return (String) args[i];
        }
        return null;
    }

    /** uid -> 名字，仅用于日志 */
    private static String uidName(int uid) {
        try {
            Class<?> appGlobals = Class.forName("android.app.AppGlobals");
            Object ipm = XposedHelpers.callStaticMethod(appGlobals, "getPackageManager");
            Object name = XposedHelpers.callMethod(ipm, "getNameForUid", uid);
            return name == null ? "unknown" : name.toString();
        } catch (Throwable t) {
            return "unknown";
        }
    }
}
