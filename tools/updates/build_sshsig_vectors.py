#!/usr/bin/env python3
"""The shared signature vectors of the update contract (docs/UPDATES.md, "Signature and trust"): one
throwaway Ed25519 key, the signatures it made, and whether each must verify for khandaq-update.json.
Every client runs them through its own SSHSIG verifier (the desktop's SshSig::verify, Android's
SshSig.java, iOS's SshSig.swift) with the key from this file, never the release key.

    python3 -I build_sshsig_vectors.py           make a new key, sign, write sshsig_vectors.json, delete the key
    python3 -I build_sshsig_vectors.py --check   every case verifies as the file says (ssh-keygen does the arithmetic)

Writing needs ssh-keygen with -Y sign (OpenSSH 8.1 or later); the key lives in a temporary folder that
is deleted before the script ends, and only its public half is written.
"""
import base64
import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import update_reference as ref  # noqa: E402

VECTORS = Path(__file__).with_name("sshsig_vectors.json")
MESSAGE = (b'{\n  "enabled": true,\n  "platforms": {},\n  "schema": "khandaq-update/2",\n'
           b'  "serial": 1796180000\n}\n')


def keygen(folder, name):
    path = Path(folder) / name
    subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", "khandaq-update-vectors", "-f", str(path)],
                   check=True, capture_output=True, timeout=60)
    return path


def sign(folder, key, message, namespace, *options):
    data = Path(folder) / "message"
    data.write_bytes(message)
    signature = Path(folder) / "message.sig"
    if signature.exists():
        signature.unlink()
    subprocess.run(["ssh-keygen", "-Y", "sign", "-f", str(key), "-n", namespace, *options, str(data)],
                   check=True, capture_output=True, timeout=60, stdin=subprocess.DEVNULL)
    return signature.read_bytes()


def blob_of(armoured):
    blob = ref.dearmor(armoured)
    if blob is None:
        raise SystemExit("ssh-keygen wrote a signature this reference cannot read")
    return blob


def flip(data, index, bit=0x01):
    out = bytearray(data)
    out[index] ^= bit
    return bytes(out)


def noncanonical(armoured):
    """The same bytes in base64 that is not canonical: unused low bits of the last character set."""
    blob = blob_of(armoured)
    text = base64.b64encode(blob)
    pad = text.count(b"=")
    if pad == 0:
        return None
    alphabet = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    last = len(text) - pad - 1
    changed = bytearray(text)
    changed[last] = alphabet[alphabet.index(text[last]) | 1]
    if base64.b64decode(bytes(changed)) != blob:
        raise SystemExit("the non-canonical form does not decode to the same bytes")
    return ref.BEGIN + b"\n" + bytes(changed) + b"\n" + ref.END + b"\n"


