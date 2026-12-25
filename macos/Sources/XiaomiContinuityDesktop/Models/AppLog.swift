import Foundation
import Combine

/// 简单的内存日志，驱动 SwiftUI 界面显示"发生了什么"，方便 Demo 阶段直接看到状态变化。
/// 不是正式的日志系统（正式方案见 docs/SECURITY.md 的日志脱敏要求），仅服务于本 Demo。
final class AppLog: ObservableObject {
    static let shared = AppLog()

    @Published private(set) var lines: [String] = []
    private let maxLines = 500

    private init() {}

    func append(_ text: String) {
        let timestamp = DateFormatter.localizedString(from: Date(), dateStyle: .none, timeStyle: .medium)
        DispatchQueue.main.async {
            self.lines.append("[\(timestamp)] \(text)")
            if self.lines.count > self.maxLines {
                self.lines.removeFirst(self.lines.count - self.maxLines)
            }
        }
    }

    func clear() {
        DispatchQueue.main.async {
            self.lines.removeAll()
        }
    }

    var fullText: String {
        lines.joined(separator: "\n")
    }
}
