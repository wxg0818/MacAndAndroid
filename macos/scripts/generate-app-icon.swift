#!/usr/bin/env swift
import AppKit
import CoreGraphics
import Foundation

// 生成 1024×1024 高清 MacToAndroid 图标（Mac 笔记本在前，安卓手机在后，开放式青绿流光连接环 + 端点光点）。
// 使用 macOS 原生 CoreGraphics 绘制，无外部依赖。

guard CommandLine.arguments.count >= 2 else {
    fputs("Usage: generate-app-icon.swift <output-png-path>\n", stderr)
    exit(1)
}
let outPath = CommandLine.arguments[1]

let size: CGFloat = 1024
let colorSpace = CGColorSpaceCreateDeviceRGB()
guard let ctx = CGContext(
    data: nil,
    width: Int(size),
    height: Int(size),
    bitsPerComponent: 8,
    bytesPerRow: 0,
    space: colorSpace,
    bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
) else {
    fputs("Failed to create CGContext\n", stderr)
    exit(1)
}

// 翻转坐标系使 (0,0) 在左上角，方便按 200×200 设计画布等比映射
ctx.translateBy(x: 0, y: size)
ctx.scaleBy(x: 1, y: -1)

func color(_ hex: UInt32, alpha: CGFloat = 1.0) -> CGColor {
    let r = CGFloat((hex >> 16) & 0xFF) / 255.0
    let g = CGFloat((hex >> 8) & 0xFF) / 255.0
    let b = CGFloat(hex & 0xFF) / 255.0
    return CGColor(colorSpace: colorSpace, components: [r, g, b, alpha])!
}

func drawLinearGradient(in path: CGPath, colors: [CGColor], locations: [CGFloat], start: CGPoint, end: CGPoint) {
    ctx.saveGState()
    ctx.addPath(path)
    ctx.clip()
    if let grad = CGGradient(colorsSpace: colorSpace, colors: colors as CFArray, locations: locations) {
        ctx.drawLinearGradient(grad, start: start, end: end, options: [.drawsBeforeStartLocation, .drawsAfterEndLocation])
    }
    ctx.restoreGState()
}

func drawGlowingDot(center: CGPoint, outerRadius: CGFloat, innerRadius: CGFloat, dotColor: CGColor) {
    ctx.saveGState()
    ctx.setShadow(offset: .zero, blur: outerRadius * 1.4, color: dotColor)
    ctx.setFillColor(dotColor)
    ctx.fillEllipse(in: CGRect(x: center.x - outerRadius, y: center.y - outerRadius, width: outerRadius * 2, height: outerRadius * 2))
    ctx.restoreGState()

    ctx.saveGState()
    ctx.setFillColor(color(0xFFFFFF, alpha: 0.96))
    ctx.fillEllipse(in: CGRect(x: center.x - innerRadius, y: center.y - innerRadius, width: innerRadius * 2, height: innerRadius * 2))
    ctx.restoreGState()
}

// 1. macOS 标准留白圆角方形底板（824×824 居中，圆角 185）
let plateRect = CGRect(x: 100, y: 100, width: 824, height: 824)
let platePath = CGPath(roundedRect: plateRect, cornerWidth: 185, cornerHeight: 185, transform: nil)

ctx.saveGState()
ctx.setShadow(offset: CGSize(width: 0, height: 18), blur: 34, color: color(0x0B2259, alpha: 0.22))
ctx.setFillColor(color(0xFFFFFF))
ctx.addPath(platePath)
ctx.fillPath()
ctx.restoreGState()

drawLinearGradient(
    in: platePath,
    colors: [color(0xFFFFFF), color(0xF2F7FF), color(0xDFEDFF)],
    locations: [0.0, 0.58, 1.0],
    start: CGPoint(x: 100, y: 100),
    end: CGPoint(x: 924, y: 924)
)

// 轻微顶部玻璃内描边
ctx.saveGState()
ctx.addPath(platePath)
ctx.setStrokeColor(color(0xFFFFFF, alpha: 0.85))
ctx.setLineWidth(4)
ctx.strokePath()
ctx.restoreGState()

