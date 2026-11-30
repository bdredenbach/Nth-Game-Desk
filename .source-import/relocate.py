"""Relocate the upstream embedded filesystem to Nth's Android application ID.

Run once after replacing runtime assets with upstream versions. Both paths have
identical byte lengths so ELF interpreter paths and fixed-size fields retain
their layout. Symlink targets have tar header checksums and are rewritten via
tarfile. Archives that do not contain a relocated path stay byte-identical.
"""
from pathlib import Path
import io
import subprocess
import tarfile
import tempfile

SOURCE = "/data/data/com.winlator"
DESTINATION = "/data/data/com.nthwinpc"
assert len(SOURCE) == len(DESTINATION)


def relocate(archive):
    changed = False
    with tempfile.TemporaryDirectory(dir=archive.parent) as temporary:
        tar_path = Path(temporary) / "guest.tar"
        with subprocess.Popen(["zstd", "-dc", archive], stdout=subprocess.PIPE) as decoder:
            with tarfile.open(fileobj=decoder.stdout, mode="r|") as incoming, tarfile.open(tar_path, "w") as outgoing:
                for member in incoming:
                    if SOURCE in member.linkname:
                        member.linkname = member.linkname.replace(SOURCE, DESTINATION)
                        if "linkpath" in member.pax_headers:
                            member.pax_headers["linkpath"] = member.linkname
                        changed = True
                    payload = None
                    if member.isfile():
                        data = incoming.extractfile(member).read()
                        for encoding in ("ascii", "utf-16le"):
                            old = SOURCE.encode(encoding)
                            if old in data:
                                data = data.replace(old, DESTINATION.encode(encoding))
                                changed = True
                        payload = io.BytesIO(data)
                    outgoing.addfile(member, payload)
            if decoder.wait():
                raise RuntimeError(f"Could not decode {archive}")
        if changed:
            encoded = Path(temporary) / "guest.tzst"
            subprocess.run(["zstd", "-q", "-10", "-T2", tar_path, "-o", encoded], check=True)
            encoded.replace(archive)
            print(archive.name, flush=True)


if __name__ == "__main__":
    assets = Path(__file__).resolve().parents[1] / "app/src/main/assets"
    for archive in sorted(assets.rglob("*.tzst")):
        relocate(archive)
