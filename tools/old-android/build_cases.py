#!/usr/bin/env python3
"""Makes cases.apk and cases/api-versions.xml, what scan_apk.py --self-test looks at, from the Java in cases/.

    ANDROID_HOME=... JAVA_HOME=... python3 tools/old-android/build_cases.py

Needs a JDK, and platforms/android-36 and build-tools/36.0.0 of the Android SDK. The API list is the SDK's own, cut to
the classes and members the cases name.
"""
from __future__ import annotations

import os
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import scan_apk  # noqa: E402

CASES = scan_apk.CASES
# The one member the cases use and the list does not name.
LEFT_OUT = ("android/view/View", "invalidateOutline()V")
MANIFEST = """<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.zoffcc.cases">
    <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="36" />
    <application android:hasCode="true" />
</manifest>
"""


def program(folder: Path, name: str) -> str:
    found = shutil.which(name, path=str(folder))
    if not found:
        sys.exit(f"no {name} in {folder}")
    return found


def main() -> int:
    sdk, java = Path(os.environ["ANDROID_HOME"]), Path(os.environ["JAVA_HOME"])
    platform, tools = sdk / "platforms" / "android-36", sdk / "build-tools" / "36.0.0"
    jar = str(platform / "android.jar")
    env = dict(os.environ, PATH=str(java / "bin") + os.pathsep + os.environ.get("PATH", ""))

    def run(*command: str) -> None:
        subprocess.run(command, check=True, env=env)

    with tempfile.TemporaryDirectory() as folder:
        out = Path(folder)
        (out / "classes").mkdir()
        (out / "AndroidManifest.xml").write_text(MANIFEST, encoding="utf-8")
        run(program(java / "bin", "javac"), "-nowarn", "-source", "8", "-target", "8", "-bootclasspath",
            jar + os.pathsep + str(tools / "core-lambda-stubs.jar"),
            "-d", str(out / "classes"), *(str(one) for one in sorted(CASES.rglob("*.java"))))
        run(program(tools, "d8"), "--min-api", "26", "--lib", jar, "--output", str(out),
            *(str(one) for one in sorted((out / "classes").rglob("*.class"))))
        run(program(tools, "aapt2"), "link", "--manifest", str(out / "AndroidManifest.xml"), "-I", jar,
            "-o", str(out / "linked.apk"))
        with zipfile.ZipFile(out / "linked.apk") as linked:
            manifest = linked.read("AndroidManifest.xml")
        code = (out / "classes.dex").read_bytes()

    with zipfile.ZipFile(HERE / "cases.apk", "w", zipfile.ZIP_DEFLATED) as apk:
        for name, data in (("AndroidManifest.xml", manifest), ("classes.dex", code),
                           (scan_apk.DIGEST, scan_apk.digest_of_cases().encode())):
            apk.writestr(zipfile.ZipInfo(name, (1981, 1, 1, 1, 1, 2)), data, zipfile.ZIP_DEFLATED)

    write_list(platform / "data" / "api-versions.xml", scan_apk.Dex(code, "classes.dex"))
    return 0


def write_list(whole: Path, dex: scan_apk.Dex) -> None:
    members = {(owner, key) for owner, key, _ in dex.methods} | set(dex.fields)
    nodes = {node.get("name"): node for node in ET.parse(whole).getroot().iter("class")}
    wanted, queue = set(), [name for name in dex.types if name in nodes]
    while queue:
        name = queue.pop()
        if name in nodes and name not in wanted:
            wanted.add(name)
            queue += [up.get("name") for up in nodes[name] if up.tag in ("extends", "implements")]
    called = {key for _, key in members}
    root = ET.Element("api", {"version": "3"})
    root.extend(ET.parse(whole).getroot().iter("sdk"))
    for name in sorted(wanted):
        one = ET.SubElement(root, "class", dict(nodes[name].attrib))
        for kid in nodes[name]:
            parent = kid.tag in ("extends", "implements")
            if parent or kid.get("name") in called and (name, kid.get("name")) != LEFT_OUT:
                ET.SubElement(one, kid.tag, dict(kid.attrib))
    ET.indent(root, " ")
    text = ET.tostring(root, encoding="unicode", short_empty_elements=True)
    (CASES / "api-versions.xml").write_text(text + "\n", encoding="utf-8", newline="\n")


if __name__ == "__main__":
    sys.exit(main())
