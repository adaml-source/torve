package com.torve.android.ui.player;

import com.torve.data.integrations.PlexPlaybackQuality;
import com.torve.data.integrations.PlexQualityOption;
import com.torve.data.integrations.PlexQualityRequest;
import java.util.Arrays;
import java.util.Collections;

// Only the shared SDK normally constructs a plan. Keep this synthetic plan in the test APK.
final class PlexQualityFixture {
    static PlexPlaybackQuality build(String base) {
        return new PlexPlaybackQuality(2160, Arrays.asList(
            option(base, 2160, 32500, false), option(base, 1080, 10931, false),
            option(base, 720, 4000, true)));
    }

    private static PlexQualityOption option(String base, int height, int rate, boolean converted) {
        return new PlexQualityOption(height, converted, rate, Collections.emptyList(), Collections.emptyList(),
            (audio, subtitle) -> new PlexQualityRequest(base + "/" + height,
                Collections.singletonMap("X-Plex-Token", "test-only")));
    }
}
