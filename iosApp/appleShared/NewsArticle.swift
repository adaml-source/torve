import Foundation
import zlib

enum NewsFailure: String, Error {
    case nzb, archive, missing, login, connection, invalid
}

/// Read only filenames and message IDs. Do not fetch a DTD or expand custom XML entities.
final class NewsManifest: NSObject, XMLParserDelegate {
    private var subject = ""
    private var ids: [Int: String] = [:]
    private var number: Int?
    private var value = ""
    private var total = 0
    private var videos: [(String, [String], Int)] = []
    private var size = 0
    private var inFile = false

    static func select(_ data: Data, season: Int, episode: Int) throws -> (String, [String]) {
        guard data.count <= 16 * 1024 * 1024, !data.contains(0),
              data.range(of: Data("<!ENTITY".utf8)) == nil else { throw NewsFailure.nzb }
        let delegate = NewsManifest()
        let parser = XMLParser(data: data)
        parser.shouldResolveExternalEntities = false
        parser.delegate = delegate
        guard parser.parse(), delegate.total > 0 else { throw NewsFailure.nzb }
        let files = delegate.videos
        let matching = files.filter { file in
            guard season >= 0, episode >= 0 else { return true }
            let name = file.0.lowercased()
            let target = #"(?:s0*\#(season)e0*\#(episode)|\b0*\#(season)x0*\#(episode))(?!\d)"#
            if name.range(of: target, options: .regularExpression) != nil { return true }
            return files.count == 1 && name.range(of: #"(s\d+e\d+|\b\d+x\d+)"#, options: .regularExpression) == nil
        }
        guard let file = matching.max(by: { $0.2 < $1.2 }) else { throw NewsFailure.archive }
        return (file.0, file.1)
    }

    func parser(_ parser: XMLParser, didStartElement name: String, namespaceURI: String?,
                qualifiedName: String?, attributes: [String: String]) {
        if name == "file" {
            inFile = true
            subject = String((attributes["subject"] ?? "").prefix(2048))
            ids = [:]; size = 0
        } else if name == "segment", inFile {
            total += 1
            guard total <= 120_000, let index = Int(attributes["number"] ?? ""), (1...120_000).contains(index),
                  ids[index] == nil else { parser.abortParsing(); return }
            number = index
            value = ""
            size += min(16_777_216, max(0, Int(attributes["bytes"] ?? "") ?? 0))
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        if number != nil {
            if value.utf8.count + string.utf8.count > 510 { parser.abortParsing(); return }
            value += string
        }
    }

    func parser(_ parser: XMLParser, didEndElement name: String, namespaceURI: String?, qualifiedName: String?) {
        if name == "segment", let index = number {
            let id = value.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !id.isEmpty, id.utf8.allSatisfy({ (33...126).contains($0) && $0 != 60 && $0 != 62 }) else {
                parser.abortParsing(); return
            }
            ids[index] = id
            number = nil
        } else if name == "file" {
            inFile = false
            let parts = subject.components(separatedBy: "\"")
            let file = parts.count >= 3 ? parts[1] : subject.components(separatedBy: " yEnc").first ?? subject
            guard !ids.isEmpty, ids.count == ids.keys.max(), ids[1] != nil,
                  file.range(of: #"(?i)\.(mkv|mp4|m4v|mov|ts|m2ts|avi|webm|mpg|mpeg)$"#, options: .regularExpression) != nil,
                  file.range(of: #"(?i)(^|[^a-z0-9])(sample|trailer|preview)([^a-z0-9]|$)"#, options: .regularExpression) == nil
            else { return }
            videos.append((file, (1...ids.count).compactMap { ids[$0] }, size))
        }
    }
}

/// Decode one NNTP BODY at a time. NZB byte counts include transport encoding and
/// cannot be used for HTTP ranges. The yEnc header gives the actual file offsets.
struct NewsArticle {
    let offset: Int
    let total: Int
    let data: Data

    static func decode(_ raw: Data) throws -> NewsArticle {
        var length = 0, start = 0, end = 0
        var sawPart = false, inBody = false
        var decoded = Data()
        decoded.reserveCapacity(raw.count)
        func field(_ line: String, _ key: String) -> String? {
            let tokens = line.split(separator: " ")
            return tokens.prefix { !$0.hasPrefix("name=") }.first { $0.hasPrefix(key + "=") }
                .map { String($0.dropFirst(key.count + 1)) }
        }
        var pos = raw.startIndex
        while pos < raw.endIndex {
            guard let lf = raw[pos...].firstIndex(of: 10) else { break }
            let last = lf > pos && raw[lf - 1] == 13 ? lf - 1 : lf
            var line = raw[pos..<last]
            pos = lf + 1
            if line.starts(with: [46, 46]) { line = line.dropFirst() }
            if line.first == 61 && (line.starts(with: "=ybegin ".utf8) || line.starts(with: "=ypart ".utf8) ||
                                    line.starts(with: "=yend ".utf8)) {
                let header = String(decoding: line, as: UTF8.self)
                if header.hasPrefix("=ybegin ") {
                    guard !inBody, let size = Int(field(header, "size") ?? ""), (1...1_099_511_627_776).contains(size)
                    else { throw NewsFailure.invalid }
                    length = size; end = size; inBody = true
                } else if header.hasPrefix("=ypart ") {
                    guard inBody, !sawPart, let first = Int(field(header, "begin") ?? ""),
                          let last = Int(field(header, "end") ?? ""), first > 0, last >= first, last <= length
                    else { throw NewsFailure.invalid }
                    start = first - 1; end = last; sawPart = true
                } else {
                    guard inBody, !decoded.isEmpty, decoded.count == end - start,
                          Int(field(header, "size") ?? "") == decoded.count else { throw NewsFailure.invalid }
                    if let expected = field(header, sawPart ? "pcrc32" : "crc32") {
                        let checksum = decoded.withUnsafeBytes { crc32(0, $0.bindMemory(to: UInt8.self).baseAddress, uInt($0.count)) }
                        guard UInt32(expected, radix: 16) == UInt32(checksum) else { throw NewsFailure.invalid }
                    }
                    return NewsArticle(offset: start, total: length, data: decoded)
                }
                continue
            }
            guard inBody else { continue }
            var escaped = false
            for byte in line {
                if byte == 61 && !escaped { escaped = true; continue }
                decoded.append(byte &- (escaped ? 106 : 42))
                escaped = false
            }
            if escaped { throw NewsFailure.invalid }
        }
        throw NewsFailure.invalid
    }
}
