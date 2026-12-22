# 厂商组件说明：com.vivo.sps 与 com.vivo.abe

## com.vivo.sps（进程/内存调度中枢）

安装在 `/system/app/...`，以 system uid 运行，包含两个进程：主进程与 `:rms`。

从日志可确认的职责：

| 能力 | 证据 |
|---|---|
| 后台进程管控 / 清理 / 冻结 | 进程挂在 `cleaner`、`fgservice_maint` cgroup；频繁 `removeFreezeFlags`、清理后台 |
| 应用秒开预加载 | 设置项 `ql_mode`、`sps_launcher_apps`、`sps_recommend_apps`、`sps_default_white_apps` |
| 性能/跑分/游戏调度 | `bench_mark_mode`、与 PerfQoS / GameManagerService 联动 |
| 夜间维护 + 定时静默重启 | `TimeBasedJobService`、`vivo.intent.action.night_job_alarm`、`:rms` 内 `rms_silent_reboot` 线程 |
| 相机保护等 | `camera_protect` 等线程 |

主要组件：

```
com.vivo.sp.service.SpClientService
com.vivo.rms.dispatcher.RmsService
com.vivo.rms.dispatcher.EventReceiverService
com.vivo.common.TimeBasedScheduler$TimeBasedJobService
.SpsBootCompletedReceiver / .RmsBootCompletedReceiver
```

## com.vivo.abe（应用行为引擎）

包信息（关键字段）：

```
appId=1000
sharedUser=android.uid.system/1000     ← 平台签名 + 系统 uid
codePath=/system/app/AppBehaviorEngine ← 只读系统分区
flags=[ SYSTEM HAS_CODE PERSISTENT ]   ← 常驻
```

职责与依赖方：

| 组件 | 作用 | 依赖方 |
|---|---|---|
| `UnifiedConfigProvider` | 统一配置中心 | 其他厂商应用（桌面等）读取配置、声明其 Provider 权限 |
| `SilentRebootService` | 框架静默重启通道 | 被功耗管理应用绑定；崩溃时 AMS 以 persistent 身份 0ms 重启 |
| `AppTopUsageService` | 应用使用统计 | 智能调度/省电策略的数据源 |
| `MessageDisplayService` / `AbeJobService` / push `CommandService` | 通知展示、后台 job、推送命令 | 系统自身 |

## 为什么两者都不建议禁用

- 二者都是 system uid 的系统级组件，包管理器会持续校验服务连接（日志里能看到反复 `check service`），禁用后容易被反复拉起，产生额外唤醒与报错。
- `com.vivo.abe` 带 persistent 标记，常规 `pm uninstall`/`pm disable-user` 往往直接失败；强行删系统分区文件会破坏系统一致性，影响后续 OTA 与开机校验。
- 想解决“半夜重启”，只需要拦掉“重启”这一步，不需要动调度与配置能力。
