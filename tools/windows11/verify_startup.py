"""Run the same Windows 11 startup test that is exposed on the Android shelf."""
from pathlib import Path
import sys

sys.path.insert(0, "tools/ea-window-test")
import android as d

root = d.DATA + "/no_backup"
report_path = root + "/windows11-startup-test.txt"
d.adb("install", "-r", "-g", "GameDesk.apk", timeout=180, check=True)
d.home()


def start_test():
    if d.tap("Run startup test"):
        return True
    d.tap("Windows 11")
    return False


assert d.wait_for(start_test, 120, 1), "Startup test button unavailable"
assert d.wait_for(lambda: d.tap("Copy report"), 90, 1), "Result dialog unavailable"
report = d.shell("run-as", d.PKG, "cat", report_path)
Path("evidence/startup-report.txt").write_text(report)
print(report, flush=True)
for expected in ("Engine: Android-native ARM64 QEMU (Bionic)", "PASS · QEMU emulator version 11.1.4", "PASS · monitor confirmed paused CPU",
                 "PASS · display replied RFB 003.008", "PASS · QEMU connected to the Android-native TPM 2.0 helper", "Startup test passed."):
    assert expected in report, expected
assert d.tap("Last startup test"), "Cannot reopen saved report"
assert d.tap("Close"), "Saved report dialog unavailable"
for name in ("windows.raw", "setup.iso", "nvram.fd", "tpm", "last-boot.txt"):
    d.adb("shell", "run-as", d.PKG, "test", "!", "-e", root + "/windows11/" + name, check=True)
