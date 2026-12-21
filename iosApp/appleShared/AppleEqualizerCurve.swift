import Foundation

struct AppleEqualizerCurve: Codable, Equatable {
    let bands: [Double]
    let preamp: Double

    var isValid: Bool {
        bands.count == 10 && (-20...20).contains(preamp) && bands.allSatisfy { (-20...20).contains($0) }
    }

    // Measure the whole gesture from its starting curve. Even a neighbour
    // that reached a limit returns to its original gain when dragging back.
    static func adjusting(_ initial: [Double], band: Int, gain: Double, snap: Bool) -> [Double] {
        guard initial.indices.contains(band), gain.isFinite else { return initial }
        let target = min(20, max(-20, gain))
        var result = initial
        result[band] = target
        if snap {
            let change = target - initial[band]
            for index in initial.indices where index != band {
                let distance = Double(abs(index - band))
                let weight = 1 / (1 + distance * distance * distance)
                result[index] = min(20, max(-20, initial[index] + change * weight))
            }
        }
        return result
    }
}
