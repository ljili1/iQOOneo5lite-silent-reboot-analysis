package com.doubao.nosilentreboot;

import de.robv.android.xposed.XSharedPreferences;

/**
 * 配置项定义 + 读取。
 * system_server 里通过 XSharedPreferences 读模块自己的 settings，
 * 配置页写入的是同一个 prefs 文件，所以保存后立即生效，不需要重启。
 */
public final class Config {

    public static final String PKG = "com.doubao.nosilentreboot";
    public static final String PREFS = "settings";

    /* ---- key ---- */
    public static final String K_ENABLED = "enabled";
    public static final String K_SCOPE = "scope";              // silent | all
    public static final String K_ACTION = "action";            // soft | drop | pass
    public static final String K_ALLOW = "allow_keywords";
    public static final String K_BREAKER = "breaker_enabled";
    public static final String K_WINDOW = "breaker_window_min";
    public static final String K_MAX = "breaker_max";
    public static final String K_QUOTA = "quota_enabled";
    public static final String K_QUOTA_DAYS = "quota_days";
    public static final String K_VERBOSE = "verbose";

    /* ---- 默认值 ---- */
    public static final boolean DEF_ENABLED = true;
    public static final String DEF_SCOPE = "silent";
    public static final String DEF_ACTION = "soft";
    public static final String DEF_ALLOW = "ota,slot,recovery,bootloader,fastboot,update";
    public static final boolean DEF_BREAKER = true;
    public static final String DEF_WINDOW = "30";
    public static final String DEF_MAX = "2";
    public static final boolean DEF_QUOTA = true;
    public static final String DEF_QUOTA_DAYS = "7";
    public static final boolean DEF_VERBOSE = true;

    /* ---- 运行时字段 ---- */
    public boolean enabled = DEF_ENABLED;
    public boolean silentOnly = true;
    public String action = DEF_ACTION;
    public String allowKeywords = DEF_ALLOW;
    public boolean breakerEnabled = DEF_BREAKER;
    public int windowMin = 30;
    public int maxInWindow = 2;
    public boolean quotaEnabled = DEF_QUOTA;
    public int quotaDays = 7;
    public boolean verbose = DEF_VERBOSE;

    private Config() {
    }

    /** 在 system_server 内读取；任何异常都退回默认值，绝不因为配置问题挡住重启流程。 */
    public static Config load() {
        Config c = new Config();
        try {
            XSharedPreferences p = new XSharedPreferences(PKG, PREFS);
            p.reload();
            if (p.getString(K_ACTION, null) == null) {
                return c; // 还没配置过，用默认值
            }
            c.enabled = p.getBoolean(K_ENABLED, DEF_ENABLED);
            c.silentOnly = !"all".equals(p.getString(K_SCOPE, DEF_SCOPE));
            c.action = p.getString(K_ACTION, DEF_ACTION);
            c.allowKeywords = p.getString(K_ALLOW, DEF_ALLOW);
            c.breakerEnabled = p.getBoolean(K_BREAKER, DEF_BREAKER);
            c.windowMin = clamp(intOr(p.getString(K_WINDOW, DEF_WINDOW), 30), 1, 1440);
            c.maxInWindow = clamp(intOr(p.getString(K_MAX, DEF_MAX), 2), 1, 50);
            c.quotaEnabled = p.getBoolean(K_QUOTA, DEF_QUOTA);
            c.quotaDays = clamp(intOr(p.getString(K_QUOTA_DAYS, DEF_QUOTA_DAYS), 7), 1, 365);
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
