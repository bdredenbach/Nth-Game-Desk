import base64
import io
import os
from pathlib import Path
import re
import subprocess
import sys
import urllib.request
import xml.etree.ElementTree as ET

sdk = Path(os.environ["ANDROID_HOME"])
user_home = Path(os.environ["ANDROID_USER_HOME"])
avd_home = Path(os.environ["ANDROID_AVD_HOME"])
avd_home.mkdir(parents=True, exist_ok=True)
evidence = Path("evidence")
package = os.environ["PIXEL_IMAGE"]
image_root = sdk.joinpath(*package.split(";"))
assert (image_root / "system.img").is_file(), list(image_root.iterdir())

def version(folder):
    props = (folder / "source.properties").read_text()
    return tuple(map(int, re.search(r"Pkg.Revision\s*=\s*([0-9.]+)", props)[1].split(".")))

folder = max((p for p in (sdk / "cmdline-tools").iterdir() if (p / "bin/avdmanager").is_file()), key=version)
tool = folder / "bin/avdmanager"
print("AVD manager", tool, version(folder), flush=True)
def devices():
    result = subprocess.run([tool, "list", "device"], stdout=subprocess.PIPE, encoding="utf8", check=True).stdout
    (evidence / "profiles.txt").write_text(result)
    return re.search(r'^id:.*"pixel_10"\s*$', result, re.M) is not None

if not devices():
    url = "https://android.googlesource.com/platform/tools/base/+/0452e9c583e202523c7e6e70d0dd72e86dd491b9/sdklib/src/main/resources/com/android/sdklib/devices/nexus.xml?format=TEXT"
    data = base64.b64decode(urllib.request.urlopen(url, timeout=30).read())
    for _, (prefix, namespace) in ET.iterparse(io.BytesIO(data), events=["start-ns"]):
        ET.register_namespace(prefix, namespace)
    root = ET.fromstring(data)
    for dev in list(root):
        if dev.findtext("{*}id") != "pixel_10":
            root.remove(dev)
    assert len(root) == 1, "Official Pixel 10 device definition missing"
    ET.ElementTree(root).write(user_home / "devices.xml", encoding="utf-8", xml_declaration=True)
    assert devices(), "Official Pixel 10 definition not recognized"
(evidence / "profile-result.txt").write_text("Google Pixel 10 hardware profile: pixel_10\n")
target = avd_home / "BattlePixel10.avd"
args = [tool, "create", "avd", "--force", "--name", "BattlePixel10", "--path", target, "--package", package, "--device", "pixel_10", "--abi", package.split(";")[-1]]
subprocess.run(args, input="no\n", text=True, check=True)
config = (target / "config.ini").read_text()
(evidence / "avd-config.ini").write_text(config)
print(config, flush=True)
