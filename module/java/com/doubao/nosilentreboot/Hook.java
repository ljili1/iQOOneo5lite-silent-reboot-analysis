package com.doubao.nosilentreboot;

import android.os.Binder;
import android.os.Process;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.util.Locale;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * 挂在 PowerManagerService$BinderService.reboot(...) 上：
 *   静默重启（reason 含 silent）-> 默认直接拦截，不重启
 *   其他重启请求                -> 默认转为软重启
 */
public class Hook implements IXposedHookLoadPackage {

    private static final String TAG = "NoSilentReboot";
    private static final String TARGET = "com.android.server.power.PowerManagerService$BinderService";
    private static final String STATE_FILE = "/data/system/nosrb-state";

    @Override
    public void handleLoadPackage(LoadPackageParam lpparam) {
        if (!"android".equals(lpparam.packageName)) return;
        try {
            Class<?> clazz = XposedHelpers.findClass(TARGET, lpparam.classLoader);
            XposedBridge.hookAllMethods(clazz, "reboot", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        handleReboot(param);
                    } catch (Throwable t) {
                        log("处理重启请求异常，放行：" + t);
                    }
                }
            });
            Config c = Config.load();
            log("已挂载 " + TARGET + ".reboot  silent=" + c.silentAction + " 其他=" + c.otherAction);
        } catch (Throwable t) {
            log("挂载失败 " + t);
        }
    }

    private static void handleReboot(XC_MethodHook.MethodHookParam param) {
        Config c = Config.load();
        if (!c.enabled) {
            if (c.verbose) log("放行：模块已停用");
            return;
        }

        String reason = findReason(param.args);
        String low = reason == null ? "" : reason.toLowerCase(Locale.ROOT);

        boolean silent = low.contains("silent");
        String action = silent ? c.silentAction : c.otherAction;

        if (hits(low, c.allowKeywords)) {
            log("放行(白名单) reason=\"" + reason + "\"");
            return;
        }

        if ("pass".equals(action)) {
            if (c.verbose) log("放行(配置为不拦截) reason=\"" + reason + "\"");
            return;
        }

        if ("drop".equals(action)) {
            param.setResult(null);
            log((silent ? "已拦截静默重启，不重启 reason=\"" : "已丢弃 reason=\"")
                    + reason + "\" " + caller());
            return;
        }

        String veto = breakerVeto(c);
        if (veto != null) {
            log("熔断，放行真重启 reason=\"" + reason + "\"（" + veto + "）");
            return;
        }

        param.setResult(null);
        log("已拦截并转为软重启" + (silent ? "（静默）" : "") + " reason=\"" + reason + "\" " + caller());
        softRebootLater(c);
    }

    /** 熔断：10 分钟内连续软重启达到上限就放行真重启，避免框架起不来陷死循环 */
    private static String breakerVeto(Config c) {
        long now = SystemClock.elapsedRealtime();
        if (c.breakerEnabled) {
            long[] st = readState(now, c.windowMin * 60000L);
            if (st[0] >= c.maxInWindow) {
                return c.windowMin + " 分钟内已连续软重启 " + st[0] + " 次（上限 " + c.maxInWindow + "）";
            }
        }
        return null;
    }

    /**
     * 延迟 1.2s 自杀：先让 Binder 调用正常返回，再让 system_server 退场，
     * zygote/init 会自动把框架拉起来 —— 这就是软重启，不需要 root。
     */
    private static void softRebootLater(final Config c) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    long now = SystemClock.elapsedRealtime();
                    long[] st = readState(now, c.windowMin * 60000L);
                    writeState(st[0] + 1, now);
                    Thread.sleep(1200);
                } catch (Throwable ignored) {
                }
                try {
                    log("执行软重启：system_server 退场");
                } catch (Throwable ignored) {
                }
                Process.killProcess(Process.myPid());
            }
        }, "nosrb-soft-reboot");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 返回 {连续次数, 上次软重启时刻(以 uptime 计)}。
     * uptime 变小 = 中间真重启过；距上次软重启超过窗口 = 连续性已断。两种情况计数归零。
     */
    private static long[] readState(long now, long windowMs) {
        long cnt = 0, since = now;
        BufferedReader r = null;
        try {
            File f = new File(STATE_FILE);
            if (f.exists()) {
                r = new BufferedReader(new FileReader(f));
                String line = r.readLine();
                if (line != null) {
                    String[] p = line.trim().split("\\s+");
                    if (p.length >= 2) {
                        cnt = Long.parseLong(p[0]);
                        since = Long.parseLong(p[1]);
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (r != null) try {
                r.close();
            } catch (Throwable ignored) {
            }
        }
        if (now < since || now - since > windowMs) { // 真重启过，或连续性已断
            cnt = 0;
            since = now;
        }
        return new long[]{cnt, since};
    }

    private static void writeState(long cnt, long lastTs) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(STATE_FILE, false);
            out.write((cnt + " " + lastTs + "\n").getBytes("UTF-8"));
            out.flush();
        } catch (Throwable ignored) {
        } finally {
            if (out != null) try {
                out.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean hits(String reasonLower, String keywords) {
        if (keywords == null || keywords.trim().isEmpty()) return false;
        for (String k : keywords.split(",")) {
            String kw = k.trim().toLowerCase(Locale.ROOT);
            if (!kw.isEmpty() && reasonLower.contains(kw)) return true;
        }
        return false;
    }

    /** 取参数里最后一个 String，即 reason（兼容 reboot(String) 与 reboot(boolean, String, boolean)） */
    private static String findReason(Object[] args) {
        if (args == null) return null;
        for (int i = args.length - 1; i >= 0; i--) {
            if (args[i] instanceof String) return (String) args[i];
        }
        return null;
    }

    private static String caller() {
        try {
            int uid = Binder.getCallingUid();
            return "callerUid=" + uid + "(" + uidName(uid) + ")";
        } catch (Throwable t) {
            return "callerUid=?";
        }
    }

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

    private static void log(String msg) {
        XposedBridge.log(TAG + ": " + msg);
    }
}
