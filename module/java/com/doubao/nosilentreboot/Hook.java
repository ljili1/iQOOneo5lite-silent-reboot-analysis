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
 * 只在 system_server 里生效。
 * 挂在 PowerManagerService$BinderService.reboot(...) 上，按配置页的设置处理：
 *
 *   放行       —— 原样重启
 *   丢弃       —— 吞掉请求，什么都不做
 *   转为软重启 —— 吞掉整机重启，改为让 system_server 自己退场，
 *               由 zygote/init 拉起框架（内核不重启，uptime 不清零）
 *
 * 白名单（默认 ota/slot/recovery/bootloader/fastboot/update）永远放行，
 * 保证 OTA 能真正切 slot。
 */
public class Hook implements IXposedHookLoadPackage {

    private static final String TAG = "NoSilentReboot";
    private static final String TARGET = "com.android.server.power.PowerManagerService$BinderService";
    /** 软重启计数，写在 /data/system（system_server 有写权限，不用 root） */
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
            log("已挂载 " + TARGET + ".reboot  范围=" + (c.silentOnly ? "仅silent" : "全部")
                    + " 动作=" + c.action);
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

        // 范围：默认只管静默重启，其余不打扰
        if (c.silentOnly && !low.contains("silent")) return;

        if (hits(low, c.allowKeywords)) {
            log("放行(白名单) reason=\"" + reason + "\"");
            return;
        }

        if ("pass".equals(c.action)) {
            if (c.verbose) log("放行(配置为不拦截) reason=\"" + reason + "\"");
            return;
        }

        if ("drop".equals(c.action)) {
            param.setResult(null);
            log("已丢弃 reason=\"" + reason + "\" " + caller());
            return;
        }

        // action = soft
        String veto = breakerVeto(c);
        if (veto != null) {
            log("熔断，放行真重启 reason=\"" + reason + "\"（" + veto + "）");
            return;
        }

        param.setResult(null);
        log("已拦截并转为软重启 reason=\"" + reason + "\" " + caller());
        softRebootLater(c);
    }

    /** 熔断：命中就返回原因（放行真重启），否则 null */
    private static String breakerVeto(Config c) {
        long now = SystemClock.elapsedRealtime();

        // 真重启配额：距上次真重启（=内核启动）超过 N 天，放行一次
        if (c.quotaEnabled && now > c.quotaDays * 86400000L) {
            return "距上次真重启已超过 " + c.quotaDays + " 天";
        }

        if (c.breakerEnabled) {
            long[] st = readState(now);
            if (now - st[1] > c.windowMin * 60000L) st[0] = 0; // 窗口外，清零
            if (st[0] >= c.maxInWindow) {
                return "最近 " + c.windowMin + " 分钟内已软重启 " + st[0] + " 次，上限 " + c.maxInWindow;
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
                    long[] st = readState(now);
                    if (now - st[1] > c.windowMin * 60000L) st[0] = 0;
                    writeState(st[0] + 1, st[1]);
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

    /** 返回 {次数, 窗口起点(以 uptime 计)}；uptime 变小说明中间真重启过，计数归零 */
    private static long[] readState(long now) {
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
        if (now < since) { // 期间发生过真重启
            cnt = 0;
            since = now;
        }
        return new long[]{cnt, since};
    }

    private static void writeState(long cnt, long since) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(STATE_FILE, false);
            out.write((cnt + " " + since + "\n").getBytes("UTF-8"));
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
