#!/usr/bin/env python3
"""Prove the release key cannot be made to vouch for bytes that came from the download server.

KHANDAQ (internal audit 2026-08-22, H-01). The deploy fetches already-published artifacts from the
production web server when the checkout does not hold them, and then signed everything whose
signature did not verify. A missing or wrong signature was the TRIGGER to sign — so an attacker who
could write to the downloads directory got a valid release signature over their binary on the next
ordinary deploy, and after a second deploy from the same tree the checksums and the manifest agreed
with it too. Every published statement about those bytes would then be self-consistent and wrong.

The fix is that the signer refuses in both of the cases that used to end in a signature. This proves
it, on a scratch directory with a throwaway key, because "refuses" is a claim about behaviour and the
only way to hold it is to keep trying it.

    scripts/check-signing-refuses-untrusted.py
"""
from __future__ import annotations

import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SIGNER = ROOT / "scripts" / "sign-desktop-artifacts.sh"
# The bash on PATH: on Windows a bare "bash" makes CreateProcess take the one in System32 first, which is WSL's,
# a Linux bash handed the Windows paths of the scratch directory.
BASH = shutil.which("bash") or "bash"

failures: list[str] = []


def run(dl: Path, keydir: Path, fetched: str = "", *args: str) -> subprocess.CompletedProcess:
    env = dict(os.environ)
    env["KHANDAQ_DOWNLOADS_DIR"] = str(dl)
    env["KHANDAQ_SIGNING_DIR"] = str(keydir)
    env["FETCHED_ARTIFACTS"] = fetched
    return subprocess.run([BASH, str(SIGNER), *args],
                          capture_output=True, text=True, env=env, timeout=180)


KEY_NAME = "khandaq-release-ed25519"


def publish(dl: Path, keydir: Path) -> None:
    """What the repository commits: the public half of the release key, as the signer writes it."""
    pub = (keydir / f"{KEY_NAME}.pub").read_text()
    (dl / "KHANDAQ-RELEASE-SIGNING.pub").write_text(pub)
    (dl / "allowed_signers").write_text(f"releases@khandaq.org {pub}")


def fresh(tmp: Path, name: str, key_from: Path | None = None, published_from: Path | None = None,
          with_key: bool = True) -> tuple[Path, Path]:
    """A scratch downloads folder and signing folder. The signing folder gets the key of key_from, or
    a throwaway one made here: the signer never makes a key (case 8), as the release machine's was
    made once by hand. The downloads folder publishes the key of published_from, or the signing
    folder's own, as the repository does."""
    dl = tmp / name / "downloads"
    keydir = tmp / name / "key"
    dl.mkdir(parents=True)
    keydir.mkdir(parents=True)
    (dl / "khandaq-windows-installer.exe").write_bytes(b"genuine installer bytes\n" * 64)
    if not with_key:
        return dl, keydir
    if key_from is not None:
        shutil.copy2(key_from / KEY_NAME, keydir / KEY_NAME)
        shutil.copy2(key_from / f"{KEY_NAME}.pub", keydir / f"{KEY_NAME}.pub")
    else:
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", "khandaq-signtest",
                        "-f", str(keydir / KEY_NAME)],
                       stdin=subprocess.DEVNULL, capture_output=True, check=True, timeout=60)
    publish(dl, published_from if published_from is not None else keydir)
    return dl, keydir


