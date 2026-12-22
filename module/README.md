# 静默重启拦截（LSPosed 模块）

在 system_server 中拦截 `PowerManagerService$BinderService.reboot(...)`，**只丢弃 `reason` 含 `silent` 的重启请求**，其他重启全部放行。

## 安装

1. 安装编译好的 APK
2. LSPosed → 模块 → 启用「静默重启拦截」
3. 作用域勾选 **系统框架（android）**
4. 手动重启一次（这次是普通重启，模块尚未生效）

## 验证

```bash
su -c "logcat -s NoSilentReboot"
```

加载成功：

```
NoSilentReboot: 已挂载 com.android.server.power.PowerManagerService$BinderService.reboot，reason 含 silent 的重启将被拦截
```

拦截发生：

```
NoSilentReboot: 已拦截 reboot  reason="silent"  callerUid=1000(android.uid.system)  method=reboot
```

## 构建（不用 Gradle）

依赖：JDK、Android SDK 的 `build-tools`（aapt2 / d8 / zipalign / apksigner）与 `platforms/android-34/android.jar`。

```bash
JAR=$ANDROID_HOME/platforms/android-34/android.jar
BT=$ANDROID_HOME/build-tools/34.0.0

# 1. 编译期 API 桩（仅编译用，不打进 APK）
javac -source 8 -target 8 -classpath $JAR -d build/stubcls $(find stubapi -name '*.java')
(cd build/stubcls && jar cf ../stubapi.jar .)

# 2. 资源与清单
$BT/aapt2 compile --dir res -o build/res.zip
$BT/aapt2 link -o build/base.apk -I $JAR --manifest AndroidManifest.xml -R build/res.zip \
  -A assets --java build/gen --min-sdk-version 29 --target-sdk-version 34 --auto-add-overlay

# 3. 编译模块
javac -source 8 -target 8 -classpath $JAR:build/stubapi.jar -d build/classes \
  $(find build/gen java -name '*.java')

# 4. dex 与打包
$BT/d8 --release --min-api 29 --lib $JAR --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q ../base.apk classes.dex)
$BT/zipalign -f 4 build/base.apk build/aligned.apk

# 5. 签名
keytool -genkeypair -keystore build/ks.jks -storepass changeit -keypass changeit \
  -alias key0 -keyalg RSA -keysize 2048 -validity 10950 -dname "CN=NoSilentReboot"
$BT/apksigner sign --ks build/ks.jks --ks-pass pass:changeit --out NoSilentReboot.apk build/aligned.apk
```

## 边界

- 匹配规则是 `reason` 含 `silent`（不区分大小写），不限定包名
- 若厂商改用别的原因字符串，日志会打出真实 `reason`，据此调整即可
- 只拦重启，不影响夜间维护任务本身
