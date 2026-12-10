import Combine
import SwiftUI
import UniformTypeIdentifiers

@main
struct FerryApp: App {
    @NSApplicationDelegateAdaptor private var appDelegate: AppDelegate
    @ObservedObject private var model = FerryModel.shared

    init() {
        FerryModel.shared.start()
    }

    var body: some Scene {
        MenuBarExtra {
            MenuView(model: model)
        } label: {
            Image(systemName: model.busy == nil && model.transfers.isEmpty ? "arrow.left.arrow.right.circle" : "arrow.left.arrow.right.circle.fill")
        }
        .menuBarExtraStyle(.window)
    }
}

/// macOS can hide menu bar icons (full menu bar, or Menu Bar settings), so opening Ferry.app
/// also shows the same panel in a normal window: on launch and whenever it's opened again.
final class AppDelegate: NSObject, NSApplicationDelegate {
    private var window: NSWindow?
    private var stateWatch: AnyCancellable?
    /// What the window is sized for: the full window, or the pairing code (before or after it's ready).
    private var sizedFor: String?

    private static let width: CGFloat = 320
    /// Wider while the QR code is the main thing on screen, so it's big and quick to scan.
    static let codeWidth: CGFloat = 440
    private static let fullHeight: CGFloat = 620

    func applicationDidFinishLaunching(_ notification: Notification) {
        showWindow()
    }

    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        showWindow()
        return false
    }

    @MainActor
    private func showWindow() {
        if window == nil {
            let controller = NSHostingController(rootView: ScrollView { MenuView(model: FerryModel.shared) })
            // The window must not size itself from the content: with wrapping text the two keep
            // re-measuring each other and AppKit aborts. Fixed width, user-adjustable height, content scrolls.
            controller.sizingOptions = []
            let window = NSWindow(contentViewController: controller)
            window.title = "Ferry"
            window.styleMask = [.titled, .closable, .miniaturizable, .resizable]
            window.setContentSize(NSSize(width: Self.width, height: Self.fullHeight))
            window.isReleasedWhenClosed = false
            window.center()
            self.window = window
            fitWindow()
            // Pairing code only vs. the full window: resize when that changes.
            stateWatch = FerryModel.shared.objectWillChange
                .receive(on: RunLoop.main)
                .sink { [weak self] in self?.fitWindow() }
        }
        NSApp.activate(ignoringOtherApps: true)
        window?.makeKeyAndOrderFront(nil)
    }

    /// With only the pairing code showing, the window hugs it and can't be stretched.
    /// The full window keeps the usual height and can be resized.
    @MainActor
    private func fitWindow() {
        guard let window else { return }
        let full = FerryModel.shared.hasConnectedPhone
        let model = FerryModel.shared
        let state = full ? "full" : "code-\(model.pairingLink.isEmpty)-\(model.peers.map(\.id))-\(model.isCheckingPhones)"
        guard state != sizedFor else { return }
        sizedFor = state
        let height: CGFloat
        let width = full ? Self.width : Self.codeWidth
        if full {
            height = Self.fullHeight
            window.contentMinSize = NSSize(width: width, height: 320)
            window.contentMaxSize = NSSize(width: width, height: 2000)
        } else {
            // Measured once per change (not live), so the window and content can't keep re-sizing each other.
            let measure = NSHostingController(rootView: MenuView(model: FerryModel.shared, forceQROnly: true))
            height = ceil(measure.sizeThatFits(in: NSSize(width: width, height: 2000)).height)
            window.contentMinSize = NSSize(width: width, height: height)
            window.contentMaxSize = NSSize(width: width, height: height)
        }
        // Keep the title bar where it is; grow or shrink downwards.
        var frame = window.frame
        let newFrame = window.frameRect(forContentRect: NSRect(x: 0, y: 0, width: width, height: height))
        frame.origin.y += frame.height - newFrame.height
        frame.size = newFrame.size
        window.setFrame(frame, display: true, animate: window.isVisible)
    }
}

struct MenuView: View {
    @ObservedObject var model: FerryModel
    /// Lays out the pairing-code-only state, for measuring the window.
    var forceQROnly = false
    @State private var dropTargeted = false
    /// Only the pairing code (and a reconnect hint) is showing.
    private var codeOnly: Bool { forceQROnly || !model.hasConnectedPhone }
    @State private var showPairing = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Ferry").font(.headline)
                Spacer()
                Label(model.listening ? "Ready" : "Starting…", systemImage: model.listening ? "wifi" : "wifi.exclamationmark")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            // Until a paired phone is on this Wi-Fi, the window shows only the pairing code.
            if model.hasConnectedPhone && !forceQROnly {
                peerPicker
                actions
                dropZone
                if showPairing {
                    pairingHelp
                } else {
                    Button { showPairing = true } label: {
                        Label("Pair another phone", systemImage: "qrcode")
                    }
                    .buttonStyle(.link)
                    .font(.caption)
                }

                ForEach(model.transfers) { TransferRow(transfer: $0) }
                if let busy = model.busy, model.transfers.isEmpty {
                    HStack(spacing: 8) {
                        ProgressView().controlSize(.small)
                        Text(busy).font(.caption)
                    }
                }
                if let error = model.lastError {
                    Label(error, systemImage: "exclamationmark.triangle")
                        .font(.caption)
                        .foregroundStyle(.orange)
                        .fixedSize(horizontal: false, vertical: true)
                }

                if !model.activity.isEmpty { recent }
            } else {
                if let peer = model.targetPeer { reconnectHint(peer) }
                pairingHelp
            }

