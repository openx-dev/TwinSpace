# 贡献指南 (CONTRIBUTING)

欢迎为 **双影空间 (TwinSpace)** 贡献代码、适配更多 Android 厂商 ROM 或完善文档！

## 参与方式
- **适配反馈**：在 Issue 中提交你测试过的机型、Android 版本与 ROM 名称（如 AOSP / ColorOS / HyperOS / OriginOS / StepOS 等）。
- **代码贡献**：
  1. Fork 本仓库并从 `main` 创建特性分支（如 `feat/dark-theme-toggle` 或 `fix/rom-purge-list`）。
  2. 保持零外部依赖风格，确保 `./scripts/build.sh` 可在 3 秒内无报错编译通过。
  3. 严禁提交任何私有签名文件（`*.keystore` / `*.jks`）或个人敏感信息。
  4. 提交 Pull Request 并附上清晰的变更说明与真机验证截图。

## 代码规范
- Java 代码兼容 `--release 17`，最低支持 `minSdkVersion 31`（Android 12+），推荐目标 `Android 14–16`。
- 新增跨空间指令或系统冗余清理包名时，请同步更新 `docs/API_REFERENCE.md` 或 `docs/CUSTOMIZATION_GUIDE.md`。
