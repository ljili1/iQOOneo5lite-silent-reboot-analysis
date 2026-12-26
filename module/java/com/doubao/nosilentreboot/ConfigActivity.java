package com.doubao.nosilentreboot;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 配置页。所有可调的东西都在这里，写入 settings，hook 侧每处理一次重启请求都会重新读取，
 * 所以保存后立即生效，不需要重启手机、也不需要重启系统框架。
 */
public class ConfigActivity extends Activity {

    private SharedPreferences sp;

    private Switch swEnabled;
    private RadioGroup rgScope;
    private RadioGroup rgAction;
    private EditText etAllow;
    private Switch swBreaker;
    private EditText etWindow;
    private EditText etMax;
    private Switch swQuota;
    private EditText etDays;
    private Switch swVerbose;
    private TextView tvState;

    private RadioButton rbScopeSilent, rbScopeAll;
    private RadioButton rbActSoft, rbActDrop, rbActPass;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences(Config.PREFS, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(18);
        root.setPadding(p, p, p, p);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("静默重启拦截  v2.0");
        title.setTextSize(21);
        title.setPadding(0, 0, 0, dp(4));
        root.addView(title);

        root.addView(hint("保存后立即生效。作用域需在 LSPosed 里勾选「系统框架 (android)」。\n"
                + "「转为软重启」= 不重启整机，只让 system_server 退场再被拉起，约 20~40 秒。"));

        // 1. 总开关
        swEnabled = new Switch(this);
        swEnabled.setText("启用拦截");
        swEnabled.setTextSize(16);
        swEnabled.setChecked(sp.getBoolean(Config.K_ENABLED, Config.DEF_ENABLED));
        root.addView(swEnabled, rowParams());

        // 2. 范围
        root.addView(sectionTitle("适用哪些重启"));
        rgScope = new RadioGroup(this);
        rbScopeSilent = addRadio(rgScope, "仅静默重启（reason 含 silent）");
        root.addView(hint("保持设备原本的状态，只掐掉厂商半夜的静默重启"));
        rbScopeAll = addRadio(rgScope, "全部重启请求");
        root.addView(hint("设置里的重启、应用调用 PowerManager.reboot 也会被处理；root/adb/OTA 仍然拦不到"));
        root.addView(rgScope);

        // 3. 动作
        root.addView(sectionTitle("拦截后做什么"));
        rgAction = new RadioGroup(this);
        rbActSoft = addRadio(rgAction, "转为软重启（推荐）");
        root.addView(hint("吞掉整机重启，改为重启系统框架；内核与 uptime 不变"));
        rbActDrop = addRadio(rgAction, "直接丢弃");
        root.addView(hint("什么都不做，连软重启也不给"));
        rbActPass = addRadio(rgAction, "放行，不拦截");
        root.addView(hint("只留日志，方便观察正常行为"));
        root.addView(rgAction);

        String scope = sp.getString(Config.K_SCOPE, Config.DEF_SCOPE);
        (("all".equals(scope) ? rbScopeAll : rbScopeSilent)).setChecked(true);
        String action = sp.getString(Config.K_ACTION, Config.DEF_ACTION);
        ("drop".equals(action) ? rbActDrop : ("pass".equals(action) ? rbActPass : rbActSoft)).setChecked(true);

        // 4. 白名单
        root.addView(sectionTitle("永远放行的关键词（逗号分隔）"));
        etAllow = new EditText(this);
        etAllow.setTextSize(15);
        etAllow.setSingleLine(true);
        etAllow.setInputType(InputType.TYPE_CLASS_TEXT);
        etAllow.setText(sp.getString(Config.K_ALLOW, Config.DEF_ALLOW));
        root.addView(etAllow);
        root.addView(hint("reason 命中任一关键词就原样重启，用于 OTA 切 slot、进 recovery/fastboot 等。"));

        // 5. 熔断
        root.addView(sectionTitle("熔断（防止软重启死循环）"));
        swBreaker = new Switch(this);
        swBreaker.setText("启用熔断");
        swBreaker.setTextSize(16);
        swBreaker.setChecked(sp.getBoolean(Config.K_BREAKER, Config.DEF_BREAKER));
        root.addView(swBreaker, rowParams());

        LinearLayout breakerRow = new LinearLayout(this);
        breakerRow.setOrientation(LinearLayout.HORIZONTAL);
        etWindow = numField(sp.getString(Config.K_WINDOW, Config.DEF_WINDOW));
        etMax = numField(sp.getString(Config.K_MAX, Config.DEF_MAX));
        breakerRow.addView(labeledField("窗口（分钟）", etWindow));
        breakerRow.addView(labeledField("最多软重启次数", etMax));
        root.addView(breakerRow);
        root.addView(hint("窗口内超过次数上限就放行一次真重启，避免系统框架一直起不来。"));

        // 6. 真重启配额
        root.addView(sectionTitle("定期真重启"));
        swQuota = new Switch(this);
        swQuota.setText("启用真重启配额");
        swQuota.setTextSize(16);
        swQuota.setChecked(sp.getBoolean(Config.K_QUOTA, Config.DEF_QUOTA));
        root.addView(swQuota, rowParams());
        LinearLayout quotaRow = new LinearLayout(this);
        quotaRow.setOrientation(LinearLayout.HORIZONTAL);
        etDays = numField(sp.getString(Config.K_QUOTA_DAYS, Config.DEF_QUOTA_DAYS));
        quotaRow.addView(labeledField("每 N 天放行一次", etDays));
        root.addView(quotaRow);
        root.addView(hint("软重启不清内核态（zram、驱动、内核内存）。距上次真重启超过 N 天时放行一次，"
                + "让设备真正冷启动一遍。"));

        // 7. 日志
        swVerbose = new Switch(this);
        swVerbose.setText("输出详细日志（含放行原因）");
        swVerbose.setTextSize(16);
        swVerbose.setChecked(sp.getBoolean(Config.K_VERBOSE, Config.DEF_VERBOSE));
        root.addView(swVerbose, rowParams());

        // 8. 按钮
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(14), 0, dp(6));
        Button save = new Button(this);
        save.setText("保存");
        save.setOnClickListener(v -> save());
        Button reset = new Button(this);
        reset.setText("恢复默认");
        reset.setOnClickListener(v -> reset());
        btnRow.addView(save, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnRow.addView(reset, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(btnRow);

        tvState = new TextView(this);
        tvState.setTextSize(13);
        tvState.setPadding(0, dp(10), 0, 0);
        root.addView(tvState);

        setContentView(scroll);
        refreshState();
    }

    private void refreshState() {
        long up = SystemClock.elapsedRealtime();
        long h = up / 3600000L;
        long m = (up % 3600000L) / 60000L;
        tvState.setText("本次真重启已运行：" + h + " 小时 " + m + " 分钟\n"
                + "（软重启不会让这个数字归零）");
    }

    private void save() {
        String scope = rgScope.getCheckedRadioButtonId() == rbScopeAll.getId() ? "all" : "silent";
        String action = rgAction.getCheckedRadioButtonId() == rbActDrop.getId() ? "drop"
                : (rgAction.getCheckedRadioButtonId() == rbActPass.getId() ? "pass" : "soft");

        sp.edit()
                .putBoolean(Config.K_ENABLED, swEnabled.isChecked())
                .putString(Config.K_SCOPE, scope)
                .putString(Config.K_ACTION, action)
                .putString(Config.K_ALLOW, etAllow.getText().toString().trim())
                .putBoolean(Config.K_BREAKER, swBreaker.isChecked())
                .putString(Config.K_WINDOW, clampText(etWindow, 1, 1440, 30))
                .putString(Config.K_MAX, clampText(etMax, 1, 50, 2))
                .putBoolean(Config.K_QUOTA, swQuota.isChecked())
                .putString(Config.K_QUOTA_DAYS, clampText(etDays, 1, 365, 7))
                .putBoolean(Config.K_VERBOSE, swVerbose.isChecked())
                .commit();
        Toast.makeText(this, "已保存，立即生效", Toast.LENGTH_SHORT).show();
    }

    private void reset() {
        sp.edit().clear().commit();
        Toast.makeText(this, "已恢复默认，重新打开本页查看", Toast.LENGTH_SHORT).show();
        recreate();
    }

    private String clampText(EditText et, int lo, int hi, int def) {
        int v = Config.intOr(et.getText().toString(), def);
        v = Config.clamp(v, lo, hi);
        et.setText(String.valueOf(v));
        return String.valueOf(v);
    }

    /* ---------- 小工具 ---------- */

    private RadioButton addRadio(RadioGroup group, String label) {
        RadioButton rb = new RadioButton(this);
        rb.setId(android.view.View.generateViewId());
        rb.setText(label);
        rb.setTextSize(15);
        group.addView(rb);
        return rb;
    }

    private TextView sectionTitle(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(15);
        tv.setPadding(0, dp(18), 0, dp(2));
        return tv;
    }

    private TextView hint(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(12);
        tv.setPadding(dp(4), dp(2), 0, dp(4));
        tv.setTextColor(0xFF8A8A8A);
        return tv;
    }

    private EditText numField(String value) {
        EditText et = new EditText(this);
        et.setTextSize(15);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setText(value);
        return et;
    }

    private LinearLayout labeledField(String label, EditText field) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, dp(8), 0);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTextColor(0xFF8A8A8A);
        box.addView(tv);
        box.addView(field);
        box.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return box;
    }

    private LinearLayout.LayoutParams rowParams() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v);
    }
}
