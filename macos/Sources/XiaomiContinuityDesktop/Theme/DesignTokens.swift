import AppKit
import SwiftUI

/// 全局视觉设计规范：匹配现代 macOS 轻量毛玻璃质感，浅色采用指定色板，深色自动回退系统语义色。
enum DesignTokens {
    static let pageBackground = Color(nsColor: NSColor(name: nil) { appearance in
        appearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
            ? NSColor(srgbRed: 0.10, green: 0.11, blue: 0.14, alpha: 1.0)
            : NSColor(srgbRed: 0xF7 / 255.0, green: 0xF9 / 255.0, blue: 0xFD / 255.0, alpha: 1.0)
    })

    static let cardSurface = Color(nsColor: NSColor(name: nil) { appearance in
        appearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
            ? NSColor(srgbRed: 0.15, green: 0.17, blue: 0.21, alpha: 0.82)
            : NSColor(srgbRed: 1.0, green: 1.0, blue: 1.0, alpha: 0.88)
    })

    static let sidebarSurface = Color(nsColor: NSColor(name: nil) { appearance in
        appearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
            ? NSColor(srgbRed: 0.12, green: 0.13, blue: 0.16, alpha: 0.96)
            : NSColor(srgbRed: 0.96, green: 0.97, blue: 0.995, alpha: 0.96)
    })

    static let primary = Color(red: 0x16 / 255.0, green: 0x77 / 255.0, blue: 0xFF / 255.0)
    static let success = Color(red: 0x20 / 255.0, green: 0xB9 / 255.0, blue: 0x78 / 255.0)
    static let warning = Color(red: 0xE9 / 255.0, green: 0x9A / 255.0, blue: 0x38 / 255.0)
    static let danger = Color(red: 0xE5 / 255.0, green: 0x48 / 255.0, blue: 0x4D / 255.0)

    static let textPrimary = Color(nsColor: NSColor(name: nil) { appearance in
        appearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
            ? NSColor.labelColor
            : NSColor(srgbRed: 0x20 / 255.0, green: 0x29 / 255.0, blue: 0x38 / 255.0, alpha: 1.0)
    })

    static let textSecondary = Color(nsColor: NSColor(name: nil) { appearance in
        appearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
            ? NSColor.secondaryLabelColor
            : NSColor(srgbRed: 0x7C / 255.0, green: 0x87 / 255.0, blue: 0x98 / 255.0, alpha: 1.0)
    })

    static let cardRadius: CGFloat = 18
    static let buttonRadius: CGFloat = 10
    static let pagePadding: CGFloat = 22
    static let cardSpacing: CGFloat = 16
}

struct GlassCard<Content: View>: View {
    var padding: CGFloat = 16
    var tint: Color? = nil
    var elevated: Bool = false
    @ViewBuilder let content: Content

    var body: some View {
        content
            .padding(padding)
            .background {
                ZStack {
                    DesignTokens.cardSurface
                    if let tint {
                        LinearGradient(
                            colors: [tint.opacity(0.08), Color.clear],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: DesignTokens.cardRadius, style: .continuous))
            }
            .overlay(
                RoundedRectangle(cornerRadius: DesignTokens.cardRadius, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.07), lineWidth: 1)
            )
            .shadow(
                color: .black.opacity(elevated ? 0.06 : 0.03),
                radius: elevated ? 12 : 6,
                x: 0,
                y: elevated ? 4 : 2
            )
    }
}

struct StatusBadge: View {
    let text: String
    let color: Color

    var body: some View {
        HStack(spacing: 6) {
            Circle()
                .fill(color)
                .frame(width: 7, height: 7)
            Text(text)
                .font(.caption.weight(.medium))
                .foregroundStyle(color)
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 5)
        .background(color.opacity(0.12), in: Capsule())
    }
}

struct PlannedTag: View {
    var text: String = "规划中"

    var body: some View {
        Text(text)
            .font(.system(size: 10, weight: .medium))
            .foregroundStyle(DesignTokens.textSecondary)
            .padding(.horizontal, 7)
            .padding(.vertical, 2)
            .background(DesignTokens.textSecondary.opacity(0.12), in: Capsule())
    }
}

enum TimeFormatters {
    static func relativeString(from date: Date, now: Date = Date()) -> String {
        let interval = now.timeIntervalSince(date)
        if interval < 60 {
            return "刚刚"
        }
        if interval < 3600 {
            return "\(Int(interval / 60)) 分钟前"
        }
        if interval < 86400 {
            return "\(Int(interval / 3600)) 小时前"
        }
        return date.formatted(date: .abbreviated, time: .shortened)
    }
}

enum BatteryVisuals {
    static func iconName(level: Int?, isCharging: Bool?) -> String {
        guard let level else { return "battery.0" }
        if isCharging == true {
            return "battery.100.bolt"
        }
        switch level {
        case 90...100: return "battery.100"
        case 65..<90: return "battery.75"
        case 40..<65: return "battery.50"
        case 15..<40: return "battery.25"
        default: return "battery.0"
        }
    }

    static func tintColor(level: Int?, isCharging: Bool?) -> Color {
        guard let level else { return DesignTokens.textSecondary }
        if isCharging == true { return DesignTokens.success }
        if level <= 15 { return DesignTokens.danger }
        if level <= 25 { return DesignTokens.warning }
        return DesignTokens.success
    }
}
