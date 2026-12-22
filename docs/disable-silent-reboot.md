# 关闭夜间静默重启：四档方案

## 方案一：界面开关（零风险，优先试）

不同版本入口略有差异，按顺序找：

1. 设置 → 顶部搜索框搜“自动重启”“定时开关机”
2. i管家（手机管家）→ 右上角设置 → 自动重启 / 夜间维护类开关
3. 设置 → 快捷与辅助 → 定时任务 → 定时开关机
4. 设置 → 系统升级 → 右上角设置 → 关闭“夜间自动更新 / 自动安装”

## 方案二：只拦闹钟（root，不动系统分区）

用 Thanox / Scene 之类工具的“闹钟 / 定时唤醒”管控，拦截目标应用的 `vivo.intent.action.night_job_alarm`。厂商的内存调度与应用秒开能力全部保留，只是收不到夜间任务唤醒。

## 方案三：停用具体组件（可逆，但会连带停掉其他夜间维护）

```bash
su -c "pm disable com.vivo.sps/com.vivo.common.TimeBasedScheduler\$TimeBasedJobService"
su -c "pm enable  com.vivo.sps/com.vivo.common.TimeBasedScheduler\$TimeBasedJobService"   # 恢复
```

注意：该系统服务是通用定时调度，可能同时承载其他后台维护任务；不建议整包 `pm disable-user`。

## 方案四：框架层拦截（最精准，需要 LSPosed）

在 system_server 里 hook `PowerManagerService$BinderService.reboot`，只丢弃 `reason` 含 `silent` 的请求：

```java
if (reason != null && reason.toLowerCase().contains("silent")) {
    param.setResult(null);
}
```

优点：

- 不吃包名、不吃调用方式（`PowerManager.reboot()`、直接 Binder、反射调用都能覆盖）
- 夜间清理、dexopt 等维护照常执行，只吞掉重启动作
- 不动任何系统文件，卸载模块即恢复

### 为什么作用域是“系统框架 (android)”而不是发起方应用

LSPosed 的“作用域”决定模块代码被注入到哪个**进程**，而不是“谁发起的调用”。`PowerManagerService*` 只存在于 system_server，注入到发起方进程里根本找不到这个类。

```
com.vivo.sps:rms  →  PowerManager.reboot("silent")      [客户端，只是发 Binder 请求]
        │ Binder IPC
        ▼
system_server     →  PowerManagerService$BinderService.reboot("silent")   [真正的执行者]
```

如果退回到客户端侧拦截（作用域设成发起方包名，hook `android.os.PowerManager#reboot`），只能盖住“通过该方法发起”这一条路径；一旦厂商换重载、换进程、直接走 Binder，就会漏。

## 验证

```bash
# 模块是否加载
su -c "logcat -s NoSilentReboot"

# 排班是否还在
su -c "dumpsys alarm | grep -A3 night_job_alarm"
```

真正验证要等到设备上已排好的那个重启时刻：届时没有重启，且日志出现拦截记录，即为成功。
