"""Verify that the import messages from the shared model reach Apple localization tables."""
from pathlib import Path
import re
import sys

root = Path(__file__).resolve().parents[2]
shared = root / "shared/src/commonMain/kotlin/com/torve/presentation"
model = (shared / "channels/ChannelsViewModel.kt").read_text(encoding="utf-8")
errors = (shared / "error/UserFacingError.kt").read_text(encoding="utf-8")
phone = (root / "iosApp/iosApp/Views/Channels/ChannelsScreen.swift").read_text(encoding="utf-8")
tv = (root / "iosApp/tvOSApp/TVSourceSettings.swift").read_text(encoding="utf-8")
tables = sorted((root / "iosApp/appleShared/Resources").glob("*.lproj/Localizable.strings"))
checks = {
    "seven languages": len(tables) == 7,
    "iOS visible and spoken message": "AppleUILabel(error," in phone
        and '.accessibilityLabel(error).accessibilityIdentifier("playlist.error")' not in phone,
    "tvOS visible message": "AppleUIText(error)" in tv,
}
for key in ["error_playlist_invalid", "error_playlist_too_large"]:
    constant = key.removeprefix("error_").upper()
    checks[constant] = f'{constant}("{key}")' in errors and f'{constant}.defaultMessage()' in model
    sentence = re.search(r'"' + key + r'" to "([^"]+)"', errors)[1]
    for path in tables:
        values = re.findall(r'^"' + re.escape(sentence) + r'" = "([^"]+)";$',
                            path.read_text(encoding="utf-8"), flags=re.M)
        checks[path.parent.name + " " + key] = (
            len(values) == 1 and (values[0] == sentence) == (path.parent.name == "en.lproj")
        )
for name, passed in checks.items():
    print("PASS" if passed else "FAIL", name)
print("passed", sum(checks.values()), "failed", len(checks) - sum(checks.values()), "total", len(checks))
sys.exit(int(not all(checks.values())))
