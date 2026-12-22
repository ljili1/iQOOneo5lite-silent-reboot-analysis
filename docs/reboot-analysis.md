# 重启事件还原（证据链）

## 一、凌晨那次：周期性静默重启

关机检查点里留下的是完整调用栈，而不是用户操作：

```
Shutdown request from BINDER for reason silent at 2026-12-22 03:26:57
com.android.server.power.PowerManagerService$BinderService.reboot
From process com.vivo.sps:rms (pid=2895)
```

历史同源记录（同一个调用者、同一个 reason）：

```
2026-12-22 03:26:57  reason=silent  From com.vivo.sps:rms
2026-12-15 03:22:25  reason=silent  From com.vivo.sps:rms
2026-12-02 02:09:42  reason=silent  From com.vivo.sps:rms
2026-11-19 03:35:23  reason=silent  From com.vivo.sps:rms
```

间隔并不严格等于 7 天（有 13 天、7 天），属于“按周期+条件”触发的维护性重启。开机后属性里可以印证：

```
[sys.boot.reason]: [reboot,silent]
[sys.boot.reason.last]: [reboot,silent]
```

对应的闹钟排班（`dumpsys alarm`）：

```
ELAPSED #68: Alarm{... packageName=com.vivo.sps ...}
  tag=*alarm*:vivo.intent.action.night_job_alarm
  type=ELAPSED origWhen=+5h18m38s window=+1h0m0s0ms

RTC (排到 7 天后): set(... com.vivo.sps ...) type=0 triggerAtTime=... win=0 tElapsed=60480000
```

也就是说：夜间任务闹钟每晚都会响一次（窗口 1 小时），真正执行重启是按周期/条件判定的，并且下一次已经排好。

## 二、晚上那次：框架崩溃重启，不是整机重启

### 判断依据

| 线索 | 值 | 含义 |
|---|---|---|
| 头部 uptime | `up 17:40` | 内核从凌晨一直跑到抓取时刻 |
| `sys.boot.reason` | `reboot,silent` | 仍是凌晨那次的值，没有新的开机原因 |
| 开机服务进程号 | vold、keystore2 等 pid 未变 | 用户态底层服务没有被重启 |
| shutdown-checkpoints | 无该时间点记录 | 没有走 framework 关机流程 |
| dmesg 起始 | 早于事件 4 小时以上 | 内核没有重启 |
| dropbox | 只有 `SYSTEM_RESTART`，没有 `SYSTEM_BOOT` | 是框架重启而非开机 |

### 时间线

```
20:47:20.9  桌面进程崩溃      ConcurrentCopying::AddLiveBytesAndScanRef
20:47:21.0  行为引擎进程崩溃  SpaceBitmap::VisitMarkedRange
20:47:22.7  system_server 崩溃 String::ToModifiedUtf8 ← PrettyClass ← DelayReferenceReferent
20:47:23~24 开机动画进程崩溃（说明已进入重启流程）
20:47:31    新 system_server 启动（第 1 次）
20:47:57    新 system_server 启动（第 2 次）
20:48:45    新 system_server 启动（第 3 次，稳定）
```

### 崩溃栈（节选）

```
backtrace:
  #00 art::mirror::String::ToModifiedUtf8()
  #02 art::mirror::Class::PrettyClass()
  #03 art::gc::ReferenceProcessor::DelayReferenceReferent(...)
  #04 art::gc::collector::ConcurrentCopying::RunPhases()
Cause: null pointer dereference
```

历史同类：另外两次 `system_server` 崩溃的栈顶同样落在 `SpaceBitmap::VisitMarkedRange` / `Object::VisitReferences`，即 ART 并发复制式 GC 的引用扫描阶段。

### 推断

- 多进程在同一秒、同一段堆管理代码里崩溃，指向堆内存损坏，而非单个应用逻辑错误。
- 该机为 root + LSPosed/Zygisk 环境（注入 system_server 与全部 App），是此类现象的高发条件；同时崩溃前内存压力较大（zram 大量占用、load 长期偏高）。
- 结论是“运行时层不稳定”，需要从注入模块与内存压力两侧排查，而不是卸载某个 App。
