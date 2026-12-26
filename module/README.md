# NoSilentReboot v2.1

LSPosed 模块，作用域 **系统框架 (`android`)**。在 `system_server` 里挂 `PowerManagerService$BinderService.reboot()`，按配置页的设定处理每一次重启请求。

## 两条独立规则

v2.1 把“范围 × 动作”拆成两条互不干扰的规则，因为静默重启和其他重启该干的事本来就不一样：

| 规则 | 命中条件 | 默认动作 | 为什么会这么默认 |
|---|---|---|---|
| 静默重启 | `reason` 含 `silent` | **拦截，不重启** | 厂商夜间维护的最后一步重启是多余的，维护本身已经在前面跑完了 |
| 其他重启 | 其余所有 `reboot()` 调用 | **转为软重启** | 你要的是“不重启整机”，不是“重启被吞掉” |

两条都可单独改成 `soft`（转软重启）/ `drop`（拦截）/ `pass`（放行）。

## 文件

| 文件 | 作用 |
|---|---|
| `java/.../Hook.java` | 拦截入口，读配置并决定放行 / 丢弃 / 转软重启 |
| `java/.../Config.java` | 配置 key、默认值、`XSharedPreferences` 读取、旧 key 迁移 |
| `java/.../ConfigActivity.java` | 配置页（纯代码搭 UI，无 AndroidX 依赖） |
| `stubapi/` | 编译期 Xposed API 桩，**不打进 APK** |
| `assets/xposed_init` | 入口类名 |

## 配置项

配置存在模块自己的 `settings` prefs 里，`system_server` 每次处理重启请求都 `reload()` 一次，所以**保存即生效**。

| 项 | key | 默认 |
|---|---|---|
| 总开关 | `enabled` | 开 |
| 静默重启的动作 | `silent_action` = `drop` / `soft` / `pass` | `drop` |
| 其他重启的动作 | `other_action` = `drop` / `soft` / `pass` | `soft` |
| 永远放行的关键词 | `allow_keywords` | `ota,slot,recovery,bootloader,fastboot,update` |
| 熔断开关 | `breaker_enabled` | 开 |
| 熔断窗口（分钟） | `breaker_window_min` | 10 |
| 连续软重启上限 | `breaker_max` | 3 |
| 详细日志 | `verbose` | 开 |

旧版（v2.0）的 `scope` + `action` 会自动迁移：`scope=all` 时两条规则都取下 `action`，`scope=silent` 时 `other_action` 置为 `pass`。

配置页里“永远放行的关键词”下方有“恢复默认关键词”按钮，点一下即填回默认值，再点保存生效。

## 熔断：10 分钟内连续 3 次

计数是**连续计数**，不是固定窗口计数：

- 每次软重启 `+1`，并记下当时的 `uptime`
- `uptime` 变小 → 中间真重启过，计数归零
- 距上次软重启超过 10 分钟 → 连续性已断，计数归零
- 连续满 3 次后，下一次重启请求直接放行真机重启，然后重新开始计

状态写在 `/data/system/nosrb-state`（内容 `次数 上次软重启uptime`），system_server 本身就有写权限。

## 软重启怎么实现

`system_server` 退出后会被 zygote/init 自动拉起，这就是一次框架重启。所以拦截后只需：

```java
param.setResult(null);          // 吞掉这次整机重启
Thread.sleep(1200);             // 先让 Binder 调用返回
Process.killProcess(myPid());   // 自己退场，框架重启
```

不需要 root，不需要写系统分区，不碰任何厂商组件，内核 uptime 和内核态状态（zram、驱动）全部保留。

因此也不再有“定时真重启配额”：配额原本是为了定期清内核态，但真重启一次会直接断掉熔断的连续性判断，两项机制互相干扰，v2.1 已把配额移除。配置页会把“距上次真重启（内核启动）”的时长只作为展示。

## 构建

不依赖 Gradle，只需 JDK + Android build-tools：

```bash
ANDROID_HOME=/path/to/sdk bash scripts/build.sh
# → dist/NoSilentReboot-v2.1.apk
```

脚本最后会检查 dex 里确实含 `nosilentreboot/Hook` 和 `nosilentreboot/ConfigActivity`，防止产出空包。

## 安装

1. 安装 APK，在 LSPosed 里启用模块，作用域勾选“系统框架（android）”
2. 从桌面或 LSPosed 里打开“静默重启拦截”配置
3. 软重启一次（或重启手机）让 hook 生效
4. 日志在 LSPosed → 日志 里搜 `NoSilentReboot`