def cases(folder):
    """(name, message, armoured signature, namespace, valid by hand)."""
    key = keygen(folder, "release")
    other = keygen(folder, "other")
    good = sign(folder, key, MESSAGE, ref.NAMESPACE)
    blob = blob_of(good)
    raw_at = len(blob) - 64
    yield "a signature over the manifest", MESSAGE, good, ref.NAMESPACE, True
    yield "the same over the empty file", b"", sign(folder, key, b"", ref.NAMESPACE), ref.NAMESPACE, True
    yield "one bit of the message flipped", flip(MESSAGE, len(MESSAGE) // 2), good, ref.NAMESPACE, False
    yield "one byte more in the message", MESSAGE + b"\n", good, ref.NAMESPACE, False
    yield "one bit of R flipped", MESSAGE, ref.armour(flip(blob, raw_at)), ref.NAMESPACE, False
    yield "one bit of S flipped", MESSAGE, ref.armour(flip(blob, raw_at + 40)), ref.NAMESPACE, False
    yield "signed in the namespace of the old desktop manifest", MESSAGE, \
        sign(folder, key, MESSAGE, "khandaq-desktop-update"), ref.NAMESPACE, False
    yield "signed in the namespace of the downloads", MESSAGE, \
        sign(folder, key, MESSAGE, "khandaq-release"), ref.NAMESPACE, False
    yield "a good signature checked in another namespace", MESSAGE, good, "khandaq-desktop-update", False
    yield "signed by another key", MESSAGE, sign(folder, other, MESSAGE, ref.NAMESPACE), ref.NAMESPACE, False
    yield "hashed with sha256", MESSAGE, sign(folder, key, MESSAGE, ref.NAMESPACE, "-O", "hashalg=sha256"), \
        ref.NAMESPACE, False
    yield "a byte after the signature", MESSAGE, ref.armour(blob + b"\x00"), ref.NAMESPACE, False
    yield "version 2", MESSAGE, ref.armour(blob[:6] + (2).to_bytes(4, "big") + blob[10:]), ref.NAMESPACE, False
    yield "the blob cut short", MESSAGE, ref.armour(blob[:-1]), ref.NAMESPACE, False
    yield "no signature", MESSAGE, b"", ref.NAMESPACE, False
    yield "the armour without its signature", MESSAGE, ref.BEGIN + b"\n" + ref.END + b"\n", ref.NAMESPACE, False
    yield "base64 that is not canonical", MESSAGE, noncanonical(good), ref.NAMESPACE, False
    lines = good.split(b"\n")
    yield "a character outside base64", MESSAGE, b"\n".join(lines[:1] + [b"*" + lines[1][1:]] + lines[2:]), \
        ref.NAMESPACE, False
    yield "the armour header in lower case", MESSAGE, good.replace(b"BEGIN SSH SIGNATURE", b"begin ssh signature"), \
        ref.NAMESPACE, False
    yield "the base64 on the header line", MESSAGE, good.replace(ref.BEGIN + b"\n", ref.BEGIN), ref.NAMESPACE, False
    yield "CRLF line ends", MESSAGE, good.replace(b"\n", b"\r\n"), ref.NAMESPACE, True
    yield "spaces and blank lines around the armour", MESSAGE, b"\n \t" + good + b"\n\n ", ref.NAMESPACE, True
    yield "all the base64 on one line", MESSAGE, ref.BEGIN + b"\n" + base64.b64encode(blob) + b"\n" + ref.END, \
        ref.NAMESPACE, True
    yield "more than 16 KiB", MESSAGE, good + b" " * (ref.ARMOUR_LIMIT - len(good) + 1), ref.NAMESPACE, False
    yield "16 KiB exactly", MESSAGE, good + b" " * (ref.ARMOUR_LIMIT - len(good)), ref.NAMESPACE, True


def public_blob(folder):
    return (Path(folder) / "release.pub").read_text().split()[1]


def write():
    with tempfile.TemporaryDirectory(prefix="khandaq-sshsig-vectors-") as folder:
        made = list(cases(folder))
        key = public_blob(folder)
        other = (Path(folder) / "other.pub").read_text().split()[1]
    out = {"contract": "docs/UPDATES.md", "identity": "releases@khandaq.org", "publicKey": key, "otherKey": other,
           "cases": [{"name": name, "message": base64.b64encode(message).decode("ascii"),
                      "signature": signature.decode("ascii"), "namespace": namespace, "valid": valid}
                     for name, message, signature, namespace, valid in made]}
    wrong = check_cases(out)
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    VECTORS.write_text(json.dumps(out, indent=1, ensure_ascii=True) + "\n", encoding="ascii")
    print(f"ok: {VECTORS.name}, {len(out['cases'])} cases, the key that made them is gone")
    return 0


def check_cases(vectors):
    wrong = []
    names = [case["name"] for case in vectors["cases"]]
    if len(set(names)) != len(names):
        wrong.append("two cases with one name")
    if ref.ed25519_key(vectors["publicKey"]) is None:
        wrong.append("publicKey is not an ssh-ed25519 key")
    for case in vectors["cases"]:
        message = base64.b64decode(case["message"])
        got = ref.verify_sshsig(message, case["signature"].encode("ascii"), vectors["publicKey"], case["namespace"])
        if got != case["valid"]:
            wrong.append(f"{case['name']}: verifies {got}, the vector says {case['valid']}")
    if not any(case["valid"] for case in vectors["cases"]) or all(case["valid"] for case in vectors["cases"]):
        wrong.append("the cases must have signatures that verify and signatures that do not")
    return wrong


def check():
    vectors = json.loads(VECTORS.read_text(encoding="ascii"))
    wrong = check_cases(vectors)
    if wrong:
        print("\n".join(wrong), file=sys.stderr)
        return 1
    print(f"ok: {VECTORS.name}, {len(vectors['cases'])} cases verify as written")
    return 0


if __name__ == "__main__":
    os.environ.setdefault("LC_ALL", "C")
    sys.exit(check() if "--check" in sys.argv[1:] else write())
