import AppKit
import CoreImage.CIFilterBuiltins
import SwiftUI

/// The link a phone scans to pair: who this Mac is, where to reach it, and a one-time key
/// that lets the pairing through without the "Allow" prompt (scanning the screen proves the user is here).
enum PairingLink {
    static func make(id: String, name: String, port: UInt16, key: String) -> String {
        var parts = URLComponents()
        parts.scheme = "ferry"
        parts.host = "pair"
        parts.queryItems = [
            URLQueryItem(name: "v", value: "1"),
            URLQueryItem(name: "id", value: id),
            URLQueryItem(name: "name", value: name),
            URLQueryItem(name: "hosts", value: localAddresses().joined(separator: ",")),
            URLQueryItem(name: "port", value: String(port)),
            URLQueryItem(name: "key", value: key),
        ]
        return parts.string ?? ""
    }

    /// This Mac's IPv4 addresses on Wi-Fi and Ethernet, for when the phone can't find it over Bonjour.
    static func localAddresses() -> [String] {
        var result: [String] = []
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0, let first = list else { return [] }
        defer { freeifaddrs(list) }
        for pointer in sequence(first: first, next: { $0.pointee.ifa_next }) {
            let entry = pointer.pointee
            let flags = Int32(entry.ifa_flags)
            guard let address = entry.ifa_addr, address.pointee.sa_family == UInt8(AF_INET),
                  flags & IFF_UP != 0, flags & IFF_LOOPBACK == 0,
                  String(cString: entry.ifa_name).hasPrefix("en") else { continue }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if getnameinfo(address, socklen_t(address.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) == 0 {
                result.append(String(cString: host))
            }
        }
        return result
    }
}

/// A QR code for [PairingLink], drawn crisp at any size.
struct PairingQRCode: View {
    let link: String

    var body: some View {
        Group {
            if let image = Self.render(link) {
                Image(nsImage: image)
                    .interpolation(.none)
                    .resizable()
                    .aspectRatio(1, contentMode: .fit)
            } else {
                Image(systemName: "qrcode").resizable().aspectRatio(1, contentMode: .fit).foregroundStyle(.secondary)
            }
        }
        .padding(10)
        .background(RoundedRectangle(cornerRadius: 10).fill(Color.white))
        .accessibilityLabel("Pairing QR code")
    }

    private static func render(_ text: String) -> NSImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let rep = NSCIImageRep(ciImage: output)
        let image = NSImage(size: rep.size)
        image.addRepresentation(rep)
        return image
    }
}