// 将 200×200 矢量坐标映射到 824×824 底板内（带轻微 94% 安全缩放）
let scale = (824.0 / 200.0) * 0.95
let offset = (1024.0 - 200.0 * scale) / 2.0
ctx.saveGState()
ctx.translateBy(x: offset, y: offset)
ctx.scaleBy(x: scale, y: scale)

func strokeGradientArc(_ path: CGPath, lineWidth: CGFloat, withShadow: Bool) {
    let stroked = path.copy(strokingWithWidth: lineWidth, lineCap: .round, lineJoin: .round, miterLimit: 4)
    if withShadow {
        ctx.saveGState()
        ctx.setShadow(offset: CGSize(width: 0, height: 4), blur: 6, color: color(0x0B2259, alpha: 0.20))
        ctx.addPath(stroked)
        ctx.setFillColor(color(0x10B981))
        ctx.fillPath()
        ctx.restoreGState()
    }
    drawLinearGradient(
        in: stroked,
        colors: [color(0x06B6D4), color(0x10B981), color(0x34D399)],
        locations: [0.0, 0.55, 1.0],
        start: CGPoint(x: 20, y: 165),
        end: CGPoint(x: 175, y: 30)
    )
}

// 2. 后弧（开放轨迹，从手机后方绕过）
let backArc = CGMutablePath()
backArc.move(to: CGPoint(x: 62, y: 56))
backArc.addCurve(to: CGPoint(x: 168, y: 54), control1: CGPoint(x: 86, y: 24), control2: CGPoint(x: 152, y: 20))
strokeGradientArc(backArc, lineWidth: 11, withShadow: false)
drawGlowingDot(center: CGPoint(x: 168, y: 54), outerRadius: 6.5, innerRadius: 2.6, dotColor: color(0x34D399))

// 3. 后景设备：图一风格通用安卓手机（深海蓝框 + 冰青渐变屏 + 顶部极简胶囊）
ctx.saveGState()
ctx.translateBy(x: 114, y: 34)
ctx.scaleBy(x: 0.86, y: 0.86)
let phoneFrame = CGPath(roundedRect: CGRect(x: 0, y: 0, width: 60, height: 104), cornerWidth: 14, cornerHeight: 14, transform: nil)
ctx.saveGState()
ctx.setShadow(offset: CGSize(width: 0, height: 5), blur: 7, color: color(0x0B2259, alpha: 0.20))
ctx.addPath(phoneFrame)
ctx.setFillColor(color(0x133378))
ctx.fillPath()
ctx.restoreGState()

drawLinearGradient(
    in: phoneFrame,
    colors: [color(0x183C8A), color(0x0B2259)],
    locations: [0.0, 1.0],
    start: CGPoint(x: 0, y: 0),
    end: CGPoint(x: 0, y: 104)
)

let phoneScreen = CGPath(roundedRect: CGRect(x: 5, y: 5, width: 50, height: 94), cornerWidth: 10, cornerHeight: 10, transform: nil)
drawLinearGradient(
    in: phoneScreen,
    colors: [color(0x9AF4FF), color(0x6FD3FF), color(0x5A94FF)],
    locations: [0.0, 0.55, 1.0],
    start: CGPoint(x: 0, y: 5),
    end: CGPoint(x: 0, y: 99)
)

// 顶部深蓝小胶囊
let notch = CGPath(roundedRect: CGRect(x: 20, y: 5, width: 20, height: 6.5), cornerWidth: 3.2, cornerHeight: 3.2, transform: nil)
ctx.setFillColor(color(0x113375))
ctx.addPath(notch)
ctx.fillPath()

// 斜向柔光
ctx.saveGState()
ctx.addPath(phoneScreen)
ctx.clip()
let phoneGlare = CGMutablePath()
phoneGlare.move(to: CGPoint(x: 10, y: 14))
phoneGlare.addLine(to: CGPoint(x: 42, y: 14))
phoneGlare.addLine(to: CGPoint(x: 10, y: 56))
phoneGlare.closeSubpath()
ctx.setFillColor(color(0xFFFFFF, alpha: 0.22))
ctx.addPath(phoneGlare)
ctx.fillPath()
ctx.restoreGState()
ctx.restoreGState()

// 4. 前景主导设备：图二风格皇家钴蓝 Mac 笔记本（无商标，微弧底座 + 开盖凹槽高光）
ctx.saveGState()
ctx.translateBy(x: 24, y: 72)
ctx.scaleBy(x: 1.02, y: 1.02)

