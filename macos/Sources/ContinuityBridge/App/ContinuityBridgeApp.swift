import AppKit
import ContinuityBridgeCore
import SwiftUI

/// Renders the canonical Continuity interlocking-rings brand mark as a crisp
/// macOS template menu bar image (`isTemplate = true` adapts automatically to light/dark menu bars).
/// Uses exact open-arc weave math in y-down coordinates (`flipped: true`), zero opaque cutout patches.
enum MenuBarBrandIcon {
    static func image(connected: Bool, beaming: Bool) -> NSImage {
        let size = NSSize(width: 22, height: 18)
        let img = NSImage(size: size, flipped: true) { rect in
            guard let ctx = NSGraphicsContext.current?.cgContext else { return false }
            ctx.setAllowsAntialiasing(true)
            ctx.setShouldAntialias(true)

            let cx = rect.midX
            let cy = rect.midY
            let r: CGFloat = 5.3
            let offset: CGFloat = 3.07 // 0.58 * R
            let strokeW: CGFloat = 1.64 // 0.31 * R
            let gapRad: CGFloat = 25.0 * .pi / 180.0
            let leftCenter = CGPoint(x: cx - offset, y: cy)
            let rightCenter = CGPoint(x: cx + offset, y: cy)

            let alpha: CGFloat = connected ? 1.0 : 0.55
            let ink = NSColor.black.withAlphaComponent(alpha).cgColor

            ctx.setLineWidth(strokeW)
            ctx.setLineCap(.butt)
            ctx.setStrokeColor(ink)

            // Left ring (Mac) — gap centered at top intersection (-54.5° in y-down)
            // In flipped CoreGraphics y-down coordinates, clockwise: false sweeps increasing angles.
            let topIntersect: CGFloat = -54.5 * .pi / 180.0
            ctx.addArc(
                center: leftCenter,
                radius: r,
                startAngle: topIntersect + gapRad,
                endAngle: topIntersect + 2.0 * .pi - gapRad,
                clockwise: false
            )
            ctx.strokePath()

            // Right ring (Phone) — gap centered at bottom intersection (+125.5° in y-down)
            let bottomIntersect: CGFloat = 125.5 * .pi / 180.0
            ctx.addArc(
                center: rightCenter,
                radius: r,
                startAngle: bottomIntersect + gapRad,
                endAngle: bottomIntersect + 2.0 * .pi - gapRad,
                clockwise: false
            )
            ctx.strokePath()

            // Center signal node when connected or beaming hotspot
            if connected || beaming {
                let dotR: CGFloat = beaming ? 1.55 : 1.05
                ctx.setFillColor(ink)
                ctx.fillEllipse(in: CGRect(x: cx - dotR, y: cy - dotR, width: dotR * 2, height: dotR * 2))
            }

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
            .accessibilityLabel("Continuity")
        }
        .menuBarExtraStyle(.window)
    }
}
