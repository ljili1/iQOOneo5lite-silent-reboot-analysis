package com.doubao.nosilentreboot;

import de.robv.android.xposed.XSharedPreferences;

/**
 * 配置项定义 + 读取。
 * system_server 里通过 XSharedPreferences 读模块自己的 settings，
 * 配置页写入的是同一个 prefs 文件，所以保存后立即生效，不需要重启。
 *
 * 两条独立规则：
 *   静默重启（reason 含 silent） -> 默认「拦截」，什么都不重启
 *   其他重启请求                -> 默认「转为软重启」
 */
public final class Config {

    public static final String PKG = "com.doubao.nosilentreboot";
    public static final String PREFS = "settings";

    /* ---- key ---- */
    public static final String K_ENABLED = "enabled";
    public static final String K_SILENT_ACTION = "silent_action";  // drop | soft | pass
    public static final String K_OTHER_ACTION = "other_action";    // drop | soft | pass
    public static final String K_ALLOW = "allow_keywords";
    public static final String K_BREAKER = "breaker_enabled";
    public static final String K_WINDOW = "breaker_window_min";
    public static final String K_MAX = "breaker_max";
    public static final String K_VERBOSE = "verbose";

    /* ---- 旧版 key，仅用于迁移 ---- */
    private static final String K_OLD_SCOPE = "scope";
    private static final String K_OLD_ACTION = "action";

    /* ---- 默认值 ---- */
    public static final boolean DEF_ENABLED = true;
    public static final String DEF_SILENT_ACTION = "drop";
    public static final String DEF_OTHER_ACTION = "soft";
    public static final String DEF_ALLOW = "ota,slot,recovery,bootloader,fastboot,update";
    public static final boolean DEF_BREAKER = true;
    public static final String DEF_WINDOW = "10";
    public static final String DEF_MAX = "3";
    public static final boolean DEF_VERBOSE = true;

    /* ---- 运行时字段 ---- */
    public boolean enabled = DEF_ENABLED;
    public String silentAction = DEF_SILENT_ACTION;
    public String otherAction = DEF_OTHER_ACTION;
    public String allowKeywords = DEF_ALLOW;
    public boolean breakerEnabled = DEF_BREAKER;
    public int windowMin = 10;
    public int maxInWindow = 3;
    public boolean verbose = DEF_VERBOSE;

    private Config() {
    }

    /** 在 system_server 内读取；任何异常都退回默认值，绝不因为配置问题挡住重启流程。 */
    public static Config load() {
        Config c = new Config();
        try {
            XSharedPreferences p = new XSharedPreferences(PKG, PREFS);
            p.reload();

            String silent = p.getString(K_SILENT_ACTION, null);
            String other = p.getString(K_OTHER_ACTION, null);

            if (silent == null && other == null) {
                // 老版本（scope + action）迁移
                String oldAction = p.getString(K_OLD_ACTION, null);
                if (oldAction == null) return c;   // 从未配置，用默认值
                boolean all = "all".equals(p.getString(K_OLD_SCOPE, "silent"));
                c.silentAction = oldAction;
                c.otherAction = all ? oldAction : "pass";
            } else {
                c.silentAction = silent == null ? DEF_SILENT_ACTION : silent;
                c.otherAction = other == null ? DEF_OTHER_ACTION : other;
            }

            c.enabled = p.getBoolean(K_ENABLED, DEF_ENABLED);
            c.allowKeywords = p.getString(K_ALLOW, DEF_ALLOW);
            c.breakerEnabled = p.getBoolean(K_BREAKER, DEF_BREAKER);
            c.windowMin = clamp(intOr(p.getString(K_WINDOW, DEF_WINDOW), 10), 1, 1440);
            c.maxInWindow = clamp(intOr(p.getString(K_MAX, DEF_MAX), 3), 1, 50);
            c.verbose = p.getBoolean(K_VERBOSE, DEF_VERBOSE);
        } catch (Throwable ignored) {
            return new Config();
        }
        return c;
    }

    public static int intOr(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    public static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
