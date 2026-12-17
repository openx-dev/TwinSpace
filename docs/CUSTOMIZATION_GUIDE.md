# TwinSpace 二次开发定制指南 (CUSTOMIZATION GUIDE)

TwinSpace 从设计之初就面向 **极简二开**：零 Gradle 依赖、全代码可读、核心模块解耦。本指南手把手教你如何快速换皮、改包名、增删功能与定制专属分身产品。

---

## 1. 一键修改应用名、包名与品牌标识

### 1.1 修改应用名称
1. 修改 [app/AndroidManifest.xml](../app/AndroidManifest.xml)：
   - `android:label="你的应用名"`（第 21 行）
   - `TwinDeviceAdminReceiver` 的 `android:label="你的独立分身引擎"`
2. 修改 [MainActivity.java](../app/src/im/openx/twinspace/MainActivity.java) 顶部标题 `appTitle.setText("你的应用名")`。
3. 修改 [StandaloneProfileEngine.java](../app/src/im/openx/twinspace/StandaloneProfileEngine.java) 中 `dpm.setProfileName(admin, "你的独立空间名")`。

### 1.2 修改 Android 包名（例如改为 `com.example.myclone`）
1. 将目录 `app/src/im/openx/twinspace/` 移动为 `app/src/com/example/myclone/`。
2. 将目录 `helper/src/im/openx/twinspace/helper/` 移动为 `helper/src/com/example/myclone/helper/`。
3. 全局替换以下字符串：
   - `im.openx.twinspace` → `com.example.myclone`
4. 更新 [scripts/build.sh](../scripts/build.sh) 中 `R.java` 与 Java 源码路径。
5. 运行 `./scripts/build.sh` 验证 3 秒编译通过。

### 1.3 重新定制图标与品牌 Logo
修改 [scripts/generate_icons.py](../scripts/generate_icons.py) 中的渐变色值与图形参数，运行：
```bash
python3 scripts/generate_icons.py
```
即可自动生成全套 `mipmap-xxxhdpi`、`mipmap-anydpi-v26` 自适应图标与 `drawable-xxxhdpi/ic_brand_logo.png`。

---

## 2. 定制 UI 主题色与设计系统 (`UiKit.java`)

所有颜色 Token、圆角卡片、按钮样式、胶囊标签全部集中在 [app/src/im/openx/twinspace/UiKit.java](../app/src/im/openx/twinspace/UiKit.java) 顶部常量区：

```java
public static final int BG_CANVAS     = 0xFF0A0D14; // 全局深色画布背景
public static final int BG_SURFACE    = 0xFF131926; // 卡片背景
public static final int BG_ELEVATED   = 0xFF1B2336; // 浮层/弹窗背景
public static final int ACCENT_BLUE   = 0xFF4F7CFF; // 主品牌色
public static final int ACCENT_GREEN  = 0xFF28C780; // 成功/在线状态色
public static final int ACCENT_AMBER  = 0xFFF5A623; // 提醒/待激活色
```

只需修改这几个色值即可瞬间完成整套 App 换肤（如暗夜绿、极简白、赛博紫等）。

---

## 3. 自定义空间内隐藏的系统冗余应用

激活独立分身空间后，系统会默认把部分预置系统应用暴露在工作资料桌面。你可以在 [StandaloneProfileEngine.java](../app/src/im/openx/twinspace/StandaloneProfileEngine.java) 中自由增删 `REDUNDANT_SYSTEM_APPS` 数组：

```java
private static final String[] REDUNDANT_SYSTEM_APPS = new String[]{
    "com.android.browser",
    "com.android.mms",
    "com.android.dialer",
    "com.android.contacts",
    "com.android.calendar",
    "com.android.alarmclock",
    // 在此追加你需要适配的 OEM 预置应用包名（如 MIUI / ColorOS / OriginOS / StepOS 等）
};
```

> **安全提示**：切勿隐藏 `com.android.packageinstaller`、`com.android.permissioncontroller` 或 `com.android.launcher3`，否则会影响分身安装与启动。

---

## 4. 扩展新的跨空间操作指令

如果需要给独立空间新增能力（例如：批量冻结某个应用、设置空间密码策略、清除指定分身缓存、控制跨空间剪贴板等），只需 3 步：

1. **定义指令常量**：在 `StandaloneProfileEngine.java` 中新增 `OP_YOUR_ACTION` 与 `dispatchYourAction(Activity, ...)`。
2. **实现执行逻辑**：在 `StandaloneBridgeActivity.java` 的 `onCreate()` 中分支处理 `OP_YOUR_ACTION`，使用 `DevicePolicyManager` 执行后调用 `finishWith(ok, msg)`。
3. **主界面调用**：在 `MainActivity.java` 绑定按钮并在 `onActivityResult()` 中接收回执刷新 UI。

---

## 5. 接入你自己的 AI 智能顾问接口

[TwinEngineClient.java](../app/src/im/openx/twinspace/TwinEngineClient.java) 中的「智能顾问」模块默认内置**纯离线规则推理引擎**（无网也能给出微信/办公/隐私分身建议），同时预留了标准 OpenAI Chat Completions 兼容接口（默认探测 `http://127.0.0.1:18800/v1/chat/completions`）。

二开时，你可以直接将其改为自己的云端或本地大模型网关（如 Ollama / DeepSeek / OpenAI / Gemini）：
- 修改请求 URL、Authorization Bearer Token 与 `model` 字段；
- 若网络不可达，会自动降级回本地离线启发式引擎，保证 100% 可用。
