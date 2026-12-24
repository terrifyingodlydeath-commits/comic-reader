import CoreGraphics
import SwiftUI

/// SwiftUI Canvas page-curl renderer driven by Rust's FoldCurlEngine (UniFFI).
/// Renders flat_poly, rev_poly (next spread underneath), and flap_poly (reflected back-of-page)
/// using exact Sutherland-Hodgman polygons computed in foldcomic-core.
struct CurlReaderView: View {
    let comic: OpenedComic
    let slots: [FfiSpreadSlot]
    @Binding var slotIndex: Int
    let isDual: Bool
    let direction: FfiReadingDirection
    let settings: FfiReaderSettings
    let paperTexture: CGImage?
    let pageAssets: [Int: PageRenderAsset]
    let onCommitSlot: (Int) -> Void
    let onCenterTap: () -> Void
    let onHapticTick: (Bool) -> Void
    let onPlayRustle: () -> Void

    @State private var engine = FoldCurlEngine()
    @State private var isBusy = false
    @State private var dragStarted = false
    @State private var lastDragTime: TimeInterval = 0
    @State private var lastDragX: CGFloat = 0
    @State private var lastDragY: CGFloat = 0
    @State private var lastSpringTimestamp: TimeInterval = 0
    @State private var frameTick = 0

    @State private var zoomScale: CGFloat = 1.0
    @State private var panOffset: CGSize = .zero
    @State private var baseZoomScale: CGFloat = 1.0
    @State private var basePanOffset: CGSize = .zero

    private let baseAspect: CGFloat = 0.667

