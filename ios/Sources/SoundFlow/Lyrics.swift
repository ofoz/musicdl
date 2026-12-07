import Foundation

struct LyricLine: Identifiable, Sendable {
    let timeMs: Int64
    let text: String
    var id: String { "\(timeMs):\(text)" }
}

struct LyricDocument: Sendable {
    var lines: [LyricLine] = []
    var timed = false
    func index(at positionMs: Int64) -> Int {
        guard timed else { return -1 }
        var low = 0, high = lines.count
        while low < high {
            let middle = (low + high) / 2
            if lines[middle].timeMs <= positionMs { low = middle + 1 } else { high = middle }
        }
        return low - 1
    }
}

enum LyricParser {
    private static let timestamp = try! NSRegularExpression(pattern: #"\[(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?\]"#)
    private static let offset = try! NSRegularExpression(pattern: #"\[offset:\s*([+-]?\d+)\]"#, options: [.caseInsensitive])
    private static let wordTime = try! NSRegularExpression(pattern: #"<\d{1,3}:[0-5]\d(?:[.:]\d{1,3})?>"#)
    private static let metadata = try! NSRegularExpression(pattern: #"^\[(?:ti|ar|al|by|offset|length|re|ve):"#, options: [.caseInsensitive])

    static func parse(_ raw: String) -> LyricDocument {
        let input = raw.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\u{FEFF}", with: "")
        guard !input.isEmpty, !["null", "none"].contains(input.lowercased()) else { return LyricDocument() }
        let full = NSRange(input.startIndex..<input.endIndex, in: input)
        let offsetMs: Int64
        if let match = offset.firstMatch(in: input, range: full), let range = Range(match.range(at: 1), in: input) { offsetMs = Int64(input[range]) ?? 0 }
        else { offsetMs = 0 }
        var timed: [LyricLine] = []
        var plain: [LyricLine] = []
        for rawLine in input.components(separatedBy: .newlines) {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty, metadata.firstMatch(in: line, range: NSRange(line.startIndex..<line.endIndex, in: line)) == nil else { continue }
            let range = NSRange(line.startIndex..<line.endIndex, in: line)
            let matches = timestamp.matches(in: line, range: range)
            var text = timestamp.stringByReplacingMatches(in: line, range: range, withTemplate: "")
            text = wordTime.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..<text.endIndex, in: text), withTemplate: "")
            text = text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty else { continue }
            if matches.isEmpty { plain.append(LyricLine(timeMs: 0, text: text)); continue }
            for match in matches {
                guard let minuteRange = Range(match.range(at: 1), in: line), let secondRange = Range(match.range(at: 2), in: line) else { continue }
                let minute = Int64(line[minuteRange]) ?? 0
                let second = Int64(line[secondRange]) ?? 0
                var fraction = match.range(at: 3).location == NSNotFound ? "" : String(line[Range(match.range(at: 3), in: line)!])
                fraction = String((fraction + "000").prefix(3))
                let millis = (minute * 60_000 + second * 1_000 + (Int64(fraction) ?? 0) + offsetMs).clamped(to: 0...Int64.max)
                timed.append(LyricLine(timeMs: millis, text: text))
            }
        }
        guard !timed.isEmpty else { return LyricDocument(lines: plain) }
        let grouped = Dictionary(grouping: timed, by: \.timeMs)
        let merged = grouped.keys.sorted().map { time in
            let unique = Array(NSOrderedSet(array: grouped[time, default: []].map(\.text))) as? [String] ?? []
            return LyricLine(timeMs: time, text: unique.joined(separator: "\n"))
        }
        return LyricDocument(lines: merged, timed: true)
    }
}

private extension Comparable {
    func clamped(to range: ClosedRange<Self>) -> Self { min(max(self, range.lowerBound), range.upperBound) }
}
