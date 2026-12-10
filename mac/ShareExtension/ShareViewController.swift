import AppKit
import Network
import UniformTypeIdentifiers

/// "Share → Ferry". Hands each shared item to the Ferry app running on this Mac, which forwards it
/// to the paired phone. The extension is sandboxed, so it never sees the pairing itself.
@objc(ShareViewController)
final class ShareViewController: NSViewController {
    private enum Item {
        case file(URL)
        case data(Data, name: String)
        case text(String)
    }

    private let titleLabel = NSTextField(labelWithString: "Sending to your phone…")
    private let detailLabel = NSTextField(wrappingLabelWithString: "")
    private let spinner = NSProgressIndicator()
    /// "Cancel" while sending, "Close" once it's done or failed. Always there, so the sheet never traps Finder.
    private let closeButton = NSButton(title: "Cancel", target: nil, action: nil)
    private var work: Task<Void, Never>?
    private var openWire: Wire?

    override func loadView() {
        titleLabel.font = .boldSystemFont(ofSize: NSFont.systemFontSize)
        detailLabel.textColor = .secondaryLabelColor
        spinner.style = .spinning
        spinner.controlSize = .small
        spinner.startAnimation(nil)
        closeButton.target = self
        closeButton.action = #selector(close)
        closeButton.keyEquivalent = "\u{1b}"

        let header = NSStackView(views: [spinner, titleLabel])
        header.spacing = 8
        let stack = NSStackView(views: [header, detailLabel, closeButton])
        stack.orientation = .vertical
        stack.alignment = .leading
        stack.spacing = 8
        stack.edgeInsets = NSEdgeInsets(top: 20, left: 20, bottom: 20, right: 20)
        stack.translatesAutoresizingMaskIntoConstraints = false

        let container = NSView()
        container.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: container.leadingAnchor),
            stack.trailingAnchor.constraint(equalTo: container.trailingAnchor),
            stack.topAnchor.constraint(equalTo: container.topAnchor),
            stack.bottomAnchor.constraint(equalTo: container.bottomAnchor),
            container.widthAnchor.constraint(equalToConstant: 340),
            container.heightAnchor.constraint(greaterThanOrEqualToConstant: 120),
        ])
        // The share sheet is sized from this before layout runs. Without a real size it shows up
        // invisible, yet still blocks the window it's attached to (Finder, for one).
        container.frame = NSRect(x: 0, y: 0, width: 340, height: 120)
        view = container
        preferredContentSize = container.frame.size
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        work = Task { await run() }
    }

    @MainActor
    private func run() async {
        do {
            // Ask Ferry first, so a missing phone is reported at once instead of after the upload.
            titleLabel.stringValue = "Checking for your phone…"
            var phone = try await checkFerry()
            titleLabel.stringValue = "Sending to \(phone)…"
            let items = try await sharedItems()
            guard !items.isEmpty else { throw ShareError("There was nothing Ferry could send.") }
            for (index, item) in items.enumerated() {
                detailLabel.stringValue = items.count > 1 ? "Item \(index + 1) of \(items.count)" : ""
                phone = try await relay(item)
                titleLabel.stringValue = "Sending to \(phone)…"
            }
            spinner.stopAnimation(nil)
            spinner.isHidden = true
            titleLabel.stringValue = "Sent to \(phone)"
            detailLabel.stringValue = items.count > 1 ? "\(items.count) items" : ""
            closeButton.title = "Close"
            try? await Task.sleep(nanoseconds: 900_000_000)
            extensionContext?.completeRequest(returningItems: nil)
        } catch {
            if Task.isCancelled { return }
            spinner.stopAnimation(nil)
            spinner.isHidden = true
            titleLabel.stringValue = "Couldn't send"
            detailLabel.stringValue = error.localizedDescription
            closeButton.title = "Close"
        }
    }

    /// Stops any transfer in progress and closes the sheet.
    @objc private func close() {
        work?.cancel()
        openWire?.close()
        extensionContext?.cancelRequest(withError: NSError(domain: NSCocoaErrorDomain, code: NSUserCancelledError))
    }

    /// Asks the Ferry app which phone it would send to. Gives up after a few seconds.
    private func checkFerry() async throws -> String {
        let wire = Wire.connect(to: .hostPort(host: "127.0.0.1", port: 47820))
        let timeout = Task {
            try await Task.sleep(nanoseconds: 4_000_000_000)
            wire.close()
        }
        defer {
            timeout.cancel()
            wire.close()
        }
        do {
            try await wire.open()
            try await wire.sendHeader(["v": 1, "type": "share-check"])
            let reply = try await wire.readHeader()
            guard reply["ok"] as? Bool == true else {
                throw ShareError(reply["error"] as? String ?? "No phone is connected.")
            }
            return reply["phone"] as? String ?? "your phone"
        } catch let error as ShareError {
            throw error
        } catch {
            throw ShareError("Ferry isn't running on this Mac, or it needs updating. Open Ferry, then share again.")
        }
    }

    // MARK: - Reading what was shared

    private func sharedItems() async throws -> [Item] {
        var items: [Item] = []
        for case let extensionItem as NSExtensionItem in extensionContext?.inputItems ?? [] {
            for provider in extensionItem.attachments ?? [] {
                if let item = try await item(from: provider) { items.append(item) }
            }
        }
        return items
    }

    private func item(from provider: NSItemProvider) async throws -> Item? {
        if provider.hasItemConformingToTypeIdentifier(UTType.fileURL.identifier),
           let url = try await loadURL(provider, type: .fileURL) {
            return .file(url)
        }
        if provider.hasItemConformingToTypeIdentifier(UTType.image.identifier) {
            let loaded = try await provider.loadItem(forTypeIdentifier: UTType.image.identifier)
            if let url = loaded as? URL { return .file(url) }
            if let data = loaded as? Data { return .data(data, name: "Shared image.png") }
            if let image = loaded as? NSImage, let tiff = image.tiffRepresentation,
               let png = NSBitmapImageRep(data: tiff)?.representation(using: .png, properties: [:]) {
                return .data(png, name: "Shared image.png")
            }
        }
        if provider.hasItemConformingToTypeIdentifier(UTType.url.identifier),
           let url = try await loadURL(provider, type: .url) {
            return .text(url.absoluteString)
        }
        if provider.hasItemConformingToTypeIdentifier(UTType.plainText.identifier) {
            let loaded = try await provider.loadItem(forTypeIdentifier: UTType.plainText.identifier)
            if let text = loaded as? String { return .text(text) }
            if let data = loaded as? Data { return .text(String(decoding: data, as: UTF8.self)) }
        }
        return nil
    }

    private func loadURL(_ provider: NSItemProvider, type: UTType) async throws -> URL? {
        let loaded = try await provider.loadItem(forTypeIdentifier: type.identifier)
        if let url = loaded as? URL { return url }
        if let data = loaded as? Data { return URL(dataRepresentation: data, relativeTo: nil) }
        return nil
    }

    // MARK: - Handing over to the Ferry app

    /// Returns the phone's name once the Ferry app has delivered the item.
    private func relay(_ item: Item) async throws -> String {
        let wire = Wire.connect(to: .hostPort(host: "127.0.0.1", port: 47820))
        openWire = wire
        defer {
            wire.close()
            openWire = nil
        }
        do {
            try await wire.open()
        } catch {
            throw ShareError("Ferry isn't running on this Mac. Open Ferry, then share again.")
        }

        switch item {
        case .text(let text):
            let data = Data(text.utf8)
            try await wire.sendHeader(["v": 1, "type": "share", "kind": "text", "size": data.count])
            try await wire.send(data)
        case .data(let data, let name):
            try await wire.sendHeader(["v": 1, "type": "share", "kind": "file", "name": name, "size": data.count])
            try await wire.send(data)
        case .file(let url):
            if url.hasDirectoryPath { throw ShareError("Folders can't be sent yet. Share the files inside instead.") }
            let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            try await wire.sendHeader(["v": 1, "type": "share", "kind": "file", "name": url.lastPathComponent, "size": size])
            let handle = try FileHandle(forReadingFrom: url)
            defer { try? handle.close() }
            while let chunk = try handle.read(upToCount: 256 * 1024), !chunk.isEmpty {
                try Task.checkCancellation()
                try await wire.send(chunk)
            }
        }

        let reply = try await wire.readHeader()
        guard reply["ok"] as? Bool == true else {
            throw ShareError(reply["error"] as? String ?? "Ferry couldn't send that.")
        }
        return reply["phone"] as? String ?? "your phone"
    }
}

private struct ShareError: LocalizedError {
    let errorDescription: String?
    init(_ message: String) { errorDescription = message }
}