    var body: some View {
        GeometryReader { geo in
            let fit = computeFit(size: geo.size)
            let targetZoom = CGFloat(max(ffiZoomLevel(), 1.8))

            TimelineView(.animation(paused: !isBusy)) { timeline in
                let _ = advanceSpringIfNeeded(date: timeline.date, fit: fit)
                let _ = frameTick

                Canvas { context, _ in
                    let frameW = isDual ? fit.pageW * 2 : fit.pageW
                    guard let currentSlot = slots.indices.contains(slotIndex) ? slots[slotIndex] : nil else {
                        return
                    }
                    let curlFrame = isBusy
                        ? engine.computeFrame(
                            pageW: Float(fit.pageW),
                            pageH: Float(fit.pageH),
                            isDual: isDual,
                            direction: direction
                        )
                        : nil
                    let destIdx = Int(engine.destSlotIndex())
                    let destSlot = (curlFrame != nil && slots.indices.contains(destIdx)) ? slots[destIdx] : nil

                    context.translateBy(x: fit.originX, y: fit.originY)

                    if let frame = curlFrame {
                        drawCurledFrame(
                            context: &context,
                            frame: frame,
                            currentSlot: currentSlot,
                            destSlot: destSlot,
                            pageW: fit.pageW,
                            pageH: fit.pageH,
                            frameW: frameW
                        )
                    } else {
                        drawFullSlot(context: &context, slot: currentSlot, pageW: fit.pageW, pageH: fit.pageH)
                        if isDual && settings.gutterShadow > 0 {
                            drawGutterShadow(context: &context, spineX: fit.pageW, pageH: fit.pageH, intensity: CGFloat(settings.gutterShadow / 100.0))
                        }
                    }

                    // Optional Rust-generated paper grain texture overlay
                    if settings.paperTexture, let tex = paperTexture {
                        context.drawLayer { layer in
                            layer.opacity = 0.16
                            let tw = CGFloat(tex.width)
                            let th = CGFloat(tex.height)
                            let img = Image(decorative: tex, scale: 1.0)
                            var y: CGFloat = 0
                            while y < fit.pageH {
                                var x: CGFloat = 0
                                while x < frameW {
                                    layer.draw(img, in: CGRect(x: x, y: y, width: tw, height: th))
                                    x += tw
                                }
                                y += th
                            }
                        }
                    }

                    // Scoped display warmth tint & brightness dimmer
                    let fullRect = CGRect(x: 0, y: 0, width: frameW, height: fit.pageH)
                    if settings.warmth > 0.01 {
                        context.fill(
                            Path(fullRect),
                            with: .color(Color(red: 1.0, green: 148.0 / 255.0, blue: 42.0 / 255.0).opacity(Double(settings.warmth / 100.0) * 0.28))
                        )
                    }
                    if settings.brightness < 99.5 {
                        context.fill(
                            Path(fullRect),
                            with: .color(Color.black.opacity(Double((100.0 - settings.brightness) / 100.0) * 0.72))
                        )
                    }
                }
                .scaleEffect(zoomScale)
                .offset(panOffset)
                .contentShape(Rectangle())
                .gesture(magnificationGesture)
                .simultaneousGesture(
                    SpatialTapGesture(count: 2)
                        .onEnded { value in
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) {
                                if zoomScale > 1.15 {
                                    zoomScale = 1.0
                                    panOffset = .zero
                                } else {
                                    zoomScale = targetZoom
                                    let cx = geo.size.width * 0.5
                                    let cy = geo.size.height * 0.5
                                    panOffset = CGSize(
                                        width: (cx - value.location.x) * (targetZoom - 1) * 0.55,
                                        height: (cy - value.location.y) * (targetZoom - 1) * 0.55
                                    )
                                }
                                baseZoomScale = zoomScale
                                basePanOffset = panOffset
                            }
                        }
                )
                .simultaneousGesture(
                    SpatialTapGesture(count: 1)
                        .onEnded { value in
                            handleTap(at: value.location, size: geo.size, fit: fit)
                        }
                )
                .gesture(dragGesture(fit: fit))
            }
            .background(Color.black)
            .onChange(of: slotIndex) { _ in
                zoomScale = 1.0
                panOffset = .zero
                baseZoomScale = 1.0
                basePanOffset = .zero
            }
        }
    }

    // MARK: - Gestures

    private var magnificationGesture: some Gesture {
        MagnificationGesture()
            .onChanged { val in
                let next = min(max(baseZoomScale * val, 1.0), 3.5)
                zoomScale = next
                if next <= 1.02 {
                    panOffset = .zero
                }
            }
            .onEnded { _ in
                baseZoomScale = zoomScale
                if zoomScale <= 1.05 {
                    zoomScale = 1.0
                    baseZoomScale = 1.0
                    panOffset = .zero
                    basePanOffset = .zero
                }
            }
    }

    private func dragGesture(fit: SpreadFit) -> some Gesture {
        DragGesture(minimumDistance: 10)
            .onChanged { value in
                if zoomScale > 1.05 {
                    panOffset = CGSize(
                        width: basePanOffset.width + value.translation.width,
                        height: basePanOffset.height + value.translation.height
                    )
                    return
                }

                let now = Date().timeIntervalSinceReferenceDate
                if !dragStarted {
                    let isDraggingLeft = value.translation.width < 0
                    let delta: Int32 = direction == .rtl
                        ? (isDraggingLeft ? -1 : 1)
                        : (isDraggingLeft ? 1 : -1)
                    let localY = Float(max(min(value.startLocation.y - fit.originY, fit.pageH), 0))
                    let ok = engine.beginDrag(
                        slotIndex: UInt32(slotIndex),
                        slotCount: UInt32(slots.count),
                        delta: delta,
                        grabY: localY,
                        pageW: Float(fit.pageW),
                        pageH: Float(fit.pageH),
                        isDual: isDual,
                        direction: direction
                    )
                    if ok {
                        dragStarted = true
                        isBusy = true
                        lastDragTime = now
                        lastDragX = value.location.x
                        lastDragY = value.location.y
                        lastSpringTimestamp = now
                        if settings.haptics { onHapticTick(true) }
                    }
                }

                guard dragStarted else { return }
                let dt = max(now - lastDragTime, 0.008)
                let vx = Float((value.location.x - lastDragX) / dt)
                let vy = Float((value.location.y - lastDragY) / dt)
                lastDragTime = now
                lastDragX = value.location.x
                lastDragY = value.location.y

                let tipX = Float(value.location.x - fit.originX)
                let tipY = Float(value.location.y - fit.originY)
                let crossed = engine.updateDrag(
                    tipX: tipX,
                    tipY: tipY,
                    velX: vx,
                    velY: vy,
                    pageW: Float(fit.pageW),
                    pageH: Float(fit.pageH),
                    isDual: isDual,
                    direction: direction
                )
                if crossed && settings.haptics {
                    onHapticTick(false)
                }
                frameTick &+= 1
            }
            .onEnded { _ in
                if zoomScale > 1.05 {
                    basePanOffset = panOffset
                    return
                }
                if dragStarted {
                    dragStarted = false
                    engine.releaseDrag(pageW: Float(fit.pageW), isDual: isDual, direction: direction)
                    lastSpringTimestamp = Date().timeIntervalSinceReferenceDate
                    isBusy = true
                    frameTick &+= 1
                }
            }
    }

    private func handleTap(at point: CGPoint, size: CGSize, fit: SpreadFit) {
        if zoomScale > 1.15 || !settings.edgeTapTurn {
            onCenterTap()
            return
        }
        let frac = point.x / max(size.width, 1)
        let localY = Float(max(min(point.y - fit.originY, fit.pageH), 0))
        if frac < 0.28 {
            let delta: Int32 = direction == .rtl ? 1 : -1
            triggerAnimatedTurn(delta: delta, grabY: localY, fit: fit)
        } else if frac > 0.72 {
            let delta: Int32 = direction == .rtl ? -1 : 1
            triggerAnimatedTurn(delta: delta, grabY: localY, fit: fit)
        } else {
            onCenterTap()
        }
    }

    private func triggerAnimatedTurn(delta: Int32, grabY: Float, fit: SpreadFit) {
        guard !engine.isBusy() else { return }
        let ok = engine.triggerAnimatedTurn(
            slotIndex: UInt32(slotIndex),
            slotCount: UInt32(slots.count),
            delta: delta,
            grabY: grabY,
            pageW: Float(fit.pageW),
            pageH: Float(fit.pageH),
            isDual: isDual,
            direction: direction
        )
        if ok {
            lastSpringTimestamp = Date().timeIntervalSinceReferenceDate
            isBusy = true
            frameTick &+= 1
            if settings.soundEnabled { onPlayRustle() }
        }
    }

    private func advanceSpringIfNeeded(date: Date, fit: SpreadFit) -> Int {
        guard isBusy else { return 0 }
        let now = date.timeIntervalSinceReferenceDate
        let dt = lastSpringTimestamp == 0 ? Float(0.016) : Float(min(max(now - lastSpringTimestamp, 0.001), 0.032))
        lastSpringTimestamp = now

        let res = engine.stepSpring(
            dt: dt,
            pageW: Float(fit.pageW),
            pageH: Float(fit.pageH),
            isDual: isDual,
            direction: direction
        )
        if res.crossedThreshold && settings.haptics {
            DispatchQueue.main.async { onHapticTick(true) }
        }
        if res.kind == .commit {
            let dest = Int(res.destSlotIndex)
            DispatchQueue.main.async {
                self.isBusy = false
                self.dragStarted = false
                if self.settings.soundEnabled { self.onPlayRustle() }
                self.onCommitSlot(dest)
            }
        } else if res.kind == .cancelled {
            DispatchQueue.main.async {
                self.isBusy = false
                self.dragStarted = false
            }
        }
        return 1
    }

    // MARK: - Drawing

    private struct SpreadFit {
        let originX: CGFloat
        let originY: CGFloat
        let pageW: CGFloat
        let pageH: CGFloat
    }

    private func computeFit(size: CGSize) -> SpreadFit {
        guard size.width > 0, size.height > 0 else {
            return SpreadFit(originX: 0, originY: 0, pageW: 360, pageH: 540)
        }
        let targetRatio = isDual ? baseAspect * 2 : baseAspect
        let fw: CGFloat
        let fh: CGFloat
        if size.width / size.height > targetRatio {
            fh = size.height * 0.96
            fw = fh * targetRatio
        } else {
            fw = size.width * 0.98
            fh = fw / targetRatio
        }
        let pw = isDual ? fw * 0.5 : fw
        return SpreadFit(
            originX: (size.width - fw) * 0.5,
            originY: (size.height - fh) * 0.5,
            pageW: pw,
            pageH: fh
        )
    }

    private func drawFullSlot(context: inout GraphicsContext, slot: FfiSpreadSlot, pageW: CGFloat, pageH: CGFloat) {
        if isDual {
            if let left = slot.left {
                drawPageRef(context: &context, ref: left, rect: CGRect(x: 0, y: 0, width: pageW, height: pageH))
            }
            if let right = slot.right {
                drawPageRef(context: &context, ref: right, rect: CGRect(x: pageW, y: 0, width: pageW, height: pageH))
            }
        } else if let only = slot.left {
            drawPageRef(context: &context, ref: only, rect: CGRect(x: 0, y: 0, width: pageW, height: pageH))
        }
    }

    private func drawPageRef(context: inout GraphicsContext, ref: FfiPageRef, rect: CGRect) {
        guard let asset = pageAssets[Int(ref.pageIndex)] else { return }
        let cg = asset.image
        let bw = CGFloat(cg.width)
        let bh = CGFloat(cg.height)

        var baseRect = CGRect(x: 0, y: 0, width: bw, height: bh)
        if ref.half == .left {
            baseRect = CGRect(x: 0, y: 0, width: bw * 0.5, height: bh)
        } else if ref.half == .right {
            baseRect = CGRect(x: bw * 0.5, y: 0, width: bw * 0.5, height: bh)
        }

        let crop = (settings.autoCrop && ref.half == .full) ? asset.crop : .full
        let cropRect = CGRect(
            x: baseRect.minX + baseRect.width * crop.x,
            y: baseRect.minY + baseRect.height * crop.y,
            width: max(baseRect.width * crop.w, 1),
            height: max(baseRect.height * crop.h, 1)
        )
        let imgToDraw = cg.cropping(to: cropRect) ?? cg
        let srcAspect = CGFloat(imgToDraw.width) / max(CGFloat(imgToDraw.height), 1)
        let dstAspect = rect.width / max(rect.height, 1)
        let dstRect: CGRect
        if srcAspect > dstAspect {
            let fh = rect.width / srcAspect
            dstRect = CGRect(x: rect.minX, y: rect.minY + (rect.height - fh) * 0.5, width: rect.width, height: fh)
        } else {
            let fw = rect.height * srcAspect
            dstRect = CGRect(x: rect.minX + (rect.width - fw) * 0.5, y: rect.minY, width: fw, height: rect.height)
        }

        context.draw(Image(decorative: imgToDraw, scale: 1.0), in: dstRect)
    }

    private func drawCurledFrame(
        context: inout GraphicsContext,
        frame: FfiCurlFrame,
        currentSlot: FfiSpreadSlot,
        destSlot: FfiSpreadSlot?,
        pageW: CGFloat,
        pageH: CGFloat,
        frameW: CGFloat
    ) {
        // 1. Stationary opposite page in dual mode
        if isDual {
            if frame.isRightTurn, let left = currentSlot.left {
                drawPageRef(context: &context, ref: left, rect: CGRect(x: 0, y: 0, width: pageW, height: pageH))
            } else if !frame.isRightTurn, let right = currentSlot.right {
                drawPageRef(context: &context, ref: right, rect: CGRect(x: pageW, y: 0, width: pageW, height: pageH))
            }
        }

        // 2. Flat unturned polygon
        if frame.flatPoly.count >= 3 {
            let path = buildPath(frame.flatPoly)
            context.drawLayer { layer in
                layer.clip(to: path)
                drawFullSlot(context: &layer, slot: currentSlot, pageW: pageW, pageH: pageH)
            }
        }

        // 3. Revealed destination page polygon + crease cast shadow
        if frame.revPoly.count >= 3 {
            let path = buildPath(frame.revPoly)
            context.drawLayer { layer in
                layer.clip(to: path)
                if let dest = destSlot {
                    drawFullSlot(context: &layer, slot: dest, pageW: pageW, pageH: pageH)
                }
                let mx = CGFloat(frame.creaseMid.x)
                let my = CGFloat(frame.creaseMid.y)
                let nx = CGFloat(frame.creaseNormal.x)
                let ny = CGFloat(frame.creaseNormal.y)
                let shadowLen = min(max(CGFloat(frame.maxFlapDepth) * 0.45, 18), 110)
                let alpha = Double(0.48 * (0.4 + 0.6 * frame.env))
                layer.fill(
                    Path(CGRect(x: 0, y: 0, width: frameW, height: pageH)),
                    with: .linearGradient(
                        Gradient(colors: [Color.black.opacity(alpha), .clear]),
                        startPoint: CGPoint(x: mx, y: my),
                        endPoint: CGPoint(x: mx + nx * shadowLen, y: my + ny * shadowLen)
                    )
                )
            }
        }

        // 4. Folded flap polygon with rigid reflection matrix from Rust
        if frame.flapPoly.count >= 3 {
            let path = buildPath(frame.flapPoly)
            context.drawLayer { layer in
                layer.clip(to: path)
                layer.fill(path, with: .color(Color(red: 232 / 255, green: 228 / 255, blue: 218 / 255)))

                if isDual, let dest = destSlot {
                    let backRef = frame.isRightTurn ? dest.left : dest.right
                    if let ref = backRef, let asset = pageAssets[Int(ref.pageIndex)] {
                        let refOriginX = frame.isRightTurn ? pageW * 2 : pageW
                        let mx = CGFloat(frame.creaseMid.x)
                        let my = CGFloat(frame.creaseMid.y)
                        let rx = refOriginX - mx
                        let ry = -my
                        let r00 = CGFloat(frame.r00)
                        let r01 = CGFloat(frame.r01)
                        let r10 = CGFloat(frame.r10)
                        let r11 = CGFloat(frame.r11)
                        let transform = CGAffineTransform(
                            a: -r00,
                            b: -r10,
                            c: r01,
                            d: r11,
                            tx: mx + r00 * rx + r01 * ry,
                            ty: my + r10 * rx + r11 * ry
                        )
                        layer.concatenate(transform)
                        layer.draw(Image(decorative: asset.image, scale: 1.0), in: CGRect(x: 0, y: 0, width: pageW, height: pageH))
                    }
                }
            }

            // Paper curl lighting gradient
            let mx = CGFloat(frame.creaseMid.x)
            let my = CGFloat(frame.creaseMid.y)
            let nx = CGFloat(frame.creaseNormal.x)
            let ny = CGFloat(frame.creaseNormal.y)
            let depth = max(CGFloat(frame.maxFlapDepth), 24)
            context.fill(
                path,
                with: .linearGradient(
                    Gradient(stops: [
                        .init(color: Color.black.opacity(0.25), location: 0.0),
                        .init(color: Color.white.opacity(0.16), location: 0.25),
                        .init(color: Color.black.opacity(0.11), location: 1.0),
                    ]),
                    startPoint: CGPoint(x: mx, y: my),
                    endPoint: CGPoint(x: mx - nx * depth, y: my - ny * depth)
                )
            )
        }

        if isDual && settings.gutterShadow > 0 {
            drawGutterShadow(context: &context, spineX: pageW, pageH: pageH, intensity: CGFloat(settings.gutterShadow / 100.0))
        }
    }

    private func drawGutterShadow(context: inout GraphicsContext, spineX: CGFloat, pageH: CGFloat, intensity: CGFloat) {
        let halfW = min(max(spineX * 0.09, 14), 46)
        let rect = CGRect(x: spineX - halfW, y: 0, width: halfW * 2, height: pageH)
        context.fill(
            Path(rect),
            with: .linearGradient(
                Gradient(colors: [.clear, Color.black.opacity(Double(intensity) * 0.45), .clear]),
                startPoint: CGPoint(x: rect.minX, y: 0),
                endPoint: CGPoint(x: rect.maxX, y: 0)
            )
        )
    }

    private func buildPath(_ pts: [FfiPoint2D]) -> Path {
        var path = Path()
        guard let first = pts.first else { return path }
        path.move(to: CGPoint(x: CGFloat(first.x), y: CGFloat(first.y)))
        for p in pts.dropFirst() {
            path.addLine(to: CGPoint(x: CGFloat(p.x), y: CGFloat(p.y)))
        }
        path.closeSubpath()
        return path
    }
}

