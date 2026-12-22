# 传输层设计（骨架 — 待阶段 2/3 填充）

状态：阶段 0 占位骨架，记录已确认事实和设计方向，具体实现留待阶段 2/3。
范围（V1.1，用户已确认）：生态功能 Transport Manager **第一版只实现 Wi-Fi（`WifiTransport`）**，不实现 USB/Tailscale。
见 `docs/ARCHITECTURE.md` 第四节。

## 一、已确认事实

PhoneBridge 的 `crates/callaudio` 已经为**电话音频/控制专用通道**实现了一套可工作的 USB/Wi-Fi/热点/Tailscale 自动选择机制（`crates/callaudio/src/network.rs`，本次分析未逐行精读其实现，但已通过 `session.rs`、README 确认其行为：自动模式优先 USB，然后 Tailscale，然后热点或已保存 Wi-Fi 地址；每种方式连接前先探测）。

根据 `docs/ARCHITECTURE.md` 的决策，**生态功能（通知/短信/剪贴板/文件）需要一套独立的传输抽象**，不与电话音频共享连接和协议，原因：

1. 电话音频对延迟敏感、容忍丢帧；生态功能对可靠性和顺序敏感、不容忍丢失。
2. 电话音频通道依赖 adb（因为依赖 adb shell 权限运行 helper）；生态功能通道面向的是一个常驻的 Companion App 进程，不需要依赖 adb，可以用标准 TCP/mTLS 或其他协议，不强制绑定 adb。

## 二、生态功能传输层设计方向（草案，待阶段 2/3 细化为可执行接口）

沿用总规范文档第五章的 `Transport` trait 设计（接口形状保留，便于未来扩展 USB/Tailscale；但第一版只需要落地其中一个实现）：

```rust
pub trait Transport {
    async fn connect(&self) -> Result<(), TransportError>;
    async fn disconnect(&self) -> Result<(), TransportError>;
    async fn send(&self, data: &[u8]) -> Result<(), TransportError>;
    async fn receive(&self) -> Result<Vec<u8>, TransportError>;
    async fn health_check(&self) -> Result<TransportStatus, TransportError>;
}
```

**第一版（当前范围）**：只实现 `WifiTransport`。具体如何发现对端、建立连接，需要在阶段 2 结合 Android Companion App 的实际网络能力（例如是否通过 mDNS 广播自身地址）确定，本文档暂不展开以避免编造未经设计评审的细节。

`UsbTransport`、`TailscaleTransport` 推迟到后续版本，当前不安排开发任务。

## 二之一、与电话能力通道的关系（不受本次范围收窄影响）

电话音频/控制通道（PhoneBridge 原有的 `crates/callaudio::network`）已经实现了 USB/Wi-Fi/热点/Tailscale 的自动选择，这部分**完全独立于本文档讨论的生态功能 Transport Manager**，不受"先做 Wi-Fi"这一范围收窄的影响，继续保持原样不动。换句话说，"先做 Wi-Fi"只是生态功能（通知/短信/剪贴板/文件）这条新通道的开发顺序安排，不代表电话能力退化为只支持 Wi-Fi。

## 三、待办

- [ ] 阶段 2：确定 Wi-Fi 场景下设备发现机制的具体协议（mDNS？自定义 UDP 广播？）。
- [ ] 阶段 2：确定 Wi-Fi 场景下的加密连接建立方式（配合 `SECURITY.md` 的配对/加密方案）。
- [ ] 阶段 3：`WifiTransport` 的可独立验证 Demo。
- [ ] （后续版本，暂不安排）USB/Tailscale 生态功能传输层的具体实现方式。
