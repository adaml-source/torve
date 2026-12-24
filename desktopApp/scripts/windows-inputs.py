"""Fingerprint local source OR packaged files. Neither mode certifies that one produced the other."""
import argparse
import hashlib
import json
from pathlib import Path


SOURCE_FILES = (
    "build.gradle.kts", "settings.gradle.kts", "gradlew.bat",
    "desktopApp/build.gradle.kts", "shared/build.gradle.kts",
    "gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.jar",
    "gradle/wrapper/gradle-wrapper.properties",
)
SOURCE_DIRS = (
    "desktopApp/src/main", "desktopApp/wix-resources", "shared/src/commonMain",
    "shared/src/desktopMain", "shared/src/fullProvidersMain",
)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def files_below(directory):
    files = [p for p in directory.rglob("*") if p.is_file()]
    if not files:
        raise SystemExit(f"Empty or missing required input directory {directory.name}")
    return files


def source(root):
    paths = [root / name for name in SOURCE_FILES]
    for directory in SOURCE_DIRS:
        paths.extend(files_below(root / directory))
    for optional in ("desktopApp/runtime", "gradle/gradle-daemon-jvm.properties"):
        path = root / optional
        if path.exists():
            paths.extend(files_below(path) if path.is_dir() else [path])
    return paths


def packaged(root):
    paths = files_below(root)
    if not all((root / name).is_file() for name in ("Torve.exe", "app/Torve.cfg", "app/resources/vlc/libvlc.dll")):
        raise SystemExit("Packaged launcher, configuration or VLC missing")
    for pattern in ("desktopApp*.jar", "shared-desktop*.jar", "resources/vlc/plugins/**/*.dll"):
        if not any((root / "app").glob(pattern)):
            raise SystemExit(f"Missing packaged input {pattern}")
    return paths


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--source", type=Path)
    group.add_argument("--image", type=Path)
    parser.add_argument("--installer", type=Path)
    parser.add_argument("--verify", type=Path)
    args = parser.parse_args()
    if args.installer and not args.image:
        parser.error("--installer requires --image")
    root = (args.source or args.image).resolve()
    paths = source(root) if args.source else packaged(root)
    receipt = {
        "schema": 1,
        "kind": "desktop-source" if args.source else "desktop-image",
        "sha256": {p.relative_to(root).as_posix(): digest(p) for p in sorted(paths)},
    }
    if args.installer:
        receipt["installer_sha256"] = digest(args.installer)
    if args.verify:
        if receipt != json.loads(args.verify.read_text(encoding="utf-8-sig")):
            raise SystemExit("Input fingerprint mismatch")
        print(f"Verified {len(paths)} files")
    else:
        print(json.dumps(receipt, sort_keys=True, indent=2))


if __name__ == "__main__":
    main()
