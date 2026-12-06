"""Recreate the small read-only Windows language settings disk with dosfstools and mtools."""
import gzip
import os
from pathlib import Path
import subprocess
import tempfile

tools = Path(__file__).resolve().parent
assets = tools.parents[1] / "app/src/main/assets/windows11"
env = dict(os.environ, SOURCE_DATE_EPOCH="946684800", TZ="UTC")
for source_name, image_name, volume in [
    ("Autounattend.xml", "setup-us.img.gz", "NTHSETUP"),
    ("NTHIMAGE.CMD", "image-install.img.gz", "NTHIMAGE"),
]:
    with tempfile.TemporaryDirectory() as temp:
        image = Path(temp) / "setup.img"
        with image.open("wb") as handle:
            handle.truncate(16 * 1024 * 1024)
        source = Path(temp) / source_name
        data = (tools / source_name).read_bytes()
        if source.suffix == ".CMD":
            data = data.replace(b"\r\n", b"\n").replace(b"\n", b"\r\n")
        source.write_bytes(data)
        os.utime(source, (946684800, 946684800))
        subprocess.run(["mkfs.fat", "--invariant", "-n", volume, image], env=env, check=True)
        target = "::" + source_name
        subprocess.run(["mcopy", "-m", "-i", image, source, target], env=env, check=True)
        assert subprocess.check_output(["mtype", "-i", image, target]) == data
        assets.mkdir(parents=True, exist_ok=True)
        (assets / image_name).write_bytes(gzip.compress(image.read_bytes(), compresslevel=9, mtime=0))
