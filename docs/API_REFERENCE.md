# TwinSpace 协议与接口参考 (API REFERENCE)

本文档定义 TwinSpace 的两套核心接口：
1. **跨空间 Intent 协议**（纯离线独立模式，User 0 ↔ Managed Profile）
2. **可选本地 HTTP JSON API**（极客扩展模式，`127.0.0.1:29528` `TwinSpaceHelper`）

---

## 一、跨空间 Intent 协议 (`ACTION_STANDALONE_WORK`)

- **Action**: `im.openx.twinspace.ACTION_STANDALONE_WORK`
- **Category**: `android.intent.category.DEFAULT`
- **方向**: User 0 `MainActivity` → 系统 `ForwardIntentToManagedProfile` → Managed Profile `StandaloneBridgeActivity`

### 请求 Extras

| Extra Key | 类型 | 必填 | 说明 |
| :--- | :--- | :---: | :--- |
| `op` | `String` | 是 | 操作类型：`clone` / `remove` / `set_hidden` / `purge_system` |
| `pkg` | `String` | 条件 | 目标应用包名（`purge_system` 除外） |
| `label` | `String` | 否 | 应用显示名称，用于 Toast 提示 |
| `apk_paths` | `ArrayList<String>` | `clone` 时必填 | User 0 采集的 `base.apk` + 所有 `split_*.apk` 绝对路径列表 |
| `hidden` | `boolean` | `set_hidden` 时必填 | `true` 隐藏分身应用，`false` 恢复显示 |

### 回调 Result (`onActivityResult`)

- `resultCode`: `Activity.RESULT_OK`（成功）或 `Activity.RESULT_CANCELED`（失败/用户取消）
- `result_ok` (`boolean`): 是否成功
- `result_msg` (`String`): 可直接展示给用户的中文结果提示

---

## 二、可选本地 HTTP API (`TwinSpaceHelper :29528`)

> 仅在通过 `./scripts/twinspace_ctl.sh start-helper` 启动可选 `uid=2000` 守护进程后生效；普通用户无需启用。

- **Base URL**: `http://127.0.0.1:29528`

| 方法 | 路径 | 参数 / Body | 说明 |
| :--- | :--- | :--- | :--- |
| `GET` | `/ping` | 无 | 健康检查，返回 `{"ok":true,"version":"..."}` |
| `GET` | `/status` | 无 | 返回所有空间（主空间 / 双开 / 工作 / 私密）状态及已安装分身列表 |
| `POST` | `/bootstrap` | 无 | 初始化并启动多开空间 |
| `POST` | `/clone` | `{"package":"com.example.app","space":"clone\|managed\|private"}` | 零拷贝克隆指定应用到目标空间 |
| `POST` | `/remove` | `{"package":"com.example.app","userId":10}` | 卸载目标空间中的指定分身 |
| `POST` | `/launch_app` | `{"package":"com.example.app","userId":10}` | 唤醒并直接启动目标空间中的应用 |
| `POST` | `/purge_system` | 无 | 批量隐藏多开空间中的冗余系统应用 |