            Divider()
            HStack {
                if let peer = model.targetPeer {
                    Button("Forget \(peer.name)") { model.unpair(peer) }
                        .buttonStyle(.link)
                        .font(.caption)
                }
                Spacer()
                Button("Quit Ferry") { NSApp.terminate(nil) }
                    .keyboardShortcut("q")
                    .font(.caption)
            }
        }
        .padding(14)
        .frame(width: codeOnly ? AppDelegate.codeWidth : 320)
        // Only the change count is checked each tick; the clipboard is read when it changes.
        .onAppear { model.refreshClipboard() }
        // A phone just paired: put the QR code away again.
        .onChange(of: model.peers) { showPairing = false }
        .onReceive(Timer.publish(every: 0.5, on: .main, in: .common).autoconnect()) { _ in model.refreshClipboard() }
    }

    /// A paired phone that isn't reachable: no sending, just how to get it back.
    private func reconnectHint(_ peer: Peer) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            if model.isCheckingPhones {
                HStack(spacing: 8) {
                    ProgressView().controlSize(.small)
                    Text("Looking for \(peer.name)…").font(.subheadline.weight(.semibold))
                }
            } else {
                Label("\(peer.name) isn't reachable", systemImage: "wifi.exclamationmark")
                    .font(.subheadline.weight(.semibold))
                Text("Open Ferry on the phone and connect both to the same Wi-Fi. They reconnect by themselves.")
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 10).fill(Color.secondary.opacity(0.12)))
    }

    private var pairingHelp: some View {
        VStack(alignment: .leading, spacing: 8) {
            Label(model.hasConnectedPhone ? "Pair another phone" : model.peers.isEmpty ? "Pair your phone" : "Or pair again", systemImage: "qrcode.viewfinder")
                .font(.subheadline.weight(.semibold))
            Text("Open Ferry on your Android phone and scan this code. Both need to be on the same Wi-Fi.")
                .font(.callout)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            let link = model.pairingLink
            if link.isEmpty {
                HStack(spacing: 8) {
                    ProgressView().controlSize(.small)
                    Text("Getting ready…").font(.caption).foregroundStyle(.secondary)
                }
            } else {
                PairingQRCode(link: link)
                    .frame(width: codeOnly ? 340 : 200, height: codeOnly ? 340 : 200)
                    .frame(maxWidth: .infinity)
            }
        }
    }

    private var peerPicker: some View {
        HStack(spacing: 8) {
            Image(systemName: "smartphone")
            if model.peers.count > 1 {
                Picker("Phone", selection: $model.selectedPeerID) {
                    ForEach(model.peers) { Text($0.name).tag(Optional($0.id)) }
                }
                .labelsHidden()
            } else if let peer = model.targetPeer {
                Text(peer.name).font(.subheadline.weight(.semibold))
            }
            Spacer()
            if let peer = model.targetPeer {
                let online = model.isOnline(peer)
                Label(online ? "Connected" : "Not reachable", systemImage: online ? "checkmark.circle.fill" : "circle.dashed")
                    .font(.caption)
                    .foregroundStyle(online ? .green : .secondary)
            }
        }
    }

    private var actions: some View {
        VStack(alignment: .leading, spacing: 8) {
            ClipboardPreview(content: model.clipboard)
            Button { model.sendClipboard() } label: {
                Label("Send clipboard", systemImage: "doc.on.clipboard")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
            .disabled(model.clipboard.isEmpty)
            Button { model.chooseAndSendFiles() } label: {
                Label("Send files…", systemImage: "paperplane")
                    .frame(maxWidth: .infinity)
            }
        }
    }

    private var dropZone: some View {
        RoundedRectangle(cornerRadius: 10)
            .strokeBorder(style: StrokeStyle(lineWidth: 1.5, dash: [5]))
            .foregroundStyle(dropTargeted ? Color.accentColor : Color.secondary.opacity(0.5))
            .background(RoundedRectangle(cornerRadius: 10).fill(dropTargeted ? Color.accentColor.opacity(0.1) : .clear))
            .frame(height: 64)
            .overlay(Text("Drop files here to send").font(.callout).foregroundStyle(.secondary))
            .onDrop(of: [.fileURL], isTargeted: $dropTargeted) { providers in
                for provider in providers {
                    _ = provider.loadObject(ofClass: URL.self) { url, _ in
                        guard let url else { return }
                        Task { @MainActor in FerryModel.shared.sendFiles([url]) }
                    }
                }
                return true
            }
    }

    private var recent: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Recent").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
            ForEach(model.activity) { item in
                let copied = model.copiedActivityID == item.id
                Button {
                    model.open(item)
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: item.incoming ? "arrow.down.circle" : "arrow.up.circle")
                            .foregroundStyle(item.incoming ? .blue : .secondary)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(item.title).lineLimit(1).truncationMode(.middle)
                            if copied {
                                Label("Copied", systemImage: "checkmark").font(.caption).foregroundStyle(.secondary)
                            } else if !item.detail.isEmpty {
                                Text(item.detail).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            }
                        }
                        Spacer(minLength: 0)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                // Rows with nothing to open stay clickable (and do nothing) so they don't look disabled.
                .help(item.fileURL != nil ? "Show in Finder" : item.text != nil ? "Copy again" : "")
            }
        }
    }
}

