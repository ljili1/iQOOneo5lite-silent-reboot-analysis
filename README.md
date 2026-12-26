# Android 静默重启排查笔记（vivo / OriginOS）

一次真实设备的“半夜自己重启”排查全过程：从 bugreport 里定位“谁、在什么时候、以什么理由”发起的重启，顺带把一个用户态框架崩溃事件理清，最后给出四种关闭/规避方案，并附一个带配置页的 LSPosed 模块（可拦截、可转软重启）。

> 内容已去隐私：序列号、账号、已安装应用清单、位置信息等均未包含，原始 bugreport 不随仓库发布。

## 结论速览

同一台设备（vivo / OriginOS，Android 14，已 root + LSPosed）在 24 小时内出现两次“看起来一样”的重启，实际性质完全不同：

| 时间 | 类型 | 发起者 / 原因 | 是否异常 |
|---|---|---|---|
| 03:26:57 | 整机重启 | `com.vivo.sps:rms` → `PowerManagerService.reboot("silent")`，厂商周期性维护重启 | 正常行为 |
| 20:47:22 | **框架崩溃重启**（内核未重启） | `system_server` 在 ART 并发复制式 GC 中 SIGSEGV，连带多个进程同秒崩溃 | 异常，需关注 |

两个关键判断依据：

- 凌晨那次是**周期性**的，历史记录里 11/19、12/02、12/15、12/22 全部是同一个调用者、同一个 `reason=silent`。
- 晚上那次**不是真重启**：内核 uptime 未清零（连续 17h40m）、`sys.boot.reason` 仍是凌晨的 `reboot,silent`、vold/keystore2 等开机服务进程号未变，只是 system_server 崩溃后被反复拉起，屏幕走了开机动画。

## 排查方法（可复用）

拿到一份 bugreport 压缩包后，按下面顺序看，基本能还原所有重启：

| 目标 | 位置 | 说明 |
|---|---|---|
| 每次关机的原因 | `FS/data/system/shutdown-checkpoints/` | 记录每次 framework 关机的调用栈与 reason |
| 本次开机的原因 | `SYSTEM PROPERTIES` 里的 `sys.boot.reason` / `ro.boot.bootreason` | 干净重启会写 `reboot,<reason>` |
| 是否有过重启 | `dumpsys dropbox` 里的 `SYSTEM_BOOT` / `SYSTEM_RESTART` | 每次启动/框架重启都会留一条 |
| 崩溃现场 | `FS/data/tombstones/` | 每个 native 崩溃一个文件，含完整栈与 `Cause:` |
| 是否真重启 | 头部 `uptime`、`FS/proc/uptime`、dmesg 起始时间 | 三者对不上就说明只是框架重启 |
| 崩溃当时在干嘛 | `SYSTEM LOG` / `EVENT LOG` | 注意合并多个缓冲区后的时间顺序 |

## 20:47 那次崩在哪

`system_server` 的 tombstone 栈顶（截取）：

```
#00 art::mirror::String::ToModifiedUtf8()
#02 art::mirror::Class::PrettyClass()
#03 art::gc::ReferenceProcessor::DelayReferenceReferent(...)
Cause: null pointer dereference
```

同一秒内还有桌面进程、开机动画进程等分别在 `ConcurrentCopying::AddLiveBytesAndScanRef`、`SpaceBitmap::VisitMarkedRange` 等 ART GC 函数里崩溃——**多进程同时崩在同一段堆管理代码**，属于典型的堆内存被破坏，而不是某个 App 的 bug。

同类崩溃在历史上重复出现（同一段 ART GC 栈），说明它不是一次偶发：修复方向应放在运行时/注入层，而不是逐个 App 排查。

## 关闭夜间静默重启的四档方案

从轻到重：界面开关 → 拦闹钟 → 停用具体组件 → 框架层拦截。完整命令、风险与验证方式见 [docs/disable-silent-reboot.md](docs/disable-silent-reboot.md)。

## LSPosed 模块（带配置页）

`module/` 下是模块源码，作用域 `android`（system_server）。v2.1 把能做成配置项的都搬进了配置页，改完即生效。

### 两条规则

| 规则 | 默认动作 | 说明 |
|---|---|---|
| 静默重启（`reason` 含 `silent`） | **拦截，不重启** | 厂商夜间维护的最后一步重启直接吞掉 |
| 其他所有重启请求 | **转为软重启** | 不重启整机，只让 `system_server` 退场再被拉起（约 20~40 秒），内核和 uptime 都保留 |

两条都可单独改成放行或丢弃。

### 拦不到的情况

root `reboot`、`adb reboot`、`setprop sys.powerctl`、内核 panic 不走 `PowerManagerService`，模块管不着；这些只能靠白名单以外的手段（例如直接从 init 层砍）解决。

### 安全阀

- **白名单**：`reason` 命中 `ota,slot,recovery,bootloader,fastboot,update` 任一关键词就原样重启，保证 OTA 能真正切 slot；配置页有“恢复默认关键词”。
- **熔断**：10 分钟内**连续**软重启满 3 次，下一次放行真机重启，避免框架起不来变死循环。真重启过或超过 10 分钟没软重启，计数自动归零。
- 不再有“定时真重启配额”：它和熔断的连续性判断互相干扰，已移除。

### 为什么软重启能不用 root

`system_server` 是 zygote 的子进程，它退出后会被自动拉起——这正是“框架重启”的本质。所以拦截到重启请求后，只需要延迟 1.2 秒再 `Process.killProcess(myPid())`，就得到一次 20~40 秒的软重启，不需要 `su`、不需要写系统分区。

### 下载 APK

到 [Releases](../../releases) 页面下载 `NoSilentReboot-v2.1.apk`（由 GitHub Actions 用仓库内源码自动编译并签名）。

> 注意：Actions 构建用的是每次临时生成的密钥，所以不同版本、以及和本地自编译的包之间不能互相覆盖安装；切换时先卸载旧版。

### 构建

```bash
bash scripts/build.sh        # 需要 ANDROID_HOME（build-tools + platforms/android-34）
```

详见 [module/README.md](module/README.md)。

### 为什么 hook 点选在 system_server

`PowerManagerService$BinderService` 这类类只存在于 system_server 的地址空间，`com.vivo.sps` 只是通过 Binder 发起请求的客户端：

```
com.vivo.sps:rms  →  PowerManager.reboot("silent")   [客户端]
        │ Binder IPC
        ▼
system_server     →  PowerManagerService$BinderService.reboot("silent")   [执行者]
```

在 framework 侧拦截有三个好处：不吃包名、不吃调用方式、不用改动任何厂商组件；换进程、换包名、换调用路径都仍然有效。

## 说明

- 文中所有时间、进程号来自一次具体设备抓取，仅作示例，不代表所有机型的固定行为。
- 结论基于日志证据，未做硬件级验证；若同类崩溃持续复现，建议连同 tombstone 一起提交厂商售后。
- 仓库内代码仅用于自己设备上的调试与学习，请自行评估 root / LSPosed 环境的风险。
