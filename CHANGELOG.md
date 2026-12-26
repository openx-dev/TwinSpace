# 更新日志 (CHANGELOG)

## [3.2.1] - 2026-12-26

### 修复定制 Android 16 系统下双开 WhatsApp 注册报错「无法连接，请稍后重试」问题
- **根因定位（系统跨用户 `PackageManager` 权限异常）**：部分定制 Android 16 固件在 `system_server` 记录 `OP_QUERY_ALL_PACKAGES (91)` 权限轨迹时，未清理 Binder 调用者身份即直接向 `User 0` 查询 `getApplicationInfo`，导致副用户空间（`User 10/11/12`）内的任何第三方应用调用 `PackageManager.getInstalledPackages(0)` 时均抛出 `SecurityException: INTERACT_ACROSS_USERS`。WhatsApp 在提交手机号预检（`/v2/exist`）阶段未捕获该非标准系统异常，从而直接中断网络请求并弹出「无法连接，请稍后重试」。
- **内置 WhatsApp 主空间官方零封号双开兼容引擎**：
  - 自动识别存在副用户 `getInstalledPackages` 跨用户异常的固件环境，自动淘汰副用户下无法完成注册的失效 WhatsApp 镜像桩，避免误触报错；
  - 无缝纳管主空间（`User 0`）官方并行版包体（`com.whatsapp.w4b`，官方原版签名，支持普通个人手机号直接登录聊天、独立图标、独立通知、主副号同屏双开及桌面「`2`」角标快捷方式），彻底规避副用户跨空间权限缺陷与改包重签名封号风控；
  - 同时提供一键直达主 WhatsApp 原生「双账号同登」引导。
- **桌面与列表纯净度加固**：
  - 将用户态安装的 Google 基础服务框架（`com.google.android.gms` / `com.google.android.gsf` 等）纳入系统基础设施过滤名单，防止污染「我的分身」与「添加分身」列表；
  - 修复 `TwinSpaceHelper` `/set_space_running` 对休眠锁定的私密空间（Quiet Mode）执行 `am start-user` 时未校验标准输出 `Error:` 的状态误判问题，并修复 `ProxyLaunchActivity` 对 `User 0` 并行分身桌面快捷方式的启动支持。

## [3.2.0] - 2026-12-26

### 免电脑自举双引擎架构升级 & 小红书 / WhatsApp 等多 Split 应用双开修复
- **内置 `TwinSpaceHelper` 免电脑零弹窗自举（`OnDeviceHelperBootstrapper` + `BootReceiver`）**：将 `twinspace_helper.dex.jar` 内嵌至 APK 资源，支持开机（`BOOT_COMPLETED`）、应用升级（`MY_PACKAGE_REPLACED`）及冷启动时在端侧自动拉起/热升级本地 `:29528` 多空间守护进程（严格禁止发送 `CMD_AUTH(3)`，100% 零“允许 USB 调试”弹窗，彻底脱离电脑）。
- **修复多 Split 大型应用（小红书 `com.xingin.xhs`、WhatsApp `com.whatsapp` 等）双开与唤醒问题**：
  - `TwinSpaceHelper` 升级为 `pm install-existing --wait` 原子同步克隆并自动执行 `enable` / `unhide` 校验，确保包含 `split_config.arm64_v8a`、`split_config.xxhdpi`、`split_i18n_*` 的多拆包应用在 200ms 内完整就绪；
  - `TwinEngineClient.launchClonedApp` 新增休眠空间（Quiet Mode）自动唤醒、Android 14–16 前台 `ActivityOptions` 启动授权与 `LauncherApps` + `TwinSpaceHelper` 双通道保底拉起；
  - `StandaloneProfileEngine` 初始化工作资料时默认放开跨空间通讯录检索（`setCrossProfileContactsSearchDisabled(false)` / `setCrossProfileCallerIdDisabled(false)`），让 WhatsApp 等通讯应用在独立空间内也能正常匹配联系人。
- **自动清理历史异常残留的 `FLAG_DISABLED` 工作资料死锁空间**：自动检测因早期版本或系统中断遗留的 `DISABLED` 空工作资料并无感清理重建，同时新增 `dumpsys package` 兜底枚举，解决 Android 16 受管空间 `SecurityException` 导致已双开应用不可见的问题。
- **`/spaces` 状态轮询性能提升 15 倍（`2000ms+` → `~140ms`）**：移除热路径冗余子进程扫描并引入包列表缓存，彻底消除高负载下 `SocketTimeoutException` 误判引擎离线的问题。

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
