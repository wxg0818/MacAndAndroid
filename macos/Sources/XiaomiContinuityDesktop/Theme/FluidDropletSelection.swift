import SwiftUI

/// 收集流体高亮容器内各选项的精确坐标，驱动胶囊精准滑行落位。
struct FluidDropletRectPreferenceKey: PreferenceKey {
    static var defaultValue: [AnyHashable: CGRect] = [:]

    static func reduce(value: inout [AnyHashable: CGRect], nextValue: () -> [AnyHashable: CGRect]) {
        value.merge(nextValue(), uniquingKeysWith: { _, new in new })
    }
}

enum FluidDropletAxis {
    case horizontal
    case vertical
}

/// 流体高亮（Fluid Droplet Pill）核心背景层：
/// - 通过实测目标按钮的精确 CGRect，以微过冲弹簧曲线（response 0.34, dampingFraction 0.68）平滑滑行落位；
/// - 滑行途中按跨格距离触发近距/远距液滴弹性拉伸（scale + 圆角球化）与落地微挤压回弹。
struct FluidDropletBackdrop: View {
    let targetRect: CGRect?
    let axis: FluidDropletAxis
    let restingCornerRadius: CGFloat
    let stretchTrigger: Int
    let stretchDistance: Int

    @State private var scaleX: CGFloat = 1.0
    @State private var scaleY: CGFloat = 1.0
    @State private var isCapsulePhase: Bool = false
    @State private var hasAppeared: Bool = false
    @State private var animToken: Int = 0

    private var activeCornerRadius: CGFloat {
        guard let rect = targetRect else { return restingCornerRadius }
        return isCapsulePhase ? min(rect.width, rect.height) * 0.5 : restingCornerRadius
    }

    var body: some View {
        ZStack(alignment: .topLeading) {
            if let rect = targetRect, rect.width > 0, rect.height > 0 {
                ZStack {
                    DesignTokens.cardSurface
                    DesignTokens.primary.opacity(0.15)
                }
                .clipShape(RoundedRectangle(cornerRadius: activeCornerRadius, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: activeCornerRadius, style: .continuous)
                        .strokeBorder(DesignTokens.primary.opacity(0.34), lineWidth: 1)
                )
                .shadow(color: DesignTokens.primary.opacity(0.24), radius: 6, x: 0, y: 2)
                .scaleEffect(x: scaleX, y: scaleY, anchor: .center)
                .frame(width: rect.width, height: rect.height)
                .offset(x: rect.minX, y: rect.minY)
                .animation(
                    hasAppeared ? .spring(response: 0.34, dampingFraction: 0.68) : nil,
                    value: rect
                )
                .onAppear {
                    DispatchQueue.main.async {
                        hasAppeared = true
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .allowsHitTesting(false)
        .onChange(of: stretchTrigger) { _ in
            runDropletStretch(distance: stretchDistance)
        }
    }

    private func runDropletStretch(distance: Int) {
        animToken &+= 1
        let token = animToken
        let isFar = (axis == .vertical) ? (distance >= 3) : (distance >= 2)

        let midX: CGFloat
        let midY: CGFloat
        let landX: CGFloat
        let landY: CGFloat

        switch axis {
        case .horizontal:
            midX = isFar ? 1.28 : 1.16
            midY = isFar ? 0.80 : 0.86
            landX = isFar ? 0.94 : 0.95
            landY = isFar ? 1.05 : 1.04
        case .vertical:
            midX = isFar ? 0.86 : 0.92
            midY = isFar ? 1.30 : 1.16
            landX = isFar ? 1.04 : 1.03
            landY = isFar ? 0.94 : 0.95
        }

        // 阶段 1：滑行中段液滴拉伸 + 圆角球化（0 -> 125ms）
        withAnimation(.easeOut(duration: 0.125)) {
            scaleX = midX
            scaleY = midY
            isCapsulePhase = true
        }

        // 阶段 2：抵达目标轻微挤压回弹（125ms -> 245ms）
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.125) {
            guard animToken == token else { return }
            withAnimation(.easeInOut(duration: 0.12)) {
                scaleX = landX
                scaleY = landY
                isCapsulePhase = false
            }
        }

        // 阶段 3：丝滑归位贴合边界（245ms -> 340ms）
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.245) {
            guard animToken == token else { return }
            withAnimation(.spring(response: 0.22, dampingFraction: 0.78)) {
                scaleX = 1.0
                scaleY = 1.0
            }
        }
    }
}

/// 通用横向流体高亮分段控制器（替代系统生硬的 .segmented Picker）。
struct FluidSegmentedControl<Item: Hashable & Identifiable>: View {
    let items: [Item]
    @Binding var selection: Item
    let title: (Item) -> String
    var trackBackground: Color = DesignTokens.cardSurface

    @State private var itemRects: [AnyHashable: CGRect] = [:]
    @State private var stretchTrigger: Int = 0
    @State private var stretchDistance: Int = 1
    @State private var lastIndex: Int = 0
    @State private var hoveredID: AnyHashable? = nil

    private let coordSpace = "FluidSegmentedSpace"

    var body: some View {
        HStack(spacing: 2) {
            ForEach(items) { item in
                let isSelected = (item == selection)
                let key = AnyHashable(item.id)
                Button {
                    selectItem(item)
                } label: {
                    Text(title(item))
                        .font(.system(size: 12.5, weight: isSelected ? .semibold : .medium))
                        .foregroundStyle(isSelected ? DesignTokens.primary : DesignTokens.textSecondary)
                        .lineLimit(1)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .frame(maxWidth: .infinity)
                        .background {
                            if !isSelected && hoveredID == key {
                                RoundedRectangle(cornerRadius: 8, style: .continuous)
                                    .fill(Color.primary.opacity(0.05))
                            }
                        }
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .onHover { hovering in
                    hoveredID = hovering ? key : (hoveredID == key ? nil : hoveredID)
                }
                .background(
                    GeometryReader { proxy in
                        Color.clear.preference(
                            key: FluidDropletRectPreferenceKey.self,
                            value: [key: proxy.frame(in: .named(coordSpace))]
                        )
                    }
                )
            }
        }
        .padding(3)
        .background {
            ZStack {
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .fill(trackBackground)
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.09), lineWidth: 1)

                FluidDropletBackdrop(
                    targetRect: itemRects[AnyHashable(selection.id)],
                    axis: .horizontal,
                    restingCornerRadius: 8,
                    stretchTrigger: stretchTrigger,
                    stretchDistance: stretchDistance
                )
            }
        }
        .coordinateSpace(name: coordSpace)
        .onPreferenceChange(FluidDropletRectPreferenceKey.self) { rects in
            itemRects = rects
        }
        .onAppear {
            lastIndex = items.firstIndex(of: selection) ?? 0
        }
        .onChange(of: selection) { newValue in
            let newIdx = items.firstIndex(of: newValue) ?? 0
            let dist = abs(newIdx - lastIndex)
            if dist > 0 {
                stretchDistance = dist
                stretchTrigger &+= 1
                lastIndex = newIdx
            }
        }
    }

    private func selectItem(_ item: Item) {
        guard item != selection else { return }
        selection = item
    }
}
