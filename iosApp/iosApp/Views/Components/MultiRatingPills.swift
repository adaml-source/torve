import SwiftUI

struct MultiRatingPills: View {
    var imdb: Double?
    var tmdb: Double?
    var rt: Int?
    var rtAudience: Int?

    var body: some View {
        HStack(spacing: 6) {
            if let imdb = imdb {
                AppleRatingBadge(provider: "IMDB", value: String(format: "%.1f", imdb))
            }
            if let tmdb = tmdb {
                AppleRatingBadge(provider: "TMDB", value: String(format: "%.1f", tmdb))
            }
            if let rt = rt {
                AppleRatingBadge(provider: "ROTTEN_TOMATOES", value: "\(rt)%", compact: true)
            }
            if let rtAudience = rtAudience {
                AppleRatingBadge(provider: "RT_AUDIENCE", value: "\(rtAudience)%", compact: true)
            }
        }
    }

    private func rtCriticsIconName(score: Int) -> String {
        if score >= 75 { return "ic_rt_certified_fresh" }
        if score >= 60 { return "ic_rt_fresh" }
        return "ic_rt_rotten"
    }

    private func rtAudienceIconName(score: Int) -> String {
        return score >= 60 ? "ic_rt_audience_fresh" : "ic_rt_audience_rotten"
    }
}

private struct RatingPill: View {
    let label: String
    let value: String
    let color: Color

    var body: some View {
        HStack(spacing: 3) {
            AppleUIText(label)
                .font(SVFont.pill)
                .foregroundColor(color)
            Text(value)
                .font(SVFont.pill)
                .foregroundColor(SVColor.onSurface)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(color.opacity(0.15))
        .cornerRadius(6)
    }
}

private struct RatingPillWithIcon: View {
    let iconName: String
    let value: String
    let color: Color

    var body: some View {
        HStack(spacing: 3) {
            Image(iconName)
                .resizable()
                .scaledToFit()
                .frame(width: 14, height: 14)
            Text(value)
                .font(SVFont.pill)
                .foregroundColor(SVColor.onSurface)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(color.opacity(0.15))
        .cornerRadius(6)
    }
}
