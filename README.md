# 双影空间 (TwinSpace)

<p align="center">
  <img src="app/res/drawable-xxxhdpi/ic_brand_logo.png" width="96" height="96" alt="TwinSpace Logo" />
</p>

<p align="center">
  <b>零 Root · 零电脑 · 零魔改签名的 Android 14–16 原生多空间应用分身引擎</b><br/>
  Pure Android Managed Profile Owner + Optional Multi-Space Orchestrator · Zero Gradle · 3-Second Build
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-14%20%7C%2015%20%7C%2016-3DDC84?logo=android&logoColor=white" alt="Android 14-16" />
  <img src="https://img.shields.io/badge/Root-Not%20Required-blue" alt="No Root" />
  <img src="https://img.shields.io/badge/Mode-100%25%20Standalone%20Offline-success" alt="Standalone Offline" />
  <img src="https://img.shields.io/badge/Build-Zero%20Gradle%20(3s)-orange" alt="Zero Gradle" />
  <img src="https://img.shields.io/badge/License-MIT-brightgreen" alt="MIT License" />
</p>

---

> **独立开源声明 / Disclaimer**  
> 本项目（**双影空间 / TwinSpace**，包名 `im.openx.twinspace`）是由社区维护的独立开源项目，与任何手机厂商或操作系统官方均无隶属关系。本项目仅调用 Android 系统公开标准 API（`DevicePolicyManager` / `PackageInstaller` / `LauncherApps`），**不修改目标应用 APK 签名、不注入 Hook/Xposed 代码、不绕过系统安全机制**。

---

## 核心特性

- **100% 独立离线运行（零电脑 / 零 Wi-Fi / 零 ADB / 零 Root）**：基于 Android 原生 **Managed Profile Owner（工作资料管理员）** 架构，首次激活后重启手机永久生效，随时随地一键离线克隆微信、小红书、WhatsApp 等应用（完整支持 `base.apk` + 多 `split_*.apk`）。
- **端侧免电脑多空间自举（v3.2+）**：APK 内嵌轻量级 `TwinSpaceHelper (:29528)`，支持开机与冷启动零弹窗端侧自举，直接解锁 **应用双开（共享相册与通讯录，最适合小红书发图与 WhatsApp 匹配联系人）**、**工作空间（公私隔离一键免打扰）** 与 **隐私空间（独立密码上锁隐身）**。
- **原生级安全零封号风险**：依托 Android 系统级多用户隔离机制，独立数据目录、独立权限、独立通知与剪贴板策略，绝不二次打包或篡改微信等应用的原始签名。
- **桌面快捷方式 & 隐私锁**：支持将分身应用一键固定到系统主桌面，并支持跨空间安全锁与待机省电休眠（Quiet Mode）。
- **纯净空间治理**：激活独立空间时自动隐藏冗余系统应用图标（如重复的图库、日历、计算器、浏览器等），保持桌面清爽。
- **可选极客多开扩展（三开 / 四开）**：内置轻量级 `uid=2000` 本地桥接守护进程 `TwinSpaceHelper (:29528)`，有 ADB 条件的极客用户可进一步解锁多空间并发调度。
- **极简零 Gradle 构建（3 秒出包）**：纯 Java + Android SDK 原生工具链（`aapt2` + `d8` + `zipalign` + `apksigner`），无第三方依赖冲突，非常适合快速二次开发与定制。

---

## 实机界面预览

| 我的分身（主页） | 添加应用分身 | 空间管理与纯净保护 |
| :---: | :---: | :---: |
| <img src="assets/screenshots/01_home_spaces.png" width="240" /> | <img src="assets/screenshots/02_add_clone.png" width="240" /> | <img src="assets/screenshots/03_space_manager.png" width="240" /> |

---

## 技术架构概览

```mermaid
flowchart LR
    subgraph U0["User 0 (主空间)"]
        MA["MainActivity\n双影空间主界面"]
        SPE["StandaloneProfileEngine\n跨空间路由与探测"]
        TEC["TwinEngineClient\n双引擎混合客户端"]
    end

    subgraph SYS["Android 14–16 系统层"]
        DPM["DevicePolicyManager\nManaged Profile Provisioning"]
        FWD["ForwardIntentToManagedProfile\n系统跨空间 Intent 转发"]
        PI["PackageInstaller\n原生 APK 流式安装"]
    end

    subgraph MP["Managed Profile (独立分身空间)"]
        DAR["TwinDeviceAdminReceiver\nProfile Owner 管理员"]
        SBA["StandaloneBridgeActivity\n离线分身执行器"]
        CLONE["目标分身应用\n独立数据/原版签名"]
    end

    MA --> TEC
    TEC --> SPE
    SPE -- "首次激活 (仅1次)" --> DPM
    DPM --> DAR
    SPE -- "ACTION_STANDALONE_WORK" --> FWD
    FWD --> SBA
    SBA --> PI
    PI --> CLONE
```

更多底层原理详见：[架构设计文档 (docs/ARCHITECTURE.md)](docs/ARCHITECTURE.md)。

---

## 快速开始

### 方式一：直接安装使用（普通用户）

