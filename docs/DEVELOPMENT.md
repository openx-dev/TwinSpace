# TwinSpace 开发与编译指南 (DEVELOPMENT)

本文档介绍如何在 macOS / Linux 上零成本搭建 TwinSpace 开发环境、编译签名、真机调试与排错。

---

## 1. 环境准备

TwinSpace 采用 **纯 Android SDK 原生工具链**（无 Gradle Daemon、无 Maven 仓库拉包困扰），仅需：

1. **JDK 17 或以上**
   ```bash
   java -version
   javac -version
   ```
2. **Android SDK（Command-line Tools 或 Android Studio 自带 SDK）**
   - 至少安装一个 `build-tools`（建议 `34.0.0` ~ `37.0.0`）
   - 至少安装一个 `platforms/android-34` 或更高版本（推荐 `android-35` / `android-36`）
   - 环境变量配置（macOS 默认在 `~/Library/Android/sdk`，Linux 默认在 `~/Android/Sdk`，脚本会自动探测）：
     ```bash
     export ANDROID_HOME="$HOME/Library/Android/sdk"
     export PATH="$ANDROID_HOME/platform-tools:$PATH"
     ```
3. **Python 3 + Pillow（仅重新生成图标时需要）**
   ```bash
   pip3 install Pillow
   ```

---

## 2. 编译与签名

### 2.1 Debug 快速编译（3 秒出包）

```bash
./scripts/build.sh
```

脚本会自动完成以下 6 步：
1. 编译可选的 `TwinSpaceHelper`（生成 `dist/twinspace_helper.dex.jar`）
2. 调用 `aapt2 compile` & `aapt2 link` 编译资源并生成 `R.java`
3. 使用 `javac --release 17` 编译 `app/src/im/openx/twinspace/*.java`
4. 使用 `d8 --min-api 31` 打包 DEX
5. 合并资源并通过 `zipalign` 4 字节对齐
6. 使用 `apksigner` 进行 APK Signature Scheme v2/v3 签名，输出至 `dist/TwinSpace.apk`

### 2.2 Release 正式发布签名

生产发布或二开上架时，请使用自己的 Release Keystore：

```bash
# 生成自定义签名密钥（仅首次）
keytool -genkeypair -v \
  -keystore my-release.keystore \
  -alias twinspace \
  -keyalg RSA -keysize 2048 -validity 10000

# 使用自定义密钥编译签名
KEYSTORE=./my-release.keystore \
KEYSTORE_PASS=your_store_pass \
KEY_ALIAS=twinspace \
KEY_PASS=your_key_pass \
./scripts/build.sh
```

---

## 3. 真机安装与调试

### 3.1 安装与启动

```bash
# 安装到主空间 (User 0)
adb install -r --user 0 dist/TwinSpace.apk

# 启动主界面
adb shell am start -n im.openx.twinspace/.MainActivity
```

> **提示**：如果你已经在手机上激活了独立分身空间（例如 `User 11`），在二次开发修改代码后，请同时更新主空间和独立空间内的 APK：
> ```bash
> adb install -r --user 0 dist/TwinSpace.apk
> adb install -r --user <MANAGED_PROFILE_USER_ID> dist/TwinSpace.apk
> ```

### 3.2 核心 Logcat 过滤标签

TwinSpace 所有核心日志均使用统一前缀，调试时直接运行：

```bash
adb logcat | grep -iE "TwinSpaceStandalone|TwinSpaceBridge|TwinSpaceAdmin|TwinSpaceProxy"
```

### 3.3 常用 ADB 诊断命令

```bash
# 查看设备所有用户空间（主空间 + 分身空间）
adb shell pm list users

# 查看 Managed Profile 是否已设置 TwinSpace 为 Profile Owner
adb shell dumpsys device_policy | grep -A 5 "Profile Owner"

# 验证 User 0 跨空间 Intent 是否正确路由到 ForwardIntentToManagedProfile
adb shell cmd package resolve-activity --user 0 \
  -a im.openx.twinspace.ACTION_STANDALONE_WORK \
  -c android.intent.category.DEFAULT

# 验证当前系统是否支持独立创建 Managed Profile
adb shell pm has-feature android.software.managed_users
adb shell cmd package resolve-activity --user 0 \
  -a android.app.action.PROVISION_MANAGED_PROFILE
```

---

## 4. 常见问题排查

| 现象 | 原因 | 解决方案 |
| :--- | :--- | :--- |
| `ACTION_PROVISION_MANAGED_PROFILE` 无法启动 | 手机已有其他应用（如 Island/Shelter/公司 MDM）占用了唯一的 Managed Profile 槽位 | Android 默认限制单设备仅允许 1 个 Managed Profile；卸载旧工作资料后重新激活即可 |
| 克隆时弹出系统「安装」确认框 | Android 14–16 安全策略要求非 Device Owner 的 Profile Owner 首次安装需用户点一次确认 | 属正常安全机制，点击「安装」即可 100% 离线完成 |
| 修改了 `StandaloneBridgeActivity` 但未生效 | 只覆盖安装了 User 0，忘记同步更新 Managed Profile 里的 APK | 同时执行 `adb install -r --user <PROFILE_ID> dist/TwinSpace.apk` |
