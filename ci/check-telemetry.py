#!/usr/bin/env python3
"""Checks that no Google telemetry is in a built app:  ci/check-telemetry.py <apk or aab>...

ONIT sends nothing about the user or their videos. Google's ML Kit and the libraries it brings
(datatransport, Firebase, Play services) send usage data, so none of them may come back, whichever
dependency brings it: no class of theirs in any dex file, no component or property of theirs in any
manifest (the merged one, binary in an APK and protobuf in a bundle), no file of theirs in the
package. Use the unminified (debug) APK: R8 renames the classes of a release.
"""
import sys
import zipfile

PACKAGES = ("com.google.mlkit", "com.google.android.datatransport", "com.google.firebase", "com.google.android.gms")


def needles():
    for p in PACKAGES:
        slashed = p.replace(".", "/")
        # A class in a dex file; a name in a manifest (UTF-8 or UTF-16 strings).
        yield "dex", p, [("L" + slashed + "/").encode()]
        yield "manifest", p, [p.encode("utf-8"), p.encode("utf-16-le")]


def findings(path):
    found = []
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        dex = [n for n in names if n.endswith(".dex")]
        manifests = [n for n in names if n.rsplit("/", 1)[-1] == "AndroidManifest.xml"]
        if not dex or not manifests:
            sys.exit(f"check-telemetry: {path}: no dex or no manifest, is it an app?")
        for kind, files in (("dex", dex), ("manifest", manifests)):
            for name in files:
                data = z.read(name)
                found += [f"{name}: {p}" for k, p, any_of in needles() if k == kind and any(n in data for n in any_of)]
        # The libraries' own marker files (firebase-*.properties, play-services-*.properties, ML Kit's assets).
        for name in names:
            last = name.rsplit("/", 1)[-1].lower()
            if last.startswith(("firebase-", "play-services-", "transport-")) and last.endswith(".properties"):
                found.append(f"{name}: a Google library's file")
            elif any(part.startswith(("mlkit", "com.google.mlkit")) for part in name.lower().split("/")):
                found.append(f"{name}: an ML Kit file")
    return found


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit("usage: check-telemetry.py <apk or aab>...")
    bad = False
    for path in sys.argv[1:]:
        found = findings(path)
        for f in found:
            print(f"::error::check-telemetry: {path}: {f}", file=sys.stderr)
        bad = bad or bool(found)
        if not found:
            print(f"check-telemetry: {path}: no ML Kit, datatransport, Firebase or Play services")
    sys.exit(1 if bad else 0)
