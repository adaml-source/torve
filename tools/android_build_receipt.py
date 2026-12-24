"""Read-only, offline receipt for a Torve release AAB/APK (Python 3.10+, JDK 17+).

python tools/android_build_receipt.py --artifact app.aab --variant googleTvRelease --output receipt.json
Pass --expected retained.json instead of --output to compare a retained receipt.
Use --source-root to identify the release checkout, defaulting to this checkout.
AAB dependencies come directly from the signed bundle. Pass --sdk-dependencies
only for the matching variant's AGP sdkDependencies.txt collected during that
exact build. A supplied APK graph is an external input, never certified as
embedded. Missing APK graph gives a partial inventory and nonzero exit.
This complements release provenance, metadata presence and series-page checks.
It neither establishes a trusted publisher nor asserts a clean release tree.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile, BadZipFile
import sys

TOOLS = Path(__file__).resolve().parent
VARIANTS = {"googleMobileRelease": ("com.torve.app", 1),
            "googleTvRelease": ("com.torve.app", 2),
            "amazonTvRelease": ("com.torve.app.amazon", 2)}


def run(command, cwd=None):
    return subprocess.run(command, cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                          check=True, timeout=120).stdout


def inspect_artifact(path, sdk_dependencies):
    cache = Path(os.getenv("GRADLE_USER_HOME", Path.home()/".gradle"))/"caches/modules-2/files-2.1"
    coordinates = ("com.android.tools.build/gradle/9.0.1", "com.android.tools.build/apksig/9.0.1",
                   "com.android.tools.build/aapt2-proto/9.0.1-14304508",
                   "com.google.protobuf/protobuf-java/3.25.5", "com.google.code.gson/gson/2.11.0")
    jars = []
    for component in coordinates:
        _, name, version = component.split("/")
        matches = list((cache/component).glob(f"*/{name}-{version}.jar"))
        if len(matches) != 1:
            raise ValueError("unavailable receipt reader dependency")
        jars.append(str(matches[0]))
    args = ["java", "-cp", os.pathsep.join(jars), str(TOOLS/"AndroidReceipt.java"), str(path)]
    if sdk_dependencies:
        args.append(str(sdk_dependencies))
    result = json.loads(run(args))
    if path.suffix == ".apk":
        sdk = os.getenv("ANDROID_SDK_ROOT") or os.getenv("ANDROID_HOME")
        sdk = Path(sdk) if sdk else Path.home()/"AppData/Local/Android/Sdk"
        aapt = sdk/"build-tools/36.0.0"/("aapt2.exe" if os.name == "nt" else "aapt2")
        identity = re.search(rb"package: name='([\w.]+)' versionCode='(\d+)'",
                             run([aapt, "dump", "badging", path]))
        if not identity:
            raise ValueError("missing package identity")
        result.update(package=identity[1].decode("ascii"), version_code=int(identity[2]))
    return result


def digest(stream):
    h = hashlib.sha256()
    for chunk in iter(lambda: stream.read(1024*1024), b""):
        h.update(chunk)
    return h.hexdigest()


def capture(path, variant, source_root, sdk_dependencies=None):
    if path.suffix not in {".apk", ".aab"}:
        raise ValueError("not a release package")
    with path.open("rb") as file:
        sha = digest(file)
    if sdk_dependencies:
        family = sdk_dependencies.parent.parent
        if (family.name != "sdk-dependencies" or sdk_dependencies.parent.name != variant
                or sdk_dependencies.name != "sdkDependencies.txt"):
            raise ValueError("wrong variant graph")
        # A stale report from a different build directory cannot identify this package.
        outputs = family.parent
        sibling = (outputs/"bundle"/variant if path.suffix == ".aab" else
                   outputs/"apk"/variant.removesuffix("Release")/"release")
        for candidate in sibling.glob("*" + path.suffix):
            with candidate.open("rb") as file:
                if digest(file) == sha:
                    break
        else:
            raise ValueError("no matching build output")
    receipt = inspect_artifact(path, sdk_dependencies)
    if (receipt["package"], receipt["version_code"]//10000) != VARIANTS[variant]:
        raise ValueError("wrong variant identity")
    artifact = {"sha256": sha, "bytes": path.stat().st_size, "format": path.suffix[1:]}
    native = {}
    with ZipFile(path) as package:
        for entry in package.infolist():
            match = re.fullmatch(r"(?:base/)?lib/([a-z0-9_-]+/[\w.+-]+\.so)", entry.filename)
            if not match:
                continue
            if match[1] in native:
                raise ValueError("duplicate native input")
            with package.open(entry) as data:
                native[match[1]] = digest(data)
    if not native:
        raise ValueError("no packaged native libraries")
    # Read the exact Git tree to avoid attributing unrelated local or ignored files to HEAD.
    commit = run(["git", "rev-parse", "--verify", "HEAD^{commit}"], source_root).decode().strip()
    if not re.fullmatch("[a-f0-9]{40}", commit):
        raise ValueError("invalid source reference")
    root = "androidApp/src/main/jniLibs/"
    inputs = {}
    for name in run(["git", "ls-tree", "-r", "--name-only", commit, "--", root], source_root).decode().splitlines():
        relative = name.removeprefix(root)
        if re.fullmatch(r"[a-z0-9_-]+/[\w.+-]+\.so", relative):
            inputs[relative] = hashlib.sha256(run(["git", "show", f"{commit}:{name}"], source_root)).hexdigest()
    if not inputs:
        raise ValueError("missing source native inputs")
    with path.open("rb") as file:
        if digest(file) != sha:
            raise ValueError("artifact changed")
    origin = "signed-bundle" if path.suffix == ".aab" else "adjacent-build-output" if sdk_dependencies else "unavailable"
    receipt.update(schema_version=1, variant=variant, artifact=artifact,
                   reference_commit=commit, native_inputs=inputs, packaged_native=native, graph_origin=origin)
    return receipt


def verify(receipt, expected):
    if receipt != expected or not receipt.get("dependencies"):
        raise ValueError("incomplete or different receipt")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--artifact", type=Path, required=True)
    parser.add_argument("--variant", choices=VARIANTS, required=True)
    parser.add_argument("--source-root", type=Path, default=TOOLS.parent)
    parser.add_argument("--sdk-dependencies", type=Path)
    target = parser.add_mutually_exclusive_group(required=True)
    target.add_argument("--output", type=Path)
    target.add_argument("--expected", type=Path)
    args = parser.parse_args()
    receipt = capture(args.artifact, args.variant, args.source_root, args.sdk_dependencies)
    if args.expected:
        verify(receipt, json.loads(args.expected.read_text(encoding="utf-8")))
    else:
        with args.output.open("x", encoding="utf-8") as file:
            json.dump(receipt, file, indent=2, sort_keys=True)
    print(receipt["variant"], receipt["artifact"]["format"], "version", receipt["version_code"],
          "graph", receipt["graph_origin"], "nodes", len(receipt.get("dependencies", {}).get("nodes", [])),
          "native inputs", len(receipt["native_inputs"]), "packaged", len(receipt["packaged_native"]))
    return 0 if receipt.get("dependencies") else 2


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (ValueError, KeyError, OSError, subprocess.SubprocessError, BadZipFile):
        sys.exit("Receipt check failed. Verify toolchain, package signature, variant, Git origin and dependency graph.")
