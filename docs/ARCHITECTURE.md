# TwinSpace 技术架构文档 (ARCHITECTURE)

本文档深入剖析 **双影空间 (TwinSpace)** 的双引擎设计、Android 14–16 原生多用户隔离机制、跨空间 Intent 路由以及 APK 流式克隆原理，方便开发者理解底层实现并进行二次开发。

---

## 1. 为什么采用 Managed Profile Owner 架构？

传统 Android 分身/多开应用主要有三类路线：

| 路线 | 代表原理 | 优点 | 致命缺陷 |
| :--- | :--- | :--- | :--- |
| **虚拟容器 / Hook** | VirtualApp / 动态代理 Binder | 无需系统权限 | 易触发微信/金融 App 风控封号；Android 14–16 兼容性差、常崩溃 |
| **ADB / Shizuku 命令行** | `pm install-existing --user N` | 原生隔离、零拷贝 | 依赖电脑/Wi-Fi 调试激活，手机重启后失效 |
| **Managed Profile Owner（本项目核心）** | `DevicePolicyManager` 工作资料管理员 | **100% 离线独立、零 Root、零改包、重启永久有效、原生安全** | 仅需首次 3 秒系统授权；单 Profile 支持双开（可扩展） |

**TwinSpace v3.2.1** 采用 **「原生独立引擎 + 端侧免电脑自举多空间引擎 + 主空间官方并行兼容层」** 的协同架构：
- **默认独立模式（Standalone Mode）**：利用 Android 官方 `DevicePolicyManager`（配合 `ProvisioningActivity` 完整适配 Android 12–16 合规回调）创建并接管独立 Managed Profile，**零电脑、零 Wi-Fi、零 ADB、零 Root**，重启手机永久保留，默认开启跨空间联系人检索以兼容通讯类应用。
- **端侧自举多空间模式（Multi-Space Helper Mode）**：APK 内置 `twinspace_helper.dex.jar`，通过 `OnDeviceHelperBootstrapper` 与 `BootReceiver` 在开机或启动时自动零弹窗拉起本地 `127.0.0.1:29528` `TwinSpaceHelper`（uid=2000），无需连接电脑即可使用原生 `CLONE`（共享主相册与通讯录，适合小红书/微信副号）、`MANAGED` 与 `PRIVATE` 三大分身空间。
- **主空间官方并行兼容层（OEM Cross-User Compatibility Layer）**：针对部分定制 Android 16 固件在副用户空间（`User 10/11/12`）调用 `PackageManager.getInstalledPackages(0)` 时因系统层跨用户权限校验缺失抛出 `SecurityException: INTERACT_ACROSS_USERS`（导致 WhatsApp 注册预检报错「无法连接，请稍后重试」）的问题，TwinSpace 自动识别固件环境并无缝纳管主空间（`User 0`）官方并行包体（`com.whatsapp.w4b`），在保持 100% 官方原版签名零封号的前提下实现双账号独立并行、主副号同屏双开与桌面角标直达。

---

## 2. 跨空间通信与核心流程

### 2.1 首次激活流程（仅需一次，约 3 秒）

```mermaid
sequenceDiagram
    participant U0 as User 0 (MainActivity)
    participant SYS as ManagedProvisioning (系统向导)
    participant DAR as Managed Profile (TwinDeviceAdminReceiver)
    participant SPE as StandaloneProfileEngine

    U0->>SYS: startActivityForResult(ACTION_PROVISION_MANAGED_PROFILE)
    SYS->>SYS: 创建 Managed Profile 并复制 TwinSpace APK
    SYS->>DAR: onProfileProvisioningComplete()
    DAR->>SPE: initializeManagedProfileOwner()
    SPE->>SPE: dpm.setProfileEnabled()
    SPE->>SPE: clearUserRestriction(DISALLOW_INSTALL_APPS / UNKNOWN_SOURCES)
    SPE->>SPE: 仅在 Managed Profile 内启用 StandaloneBridgeActivity
    SPE->>SPE: dpm.addCrossProfileIntentFilter(ACTION_STANDALONE_WORK)
    SPE->>SPE: purgeSystemAppsInManagedProfile() 隐藏冗余系统图标
    SYS-->>U0: onActivityResult(RESULT_OK)
    U0->>U0: 独立引擎就绪，自动继续执行分身任务
```

### 2.2 巧妙的「单侧启用」跨空间路由设计