/// Vertical continuous Webtoon scroll reader mode.
struct WebtoonReaderView: View {
    let pageCount: Int
    let settings: FfiReaderSettings
    let pageAssets: [Int: PageRenderAsset]
    let onAppearPage: (Int) -> Void
    let onCenterTap: () -> Void

    var body: some View {
        ZStack {
            ScrollView(.vertical, showsIndicators: false) {
                LazyVStack(spacing: 2) {
                    ForEach(0..<pageCount, id: \.self) { idx in
                        Group {
                            if let asset = pageAssets[idx] {
                                Image(decorative: asset.image, scale: 1.0)
                                    .resizable()
                                    .scaledToFit()
                                    .frame(maxWidth: .infinity)
                            } else {
                                ProgressView()
                                    .frame(maxWidth: .infinity, minHeight: 320)
                            }
                        }
                        .onAppear { onAppearPage(idx) }
                    }
                }
            }
            .background(Color.black)
            .onTapGesture { onCenterTap() }

            if settings.warmth > 0.01 {
                Color(red: 1, green: 148 / 255, blue: 42 / 255)
                    .opacity(Double(settings.warmth / 100.0) * 0.25)
                    .allowsHitTesting(false)
            }
            if settings.brightness < 99.5 {
                Color.black
                    .opacity(Double((100.0 - settings.brightness) / 100.0) * 0.7)
                    .allowsHitTesting(false)
            }
        }
    }
}