1. 前往 [Releases](../../releases) 下载最新签名版 `TwinSpace.apk`（或自行按方式二编译）。
2. 在 Android 14–16 手机上安装并打开 **双影空间**。
3. 切换至 **添加分身**，点击任意应用右侧的「创建分身」：
   - 首次使用会提示激活「独立分身引擎」，点击「立即激活」并按系统向导完成一次授权（约 3 秒，重启手机永久有效）；
   - 激活后自动流式安装到独立分身空间，在系统弹出的安装确认窗口点一下「安装」即可完成。

### 方式二：从源码编译（开发者 / 二开）

**环境要求**：
- JDK 17+
- Android SDK（任意 `build-tools` 与 `platforms/android-34+`，推荐 API 35/36）
- Python 3 + Pillow（仅在重新生成图标时需要）

```bash
# 1. 克隆仓库
git clone https://github.com/openx-dev/TwinSpace.git
cd TwinSpace

# 2. 一键编译并签名（自动识别 ANDROID_HOME / macOS / Linux SDK，约 3 秒）
./scripts/build.sh

# 输出产物：
#   dist/TwinSpace.apk              — 独立可安装 APK（v2/v3 签名）
#   dist/twinspace_helper.dex.jar   — 可选 ADB 多空间扩展守护进程

# 3. 安装到已连接的手机
adb install -r dist/TwinSpace.apk
```

---

## 项目目录结构

```text
TwinSpace/
├── app/
│   ├── AndroidManifest.xml                  # 清单声明（Profile Owner、跨空间桥接、快捷方式代理）
│   ├── res/                                 # 自适应图标、品牌 Logo、Device Admin 策略 XML
│   └── src/im/openx/twinspace/
│       ├── MainActivity.java                # 主界面（我的分身 / 添加分身 / 空间管理 / 智能顾问）
│       ├── OnDeviceHelperBootstrapper.java  # 端侧免电脑零弹窗 TwinSpaceHelper 自举与热升级器
│       ├── BootReceiver.java                # 开机与升级自动初始化接收器
│       ├── ProvisioningActivity.java        # Android 12–16 工作资料合规激活处理器
│       ├── StandaloneProfileEngine.java     # 独立分身引擎（Managed Profile 激活、跨空间调度、系统冗余清理）
│       ├── StandaloneBridgeActivity.java    # 独立空间内执行器（流式克隆、卸载、隐藏/恢复）
│       ├── TwinDeviceAdminReceiver.java     # Profile Owner 回调接收器
│       ├── TwinEngineClient.java            # 混合客户端（自动协同 :29528 多空间与独立 Profile Owner）
│       ├── ProxyLaunchActivity.java         # 桌面快捷方式跨空间直达与安全锁代理
│       └── UiKit.java                       # 零依赖原生设计系统、主题色板与矢量绘制工具
├── helper/
│   └── src/im/openx/twinspace/helper/
│       └── TwinSpaceHelper.java             # 可选 uid=2000 HTTP 守护进程（:29528，支持三开/四开）
├── scripts/
│   ├── build.sh                             # 零 Gradle 一键编译签名脚本（支持自定义 Keystore）
│   ├── generate_icons.py                    # 自适应图标与品牌 Logo 程序化生成脚本
│   └── twinspace_ctl.sh                     # 可选 ADB 命令行控制脚本
├── docs/
│   ├── ARCHITECTURE.md                      # 深度架构与跨空间通信原理
│   ├── DEVELOPMENT.md                       # 开发环境搭建、调试、Logcat 排错与发布签名指南
│   ├── CUSTOMIZATION_GUIDE.md               # 二次开发定制全指南（换皮、改包名、自定义空间与规则）
│   └── API_REFERENCE.md                     # 跨空间 Intent 协议与可选 :29528 HTTP API 参考
└── assets/screenshots/                      # 真机 UI 截图
```

---

## 详细开发与二开文档

| 文档 | 内容说明 |
| :--- | :--- |
| [ARCHITECTURE.md](docs/ARCHITECTURE.md) | Managed Profile Owner 机制、跨空间 Intent 路由、Android 14–16 兼容性与双引擎协同原理 |
| [DEVELOPMENT.md](docs/DEVELOPMENT.md) | macOS/Linux SDK 配置、3 秒编译、自定义发布密钥签名、Logcat 调试与真机测试清单 |
| [CUSTOMIZATION_GUIDE.md](docs/CUSTOMIZATION_GUIDE.md) | **二次开发实战手册**：修改应用名/包名、定制深色/浅色主题、自定义冗余清理白名单、接入自定义 AI 顾问 |
| [API_REFERENCE.md](docs/API_REFERENCE.md) | `ACTION_STANDALONE_WORK` 跨空间 Intent 协议与可选 `:29528` 本地 HTTP JSON 接口文档 |
| [CONTRIBUTING.md](CONTRIBUTING.md) | 贡献规范、代码风格与 PR 提交指引 |
| [CHANGELOG.md](CHANGELOG.md) | 版本更新日志 |

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源，欢迎自由使用、学习、二次开发与分发。
