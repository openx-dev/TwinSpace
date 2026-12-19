# 更新日志 (CHANGELOG)

## [3.1.1] - 2026-12-19

### 修复桌面自动反复出现多余「双影空间」分身图标问题
- **彻底隐藏工作资料内的重复入口**：在 `StandaloneProfileEngine.initializeManagedProfileOwner()` 完成初始化后，自动禁用 Managed Profile 内部的 `MainActivity` 桌面入口（`StandaloneBridgeActivity` / `ProvisioningActivity` / `TwinDeviceAdminReceiver` 仍保持活跃），主空间（User 0）仅保留唯一一个「双影空间」图标，彻底根除“删除多开双影空间图标后又自动重新生成”的问题。

## [3.1.0] - 2026-12-19

### Android 16 工作资料激活死锁彻底修复与体验升级
- **修复 Android 12–16 工作资料激活卡死（致命问题）**：新增 [ProvisioningActivity](app/src/im/openx/twinspace/ProvisioningActivity.java)，完整实现 `ACTION_GET_PROVISIONING_MODE`、`ACTION_ADMIN_POLICY_COMPLIANCE`（带 `BIND_DEVICE_ADMIN` 权限）、`ACTION_PROVISIONING_SUCCESSFUL` 与 `ACTION_MANAGED_PROFILE_PROVISIONED` 回调，彻底解决 Android 16 / StepOS Build 36 上工作资料永久卡在 `FLAG_DISABLED (provisioningState=3)` 的激活死锁。
- **修复 StepOS 第三方应用列表缺失问题**：声明并主动申请 `com.android.permission.GET_INSTALLED_APPS`，同时在 `TwinEngineClient` 中增加主用户 `LauncherApps.getActivityList` 兜底枚举，即使隐私权限未授予也能完整显示所有可双开应用。
- **残留/未激活空间自动检测与一键修复**：当检测到系统存在未完成初始化的残留工作资料时，顶部状态胶囊与首页卡片自动提示「需修复空间」，支持一键唤醒修复或直达系统设置清理残留工作资料。
- **修复独立模式 UI 状态错配**：独立模式下已双开的应用在「添加分身」列表中正确显示「打开」与「管理空间」按钮，不再重复显示 `+ 双开`。
- **完善工作资料初始化权限**：初始化 Profile Owner 时同步清除 `DISALLOW_DEBUGGING_FEATURES` 限制，方便开发者调试与诊断。

## [3.0.0] - 2026-12-17

### 首个开源公开版本（双影空间 / TwinSpace）
- **品牌重塑与完全独立化**：启用全新开源品牌 **双影空间 (TwinSpace)**，独立包名 `im.openx.twinspace`，完全独立于任何厂商官方组件。
- **100% 独立离线分身引擎**：基于 Android 原生 `DevicePolicyManager`（Managed Profile Owner）架构，无需电脑、无需 Wi-Fi、无需 ADB、无需 Root，一次激活重启永久生效。
- **完整 Split APK 离线流式克隆**：`StandaloneBridgeActivity` 支持自动采集并流式安装 `base.apk` + 全部 `split_*.apk`，原版签名零修改。
- **跨空间桌面快捷方式与省电休眠**：支持桌面一键直达分身、隐私锁拦截与 Quiet Mode 休眠省电。
- **零 Gradle 极简构建体系**：提供便携式 `scripts/build.sh`（自动识别 macOS/Linux Android SDK）与完整二次开发文档。