def main() -> int:
    if not shutil.which("ssh-keygen"):
        print("ОШИБКА: нет ssh-keygen", file=sys.stderr)
        return 2
    if not SIGNER.is_file():
        print(f"ОШИБКА: нет {SIGNER}", file=sys.stderr)
        return 2

    tmp = Path(tempfile.mkdtemp(prefix="khandaq-signtest-"))
    try:
        # --- 1. Базовый случай: локально собранный артефакт подписывается.
        dl, keydir = fresh(tmp, "clean")
        r = run(dl, keydir)
        art = dl / "khandaq-windows-installer.exe"
        if r.returncode != 0:
            failures.append(f"обычная подпись сломалась: {(r.stderr or r.stdout).strip()[:300]}")
        elif not (dl / "khandaq-windows-installer.exe.sig").is_file():
            failures.append("обычная подпись не создала .sig — тест ниже ничего не доказывал бы")
        else:
            print("  ок: локально собранный артефакт подписывается")

        # --- 2. Байты пришли с сервера раздачи: подписывать нельзя.
        dl2, keydir2 = fresh(tmp, "fetched", key_from=keydir)
        r = run(dl2, keydir2, fetched=" khandaq-windows-installer.exe ")
        if r.returncode == 0:
            failures.append("артефакт, ДОСТАВЛЕННЫЙ С СЕРВЕРА, был подписан релизным ключом — это "
                            "ровно тот путь, которым подменённый бинарник получает подпись")
        elif (dl2 / "khandaq-windows-installer.exe.sig").is_file():
            failures.append("скрипт вышел с ошибкой, но подпись всё равно оставил на диске")
        else:
            print("  ок: байты с сервера раздачи подписаны НЕ были")

        # --- 3. Локальный файл с несходящейся подписью: это инцидент, а не повод переподписать.
        dl3, keydir3 = fresh(tmp, "tampered", key_from=keydir)
        # Подпись от ДРУГИХ байтов — как если бы файл подменили после подписания.
        shutil.copy2(art.with_suffix(".exe.sig"), dl3 / "khandaq-windows-installer.exe.sig")
        (dl3 / "khandaq-windows-installer.exe").write_bytes(b"tampered installer bytes\n" * 64)
        before = (dl3 / "khandaq-windows-installer.exe.sig").read_bytes()
        r = run(dl3, keydir3)
        after = (dl3 / "khandaq-windows-installer.exe.sig").read_bytes()
        if r.returncode == 0:
            failures.append("файл, не сходящийся со своей подписью, был переподписан — расхождение "
                            "должно останавливать выкат, а не запускать подпись")
        elif after != before:
            failures.append("подпись была перезаписана, хотя скрипт вышел с ошибкой")
        else:
            failures_before = len(failures)
            if "инцидент" not in (r.stderr or ""):
                failures.append("отказ не объясняет, что это инцидент — оператор переподпишет вручную")
            if len(failures) == failures_before:
                print("  ок: расхождение с подписью остановило выкат")
        # --- 4. Пересборка: стейджинг снял подпись, значит артефакт должен подписаться заново.
        #
        # KHANDAQ (deep review 2026-08-23, RR3-08). Без этого случая тест закреплял сломанное
        # поведение: он проверял только отказы, а отказ на ЛЕГИТИМНОЙ пересборке останавливал релиз.
        dl4, keydir4 = fresh(tmp, "rebuilt", key_from=keydir)
        (dl4 / "khandaq-windows-installer.exe").write_bytes(b"rebuilt installer bytes\n" * 64)
        # deploy-site.sh снимает соседнюю .sig при стейджинге — воспроизводим это состояние.
        r = run(dl4, keydir4)
        if r.returncode != 0:
            failures.append(f"пересобранный локально артефакт не подписался: "
                            f"{(r.stderr or r.stdout).strip()[:200]}")
        elif not (dl4 / "khandaq-windows-installer.exe.sig").is_file():
            failures.append("пересборка не получила подписи")
        else:
            print("  ок: пересобранный артефакт подписывается заново")

        # --- 5. Ротация ключа: расхождение со ВСЕМИ старыми подписями — это и есть процедура.
        # A new key made by hand, while the downloads still publish the old one.
        dl5, keydir5 = fresh(tmp, "rotate", published_from=keydir)
        shutil.copy2(art.with_suffix(".exe.sig"), dl5 / "khandaq-windows-installer.exe.sig")
        (dl5 / "khandaq-windows-installer.exe").write_bytes(b"same bytes, new key\n" * 64)
        r = run(dl5, keydir5, "", "--rotate")
        if r.returncode != 0:
            failures.append(f"--rotate не смог переподписать: {(r.stderr or r.stdout).strip()[:200]}")
        else:
            print("  ок: --rotate переподписывает при смене ключа")

        # --- 6. Ротация НЕ ослабляет запрет на байты с сервера раздачи.
        dl6, keydir6 = fresh(tmp, "rotate-fetched", key_from=keydir)
        r = run(dl6, keydir6, " khandaq-windows-installer.exe ", "--rotate")
        if r.returncode == 0:
            failures.append("--rotate подписал байты, доставленные с сервера раздачи — режим "
                            "ротации не должен ослаблять правило H-01")
        else:
            print("  ок: --rotate не подписывает байты с сервера раздачи")

        # --- 7. KHANDAQ (0.2.66): the manifest the desktop app updates from is signed in a namespace
        # of its own, the one the app verifies. A signature over a download must not pass for one over
        # the manifest, nor the other way round, or a signed artifact could be served as a manifest.
        dl7, keydir7 = fresh(tmp, "update-manifest", key_from=keydir)
        manifest = dl7 / "khandaq-desktop-update.json"
        manifest.write_bytes(b'{"schema": "khandaq-desktop-update/1"}\n')
        (dl7 / "khandaq-update.json").write_bytes(b'{"schema": "khandaq-update/2"}\n')
        r = run(dl7, keydir7)

        def verifies(path: Path, namespace: str) -> bool:
            with path.open("rb") as data:
                return subprocess.run(
                    ["ssh-keygen", "-Y", "verify", "-f", str(dl7 / "allowed_signers"),
                     "-I", "releases@khandaq.org", "-n", namespace, "-s", f"{path}.sig"],
                    stdin=data, capture_output=True, timeout=60).returncode == 0

        installer = dl7 / "khandaq-windows-installer.exe"
        # KHANDAQ (task 15): and the manifest of every platform, which all the apps verify, in its own.
        every = dl7 / "khandaq-update.json"
        namespaces = {installer: "khandaq-release", manifest: "khandaq-desktop-update", every: "khandaq-update"}
        if r.returncode != 0 or not (dl7 / "khandaq-desktop-update.json.sig").is_file() \
                or not (dl7 / "khandaq-update.json.sig").is_file():
            failures.append(f"the update manifests were not signed: {(r.stderr or r.stdout).strip()[:200]}")
        else:
            crossed = [f"{path.name} in {namespace}" for path in namespaces for namespace in namespaces.values()
                       if verifies(path, namespace) != (namespace == namespaces[path])]
            if crossed:
                failures.append("a signature is missing from its own namespace or passes in another: "
                                + ", ".join(crossed))
            else:
                print("  ok: each update manifest is signed in its own namespace, and no signature crosses")

        # --- 8. No key on this machine: stop, and make none. The signer used to make a new key
        # here, copy its public half over KHANDAQ-RELEASE-SIGNING.pub and sign with it: run on any
        # machine but the release one, that silently replaced the key every app trusts.
        failures_before = len(failures)
        dl8, keydir8 = fresh(tmp, "no-key", with_key=False)
        publish(dl8, keydir)
        published = (dl8 / "KHANDAQ-RELEASE-SIGNING.pub").read_bytes()
        allowed = (dl8 / "allowed_signers").read_bytes()
        r = run(dl8, keydir8)
        made = sorted(entry.name for entry in keydir8.iterdir())
        if r.returncode == 0:
            failures.append("with no release key the signer went on as if it had one")
        if made:
            failures.append(f"with no release key the signer made one: {', '.join(made)}")
        if (dl8 / "khandaq-windows-installer.exe.sig").exists():
            failures.append("with no release key a signature was written all the same")
        if (dl8 / "KHANDAQ-RELEASE-SIGNING.pub").read_bytes() != published \
                or (dl8 / "allowed_signers").read_bytes() != allowed:
            failures.append("with no release key the published public key was replaced")
        if r.returncode != 0 and "no release signing key" not in (r.stderr or ""):
            failures.append("the refusal does not say that the release key is missing")
        # A signing folder that is not there at all is not made either, --rotate or not.
        dl8b, keydir8b = fresh(tmp, "no-key-folder", with_key=False)
        keydir8b.rmdir()
        r = run(dl8b, keydir8b, "", "--rotate")
        if r.returncode == 0 or keydir8b.exists():
            failures.append("with no signing folder the signer made one, or went on")
        if len(failures) == failures_before:
            print("  ok: with no release key nothing is made, signed or published")

        # --- 9. A key that is not the published one: stop, unless the key is being rotated. The
        # signer used to copy whatever key the machine held over the published one and sign with it.
        failures_before = len(failures)
        dl9, keydir9 = fresh(tmp, "foreign-key", published_from=keydir)
        published = (dl9 / "KHANDAQ-RELEASE-SIGNING.pub").read_bytes()
        allowed = (dl9 / "allowed_signers").read_bytes()
        r = run(dl9, keydir9)
        if r.returncode == 0:
            failures.append("a key that is not the published release key signed without --rotate")
        if (dl9 / "khandaq-windows-installer.exe.sig").exists():
            failures.append("a key that is not the published one left a signature")
        if (dl9 / "KHANDAQ-RELEASE-SIGNING.pub").read_bytes() != published \
                or (dl9 / "allowed_signers").read_bytes() != allowed:
            failures.append("a key that is not the published one replaced the published key")
        if r.returncode != 0 and "not the published release key" not in (r.stderr or ""):
            failures.append("the refusal does not say that the key is not the published one")
        # No published key at all is the same: the machine's key would become the published one.
        dl9b, keydir9b = fresh(tmp, "unpublished", key_from=keydir)
        (dl9b / "KHANDAQ-RELEASE-SIGNING.pub").unlink()
        (dl9b / "allowed_signers").unlink()
        r = run(dl9b, keydir9b)
        if r.returncode == 0 or (dl9b / "KHANDAQ-RELEASE-SIGNING.pub").exists():
            failures.append("with no published key the machine's key was published without --rotate")
        if len(failures) == failures_before:
            print("  ok: a key that is not the published one signs nothing without --rotate")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    print()
    if failures:
        print(f"ПРОВАЛЕНО: {len(failures)}", file=sys.stderr)
        for f in failures:
            print(f"::error::  {f}", file=sys.stderr)
        return 1
    print("ВСЁ ЧИСТО: релизным ключом подписывается только то, что собрано локально и не менялось")
    return 0


if __name__ == "__main__":
    sys.exit(main())
