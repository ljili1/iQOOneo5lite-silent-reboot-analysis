# NoSilentReboot v2.0

LSPosed 模块，作用域 **系统框架 (`android`)**。在 `system_server` 里挂 `PowerManagerService$BinderService.reboot()`，按配置页的设定处理重启请求。

## 文件

| 文件 | 作用 |
|---|---|
| `java/.../Hook.java` | 拦截入口，读配置并决定放行 / 丢弃 / 转软重启 |
| `java/.../Config.java` | 配置 key、默认值、`XSharedPreferences` 读取 |
| `java/.../ConfigActivity.java` | 配置页（纯代码搭 UI，无 AndroidX 依赖） |
| `stubapi/` | 编译期 Xposed API 桩，**不打进 APK** |
| `assets/xposed_init` | 入口类名 |

## 配置项

配置存在模块自己的 `settings` prefs 里，`system_server` 每次处理重启请求都 `reload()` 一次，所以**保存即生效**。

| 项 | key | 默认 |
|---|---|---|
| 总开关 | `enabled` | 开 |
| 适用范围 | `scope` = `silent` / `all` | `silent` |
| 拦截后动作 | `action` = `soft` / `drop` / `pass` | `soft` |
| 放行关键词 | `allow_keywords` | `ota,slot,recovery,bootloader,fastboot,update` |
| 熔断开关 | `breaker_enabled` | 开 |
| 熔断窗口（分钟） | `breaker_window_min` | 30 |
| 窗口内上限 | `breaker_max` | 2 |
| 真重启配额 | `quota_enabled` / `quota_days` | 开 / 7 天 |
| 详细日志 | `verbose` | 开 |

## 软重启怎么实现

`system_server` 退出后会被 zygote/init 自动拉起，这就是一次框架重启。所以拦截后只需：

```java
param.setResult(null);          // 吞掉这次整机重启
Thread.sleep(1200);             // 先让 Binder 调用返回
Process.killProcess(myPid());   // 自己退场，框架重启
```

不需要 root，不需要写系统分区，不碰任何厂商组件。

熔断计数写在 `/data/system/nosrb-state`（内容为 `次数 uptime起点`），system_server 本身就有写权限；`uptime` 变小即说明中间真重启过，计数自动归零。

## 构建

不依赖 Gradle，只需 JDK + Android build-tools：

```bash
ANDROID_HOME=/path/to/sdk bash scripts/build.sh
# → dist/NoSilentReboot-v2.0.apk
```

脚本最后会检查 dex 里确实含 `nosilentreboot/Hook`，防止产出空包。

## 安装

1. 安装 APK，在 LSPosed 里启用模块，作用域勾选“系统框架（android）”
2. 从桌面或 LSPosed 里打开“静默重启拦截”配置
3. 软重启一次（或重启手机）让 hook 生效
4. 日志在 LSPosed → 日志 里搜 `NoSilentReboot`；logcat 里的 tag 是 `LSPosedFramework`