let lapBody = CGPath(roundedRect: CGRect(x: 8, y: 0, width: 88, height: 60), cornerWidth: 11, cornerHeight: 11, transform: nil)
let lapBase = CGMutablePath()
lapBase.move(to: CGPoint(x: 0, y: 61))
lapBase.addLine(to: CGPoint(x: 104, y: 61))
lapBase.addQuadCurve(to: CGPoint(x: 91, y: 72), control: CGPoint(x: 104, y: 72))
lapBase.addLine(to: CGPoint(x: 13, y: 72))
lapBase.addQuadCurve(to: CGPoint(x: 0, y: 61), control: CGPoint(x: 0, y: 72))
lapBase.closeSubpath()

ctx.saveGState()
ctx.setShadow(offset: CGSize(width: 0, height: 6), blur: 8, color: color(0x0B2259, alpha: 0.24))
ctx.addPath(lapBody)
ctx.addPath(lapBase)
ctx.setFillColor(color(0x1E50B5))
ctx.fillPath()
ctx.restoreGState()

drawLinearGradient(
    in: lapBody,
    colors: [color(0x255BC2), color(0x163F96)],
    locations: [0.0, 1.0],
    start: CGPoint(x: 0, y: 0),
    end: CGPoint(x: 0, y: 60)
)

let lapInner = CGPath(roundedRect: CGRect(x: 13, y: 5, width: 78, height: 50), cornerWidth: 7, cornerHeight: 7, transform: nil)
drawLinearGradient(
    in: lapInner,
    colors: [color(0x3C7BE0), color(0x1E52B8)],
    locations: [0.0, 1.0],
    start: CGPoint(x: 20, y: 5),
    end: CGPoint(x: 85, y: 55)
)

ctx.saveGState()
ctx.addPath(lapInner)
ctx.clip()
let lapGlare = CGMutablePath()
lapGlare.move(to: CGPoint(x: 17, y: 9))
lapGlare.addLine(to: CGPoint(x: 58, y: 9))
lapGlare.addLine(to: CGPoint(x: 17, y: 44))
lapGlare.closeSubpath()
ctx.setFillColor(color(0xFFFFFF, alpha: 0.16))
ctx.addPath(lapGlare)
ctx.fillPath()
ctx.restoreGState()

drawLinearGradient(
    in: lapBase,
    colors: [color(0x174099), color(0x3B82F6), color(0x174099)],
    locations: [0.0, 0.5, 1.0],
    start: CGPoint(x: 0, y: 66),
    end: CGPoint(x: 104, y: 66)
)

let baseNotch = CGPath(roundedRect: CGRect(x: 41, y: 61, width: 22, height: 3.8), cornerWidth: 1.9, cornerHeight: 1.9, transform: nil)
ctx.setFillColor(color(0xBAE6FD, alpha: 0.92))
ctx.addPath(baseNotch)
ctx.fillPath()
ctx.restoreGState()

// 5. 前弧（穿过 Mac 前下方，开放式双端点光点）
let frontArc = CGMutablePath()
frontArc.move(to: CGPoint(x: 32, y: 134))
frontArc.addCurve(to: CGPoint(x: 148, y: 142), control1: CGPoint(x: 46, y: 168), control2: CGPoint(x: 108, y: 176))
strokeGradientArc(frontArc, lineWidth: 12.5, withShadow: true)

drawGlowingDot(center: CGPoint(x: 32, y: 134), outerRadius: 5.5, innerRadius: 2.3, dotColor: color(0x38BDF8))
drawGlowingDot(center: CGPoint(x: 148, y: 142), outerRadius: 7.0, innerRadius: 2.8, dotColor: color(0x34D399))

ctx.restoreGState()

guard let cgImage = ctx.makeImage() else {
    fputs("Failed to make CGImage\n", stderr)
    exit(1)
}
let rep = NSBitmapImageRep(cgImage: cgImage)
guard let pngData = rep.representation(using: .png, properties: [:]) else {
    fputs("Failed to encode PNG\n", stderr)
    exit(1)
}
try pngData.write(to: URL(fileURLWithPath: outPath))
print("Generated icon PNG: \(outPath)")
