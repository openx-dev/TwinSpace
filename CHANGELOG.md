# 更新日志 (CHANGELOG)

## [3.0.0] - 2026-12-17

### 首个开源公开版本（双影空间 / TwinSpace）
- **品牌重塑与完全独立化**：启用全新开源品牌 **双影空间 (TwinSpace)**，独立包名 `im.openx.twinspace`，完全独立于任何厂商官方组件。
- **100% 独立离线分身引擎**：基于 Android 原生 `DevicePolicyManager`（Managed Profile Owner）架构，无需电脑、无需 Wi-Fi、无需 ADB、无需 Root，一次激活重启永久生效。
- **完整 Split APK 离线流式克隆**：`StandaloneBridgeActivity` 支持自动采集并流式安装 `base.apk` + 全部 `split_*.apk`，原版签名零修改。
- **跨空间桌面快捷方式与省电休眠**：支持桌面一键直达分身、隐私锁拦截与 Quiet Mode 休眠省电。
- **零 Gradle 极简构建体系**：提供便携式 `scripts/build.sh`（自动识别 macOS/Linux Android SDK）与完整二次开发文档。
