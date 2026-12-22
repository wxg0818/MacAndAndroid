# macOS 兼容性说明（骨架 — 待补充）

状态：阶段 0 占位骨架。

## 已知事实（来自 PhoneBridge README，已在 `PHONEBRIDGE_ANALYSIS.md` 中确认）

- 最低系统要求：macOS 13 及以上；PhoneBridge 官方在 macOS 26 上开发测试。
- 需要 Bluetooth 硬件。
- 需要本地网络访问权限（用于无线 adb 连接），否则会出现 "No route to host" 报错，需在系统设置中单独允许。
- 需要麦克风权限（通话音频功能）。
- Apple Silicon 优先；未在本次分析中确认 Intel Mac 的兼容情况，列为待确认项。

## 待验证项

| 验证项 | 状态 |
| --- | --- |
| 本项目目标开发/测试用 Mac 的具体 macOS 版本是否满足要求 | 尚未验证 |
| Apple Silicon 架构下的实际构建与运行 | 尚未验证（未执行构建） |
| 本地网络权限授予流程的实际体验 | 尚未验证 |
| 新增生态功能对 macOS 版本的额外要求（如 UserNotifications 某些 API 的最低版本） | 尚未评估，需在阶段 5 设计生态功能 UI 时确认 |
