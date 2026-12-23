import AppKit
import ContinuityBridgeCore
import SwiftUI

/// Renders the unified ContinuityBridge interlocking-rings brand mark as a crisp
/// macOS template menu bar image (`isTemplate = true` adapts automatically to light/dark menu bars).
enum MenuBarBrandIcon {
    static func image(connected: Bool, beaming: Bool) -> NSImage {
        let size = NSSize(width: 22, height: 18)
        let img = NSImage(size: size, flipped: false) { rect in
            guard let ctx = NSGraphicsContext.current?.cgContext else { return false }
            ctx.setAllowsAntialiasing(true)
            ctx.setShouldAntialias(true)

            let cy = rect.midY
            let offset: CGFloat = 3.6
            let radius: CGFloat = 5.1
            let strokeW: CGFloat = 1.85
            let leftCenter = CGPoint(x: rect.midX - offset, y: cy)
            let rightCenter = CGPoint(x: rect.midX + offset, y: cy)

            let alpha: CGFloat = connected ? 1.0 : 0.62
            let strokeColor = NSColor.black.withAlphaComponent(alpha).cgColor

            ctx.beginTransparencyLayer(auxiliaryInfo: nil)

            // Left ring
            ctx.setLineWidth(strokeW)
            ctx.setStrokeColor(strokeColor)
            ctx.addArc(center: leftCenter, radius: radius, startAngle: 0, endAngle: .pi * 2, clockwise: false)
            ctx.strokePath()

            // Top weave cutout
            ctx.saveGState()
            ctx.clip(to: CGRect(x: 0, y: cy, width: rect.width, height: rect.height / 2))
            ctx.setBlendMode(.clear)
            ctx.setLineWidth(strokeW * 1.65)
            ctx.setLineCap(.butt)
            ctx.addArc(center: rightCenter, radius: radius, startAngle: .pi * 0.52, endAngle: .pi * 1.0, clockwise: false)
            ctx.strokePath()
            ctx.restoreGState()

            // Right ring
            ctx.setLineWidth(strokeW)
            ctx.setStrokeColor(strokeColor)
            ctx.addArc(center: rightCenter, radius: radius, startAngle: 0, endAngle: .pi * 2, clockwise: false)
            ctx.strokePath()

            // Bottom weave cutout + left ring over right ring
            ctx.saveGState()
            ctx.clip(to: CGRect(x: 0, y: 0, width: rect.width, height: rect.height / 2))
            ctx.setBlendMode(.clear)
            ctx.setLineWidth(strokeW * 1.65)
            ctx.setLineCap(.butt)
            ctx.addArc(center: leftCenter, radius: radius, startAngle: -.pi * 0.50, endAngle: 0, clockwise: false)
            ctx.strokePath()

            ctx.setBlendMode(.normal)
            ctx.setLineWidth(strokeW)
            ctx.setStrokeColor(strokeColor)
            ctx.addArc(center: leftCenter, radius: radius, startAngle: -.pi * 0.55, endAngle: 0.05, clockwise: false)
            ctx.strokePath()
            ctx.restoreGState()

            // Center signal node when connected or beaming hotspot
            if connected || beaming {
                let dotR: CGFloat = beaming ? 1.85 : 1.25
                ctx.setFillColor(NSColor.black.cgColor)
                ctx.fillEllipse(in: CGRect(x: rect.midX - dotR, y: cy - dotR, width: dotR * 2, height: dotR * 2))
            }

            ctx.endTransparencyLayer()
            return true
        }
        img.isTemplate = true
        return img
    }
}

@main
struct ContinuityBridgeApp: App {
    @StateObject private var coordinator = BridgeCoordinator()

    var body: some Scene {
        MenuBarExtra {
            MenuBarView(coordinator: coordinator)
        } label: {
            Image(nsImage: MenuBarBrandIcon.image(
                connected: coordinator.isConnected,
                beaming: coordinator.isHotspotActive
            ))
            .accessibilityLabel("ContinuityBridge")
        }
        .menuBarExtraStyle(.window)
    }
}
