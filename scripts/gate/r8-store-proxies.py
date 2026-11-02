#!/usr/bin/env python3
"""Signal pin for the release build's store proxies (proguard-rules.pro, "Store proxies").

dbHopping (app/.../keys/DbHop.kt) builds a java.lang.reflect.Proxy from a store INTERFACE. Debug builds are not
minified, so every test passes while R8 can still break the release APK two ways: merge a single-implementation
interface into its class (Proxy: "is not an interface"), or devirtualize its calls into casts to that class (the proxy
then fails the cast). Both made Messaging.get() throw on every call in release (2026-10-17 .. 2026-11-01).

Reads the built release APK with the SDK's dexdump and requires every type passed to dbHopping in app/src/main to be
in the dex under its OWN name, as an interface. Only the pinned keep rule leaves it there, and a pinned interface is
one R8 must assume has implementations it cannot see, so it neither merges it nor devirtualizes its calls.
ponytail: a rule that kept the name but added allowoptimization would pass this and still devirtualize; casts to the
implementation cannot be flagged statically (the real DAO is legitimately cast too), the emulator smoke can.
Run after `./gradlew build` (which assembles the release APK). Exit 0 = every store proxy can be built and used.
"""
import glob
import os
import re
import subprocess
import sys

ROOT = os.path.normpath(os.path.join(os.path.dirname(__file__), "..", ".."))


def proxied_types():
    """FQN of every interface handed to dbHopping(<Name>::class.java, ...) in app/src/main."""
    names, sources = set(), glob.glob(f"{ROOT}/*/src/main/**/*.kt", recursive=True)
    for path in glob.glob(f"{ROOT}/app/src/main/**/*.kt", recursive=True):
        names.update(re.findall(r"dbHopping\(\s*(\w+)::class\.java", open(path, encoding="utf-8").read()))
    fqns = {}
    for path in sources:
        text = open(path, encoding="utf-8").read()
        package = re.search(r"^package ([\w.]+)", text, re.M)
        for name in names:
            if package and re.search(rf"^(?:public |internal )?(?:fun )?interface {name}\b", text, re.M):
                fqns[name] = f"{package.group(1)}.{name}"
    missing = names - fqns.keys()
    if not names or missing:
        sys.exit(f"ERROR: could not resolve the proxied store interfaces (found {sorted(names)}, unresolved {sorted(missing)})")
    return sorted(fqns.values())


def dexdump():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or os.path.expanduser("~/Library/Android/sdk")
    tools = sorted(glob.glob(f"{sdk}/build-tools/*/dexdump"))
    if not tools:
        sys.exit(f"ERROR: no dexdump under {sdk}/build-tools")
    return tools[-1]


def main():
    apks = sys.argv[1:] or glob.glob(f"{ROOT}/app/build/outputs/apk/release/*.apk")
    if len(apks) != 1:
        sys.exit(f"ERROR: expected one release APK, found {apks} (run ./gradlew build first, or pass the APK)")
    dump = subprocess.run([dexdump(), apks[0]], capture_output=True, check=True).stdout.decode("utf-8", "replace")
    flags = {}
    for block in dump.split("Class #")[1:]:
        descriptor = re.search(r"Class descriptor\s*:\s*'([^']+)'", block)
        if not descriptor:
            continue
        flags[descriptor.group(1)] = re.search(r"Access flags\s*:\s*\S+ \(([^)]*)\)", block).group(1)
    failures = []
    for fqn in proxied_types():
        descriptor = "L" + fqn.replace(".", "/") + ";"
        if "INTERFACE" not in flags.get(descriptor, ""):
            failures.append(f"{fqn}: not an interface under its own name in the release dex (renamed or merged by R8)")
    for failure in failures:
        print(f"FAIL {failure}")
    if failures:
        sys.exit(1)
    print(f"OK: {len(proxied_types())} proxied store interfaces survive R8 intact in {os.path.relpath(apks[0], ROOT)}")


if __name__ == "__main__":
    main()
