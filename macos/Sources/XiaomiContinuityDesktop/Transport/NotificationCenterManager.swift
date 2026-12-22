import AppKit
import Foundation
import UserNotifications

/// 统一管理 macOS 原生通知中心（`UNUserNotificationCenter`）与点击回调：
/// - 启动时绑定 delegate，确保 App 在前台时也能弹出横幅 + 声音（`willPresent`）。
/// - 发通知时在 `userInfo` 中附带 `notificationId`，点击通知或「显示」后拉起主窗口并直达完整详情弹窗。
/// - 非 `.app` 裸进程（`swift run`）下安全降级为 `osascript`，避免触发系统异常崩溃。
final class NotificationCenterManager: NSObject, UNUserNotificationCenterDelegate {
    static let shared = NotificationCenterManager()

    private let categoryId = "XIAOMI_PHONE_NOTIFICATION"
    private let copyActionId = "COPY_NOTIFICATION_TEXT"
    private let notificationIdKey = "notificationId"

    var canUseUserNotifications: Bool {
        Bundle.main.bundleURL.pathExtension == "app" && Bundle.main.bundleIdentifier != nil
    }

    private override init() {
        super.init()
    }

    func start() {
        guard canUseUserNotifications else {
            AppState.shared.setNotificationAuthStatus(.fallbackCli)
            AppLog.shared.append("当前为 swift run 裸进程运行（非 .app 包），建议改用 ./scripts/run-macos-app.sh 以启用原生通知与点击查看全文")
            return
        }

        let center = UNUserNotificationCenter.current()
        center.delegate = self

        let copyAction = UNNotificationAction(
            identifier: copyActionId,
            title: "复制内容",
            options: []
        )
        let category = UNNotificationCategory(
            identifier: categoryId,
            actions: [copyAction],
            intentIdentifiers: [],
            options: []
        )
        center.setNotificationCategories([category])

        requestAuthorizationAndRefresh()
    }

    func requestAuthorizationAndRefresh() {
        guard canUseUserNotifications else {
            AppState.shared.setNotificationAuthStatus(.fallbackCli)
            return
        }

        let center = UNUserNotificationCenter.current()
        center.requestAuthorization(options: [.alert, .sound, .badge]) { [weak self] granted, error in
            if let error {
                AppLog.shared.append("通知权限请求出错：\(error.localizedDescription)")
            } else {
                AppLog.shared.append(granted ? "系统通知权限已获得" : "系统通知权限未开启，请在 macOS 系统设置中允许通知")
            }
            self?.refreshAuthorizationStatus()
        }
    }

    func refreshAuthorizationStatus() {
        guard canUseUserNotifications else {
            AppState.shared.setNotificationAuthStatus(.fallbackCli)
            return
        }
        UNUserNotificationCenter.current().getNotificationSettings { settings in
            let status: NotificationAuthStatus
            switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral:
                status = .authorized
            case .denied:
                status = .denied
            case .notDetermined:
                status = .notDetermined
            @unknown default:
                status = .unknown
            }
            AppState.shared.setNotificationAuthStatus(status)
        }
    }

    func openSystemNotificationSettings() {
        if let url = URL(string: "x-apple.systempreferences:com.apple.preference.notifications") {
            NSWorkspace.shared.open(url)
        }
    }

    func post(item: ReceivedNotificationItem) {
        let title = item.displayTitle
        guard canUseUserNotifications else {
            postFallbackNotification(title: title, body: item.text)
            return
        }

        let content = UNMutableNotificationContent()
        content.title = title
        content.body = item.text
        content.sound = .default
        content.categoryIdentifier = categoryId
        content.userInfo = [
            notificationIdKey: item.id.uuidString,
            "fromDevice": item.fromDevice,
            "appName": item.appName ?? "",
            "title": item.title ?? "",
            "text": item.text
        ]

        let request = UNNotificationRequest(
            identifier: item.id.uuidString,
            content: content,
            trigger: nil
        )
        UNUserNotificationCenter.current().add(request) { error in
            if let error {
                AppLog.shared.append("弹出系统通知失败：\(error.localizedDescription)")
            }
        }
    }

    /// 有陌生手机请求连接时，发一条高优先提示通知，避免窗口在后台时用户错过确认。
    func postPairingAlert(phoneName: String, pairingCode: String) {
        let title = "新设备请求连接"
        let body = "\(phoneName) 请求连接（核对码 \(pairingCode)），请打开 MacToAndroid 确认。"
        guard canUseUserNotifications else {
            postFallbackNotification(title: title, body: body)
            return
        }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        let request = UNNotificationRequest(
            identifier: "pairing-\(UUID().uuidString)",
            content: content,
            trigger: nil
        )
        UNUserNotificationCenter.current().add(request) { _ in }
    }

    // MARK: - UNUserNotificationCenterDelegate

    /// 前台也强制弹出横幅、声音与通知中心列表项。
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .sound, .list])
    }

    /// 点击通知横幅或「显示」按钮时，拉起主窗口并直达该条通知的完整详情弹窗。
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let userInfo = response.notification.request.content.userInfo
        let idStr = userInfo[notificationIdKey] as? String
        let matchedItem = AppState.shared.findNotification(idString: idStr) ?? ReceivedNotificationItem(
            fromDevice: (userInfo["fromDevice"] as? String) ?? response.notification.request.content.title,
            text: (userInfo["text"] as? String) ?? response.notification.request.content.body,
            receivedAt: response.notification.date
        )

        if response.actionIdentifier == copyActionId {
            DispatchQueue.main.async {
                NSPasteboard.general.clearContents()
                NSPasteboard.general.setString(matchedItem.text, forType: .string)
                AppLog.shared.append("已从系统通知快捷复制内容")
            }
            completionHandler()
            return
        }

        DispatchQueue.main.async {
            NSApplication.shared.setActivationPolicy(.regular)
            NSApplication.shared.activate(ignoringOtherApps: true)
            if let window = NSApplication.shared.windows.first(where: { $0.canBecomeMain }) ?? NSApplication.shared.windows.first {
                window.makeKeyAndOrderFront(nil)
            }
            AppState.shared.openNotificationDetail(matchedItem)
        }
        completionHandler()
    }

    /// 非 `.app` 环境下用 AppleScript 弹出 macOS 通知，通过 argv 传参避免引号转义问题。
    private func postFallbackNotification(title: String, body: String) {
        DispatchQueue.global(qos: .userInitiated).async {
            let process = Process()
            process.executableURL = URL(fileURLWithPath: "/usr/bin/osascript")
            process.arguments = [
                "-e", "on run argv",
                "-e", "display notification (item 2 of argv) with title (item 1 of argv) sound name \"default\"",
                "-e", "end run",
                "--", title, body
            ]
            do {
                try process.run()
                process.waitUntilExit()
                if process.terminationStatus != 0 {
                    AppLog.shared.append("osascript 弹出通知失败（退出码 \(process.terminationStatus)）")
                }
            } catch {
                AppLog.shared.append("osascript 弹出通知出错：\(error.localizedDescription)")
            }
        }
    }
}