/// One file being sent or received: name, progress bar, amount, speed and time left.
struct TransferRow: View {
    let transfer: Transfer

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Image(systemName: transfer.incoming ? "arrow.down.circle" : "arrow.up.circle")
                    .foregroundStyle(transfer.incoming ? .blue : .secondary)
                Text(transfer.name).lineLimit(1).truncationMode(.middle)
                Spacer(minLength: 4)
                if transfer.startedAt != nil {
                    Text(fraction, format: .percent.precision(.fractionLength(0)))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }
            if transfer.startedAt == nil {
                ProgressView().progressViewStyle(.linear)
            } else {
                ProgressView(value: fraction)
            }
            Text(detail)
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
        .accessibilityElement(children: .combine)
    }

    private var fraction: Double {
        transfer.total > 0 ? min(1, Double(transfer.done) / Double(transfer.total)) : 1
    }

    private var detail: String {
        let direction = transfer.incoming ? "From \(transfer.peerName)" : "To \(transfer.peerName)"
        guard let started = transfer.startedAt else { return "Waiting · \(direction)" }
        var parts = ["\(bytes(transfer.done)) of \(bytes(transfer.total))"]
        let elapsed = Date().timeIntervalSince(started)
        // Speed settles after the first moment; before that it jumps around too much to help.
        if elapsed >= 1, transfer.done > 0 {
            let speed = Double(transfer.done) / elapsed
            parts.append("\(bytes(Int64(speed)))/s")
            let left = Double(transfer.total - transfer.done) / speed
            if left >= 1 { parts.append(timeLeft(left)) }
        } else {
            parts.append(direction)
        }
        return parts.joined(separator: " · ")
    }

    private func bytes(_ count: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: count, countStyle: .file)
    }

    private func timeLeft(_ seconds: Double) -> String {
        let formatter = DateComponentsFormatter()
        formatter.unitsStyle = .abbreviated
        formatter.allowedUnits = seconds >= 60 ? [.hour, .minute] : [.second]
        formatter.maximumUnitCount = 2
        return "\(formatter.string(from: seconds.rounded(.up)) ?? "") left"
    }
}

extension ClipboardContent {
    var isEmpty: Bool {
        if case .empty = self { return true }
        return false
    }
}

/// Shows what "Send clipboard" will send.
struct ClipboardPreview: View {
    let content: ClipboardContent

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("On your clipboard").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
            Group {
                switch content {
                case .image(let image, let width, let height):
                    VStack(alignment: .leading, spacing: 6) {
                        Image(nsImage: image)
                            .resizable()
                            .aspectRatio(contentMode: .fit)
                            .frame(maxWidth: .infinity, maxHeight: 140)
                            .clipShape(RoundedRectangle(cornerRadius: 6))
                            .accessibilityLabel("Image on the clipboard")
                        caption("photo", "Image · \(width) × \(height)")
                    }
                case .text(let text):
                    VStack(alignment: .leading, spacing: 6) {
                        Text(text.trimmingCharacters(in: .whitespacesAndNewlines))
                            .font(.callout)
                            .lineLimit(4)
                            .truncationMode(.tail)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .textSelection(.enabled)
                        caption("text.alignleft", text.count == 1 ? "Text · 1 character" : "Text · \(text.count) characters")
                    }
                case .files(let urls):
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(urls.prefix(3), id: \.self) { url in
                            HStack(spacing: 6) {
                                Image(nsImage: NSWorkspace.shared.icon(forFile: url.path))
                                    .resizable()
                                    .frame(width: 18, height: 18)
                                Text(url.lastPathComponent).font(.callout).lineLimit(1).truncationMode(.middle)
                            }
                        }
                        if urls.count > 3 {
                            Text("and \(urls.count - 3) more").font(.caption).foregroundStyle(.secondary)
                        }
                        caption("doc.on.doc", urls.count == 1 ? "1 file copied in Finder" : "\(urls.count) files copied in Finder")
                    }
                case .empty:
                    Text("Nothing yet. Copy text, take a screenshot (⌃⇧⌘4), or copy files in Finder.")
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 8).fill(Color.secondary.opacity(0.12)))
        }
    }

    private func caption(_ symbol: String, _ text: String) -> some View {
        Label(text, systemImage: symbol)
            .font(.caption)
            .foregroundStyle(.secondary)
    }
}