为了让 User 0 发出的 `im.openx.twinspace.ACTION_STANDALONE_WORK` 能够**无歧义地自动穿透到 Managed Profile**，TwinSpace 使用了一个极其干净的设计：

1. 在 `app/AndroidManifest.xml` 中，`StandaloneBridgeActivity` 默认声明为 `android:enabled="false"`。
2. 因此在 **User 0（主空间）** 中，该 Activity 处于禁用状态，不会拦截本空间的 Intent。
3. 在 **Managed Profile** 初始化时，`StandaloneProfileEngine.initializeManagedProfileOwner()` 仅在 Managed Profile 内部动态调用：
   ```java
   pm.setComponentEnabledSetting(
       new ComponentName(ctx, StandaloneBridgeActivity.class),
       PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
       PackageManager.DONT_KILL_APP
   );
   ```
   同时注册双向 `CrossProfileIntentFilter`。
4. 当 User 0 调用 `startActivityForResult(new Intent(ACTION_STANDALONE_WORK))` 时，Android 系统自动将其解析为 `com.android.internal.app.ForwardIntentToManagedProfile`，无缝路由到 Managed Profile 内的 `StandaloneBridgeActivity`！

---

## 3. 离线流式克隆原理 (`StandaloneBridgeActivity`)

当 User 0 发起克隆请求时：
1. `StandaloneProfileEngine.collectApkPaths()` 读取目标应用在 User 0 的 `publicSourceDir`（`base.apk`）及所有 `splitPublicSourceDirs`（`split_config.*.apk` 等多 ABI / 语言分包）。
2. 由于 `/data/app/.../base.apk` 对同设备所有用户具有全局可读权限（`0644`），Managed Profile 内的 `StandaloneBridgeActivity` 无需将 APK 复制到 SD 卡即可直接流式读取。
3. 执行器按以下三级优先级执行克隆：
   - **Fast Path 1**：若应用已在空间内但被隐藏，直接 `dpm.setApplicationHidden(admin, pkg, false)` 毫秒恢复。
   - **Fast Path 2**：若应用已安装且可见，直接返回就绪。
   - **Fast Path 3**：尝试 `dpm.installExistingPackage(admin, pkg)`（在 Affiliated Profile Owner / Device Owner 设备上可零拷贝静默完成）。
   - **Standard Path（Android 14–16 通用离线路径）**：创建 `PackageInstaller.Session`，流式写入 `base.apk` + 所有 `split_*.apk`，`session.commit()` 触发系统原生确认窗口，用户轻点一次「安装」即完成原版签名安装。

---

## 4. 模块职责一览

| 模块 | 路径 | 职责 |
| :--- | :--- | :--- |
| **MainActivity** | `app/src/im/openx/twinspace/MainActivity.java` | 4-Tab 现代化深色 UI、分身列表管理、应用选择、空间状态、离线智能顾问 |
| **StandaloneProfileEngine** | `app/src/im/openx/twinspace/StandaloneProfileEngine.java` | Profile Owner 生命周期管理、跨空间 Intent 调度、Quiet Mode 省电休眠、系统冗余隐藏 |
| **StandaloneBridgeActivity** | `app/src/im/openx/twinspace/StandaloneBridgeActivity.java` | 透明无闪烁跨空间执行器，负责克隆/卸载/隐藏/清理并回传结果 |
| **TwinDeviceAdminReceiver** | `app/src/im/openx/twinspace/TwinDeviceAdminReceiver.java` | `DeviceAdminReceiver` 实现，响应系统工作资料创建完成事件 |
| **TwinEngineClient** | `app/src/im/openx/twinspace/TwinEngineClient.java` | 统一抽象层：自动探测独立引擎与可选 `:29528` 助手，管理快捷方式与安全策略 |
| **ProxyLaunchActivity** | `app/src/im/openx/twinspace/ProxyLaunchActivity.java` | 桌面快捷方式启动代理，支持生物识别/隐私锁拦截后再拉起目标空间应用 |
| **UiKit** | `app/src/im/openx/twinspace/UiKit.java` | 零依赖原生 UI 组件库、深色主题 Token、圆角卡片与矢量图标绘制 |
| **TwinSpaceHelper** | `helper/src/im/openx/twinspace/helper/TwinSpaceHelper.java` | 可选 `uid=2000` 本地 HTTP 服务（`:29528`），供极客用户通过 ADB 开启多空间并发 |
