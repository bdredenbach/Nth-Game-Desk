"""Recreate the small read-only Windows language settings disk with dosfstools and mtools."""
import gzip
import os
from pathlib import Path
import subprocess
import tempfile

tools = Path(__file__).resolve().parent
dest = tools.parents[1] / "app/src/main/assets/windows11/setup-us.img.gz"
env = dict(os.environ, SOURCE_DATE_EPOCH="946684800", TZ="UTC")
with tempfile.TemporaryDirectory() as temp:
    image = Path(temp) / "setup.img"
    with image.open("wb") as handle:
        handle.truncate(16 * 1024 * 1024)
    answer = Path(temp) / "Autounattend.xml"
    answer.write_bytes((tools / answer.name).read_bytes())
    os.utime(answer, (946684800, 946684800))
    subprocess.run(["mkfs.fat", "--invariant", "-n", "NTHSETUP", image], env=env, check=True)
    subprocess.run(["mcopy", "-m", "-i", image, answer, "::Autounattend.xml"], env=env, check=True)
    assert subprocess.check_output(["mtype", "-i", image, "::Autounattend.xml"]) == answer.read_bytes()
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_bytes(gzip.compress(image.read_bytes(), compresslevel=9, mtime=0))
