"""Exercise recovery from the connected-adapter Setup stall through the public Android UI."""
import re
import time

from verify_setup import clickword, d, labels, out, screen


def tap(label):
    assert d.wait_for(lambda: d.tap(label), 45, 1), (label, labels())


def capture(tag):
    data, words = screen()
    text = " ".join(word for word, _ in words).lower()
    (out / (tag + ".png")).write_bytes(data)
    (out / (tag + ".txt")).write_text(text)
    return text, words


def wait_guest(tag, predicate, seconds):
    end = time.monotonic() + seconds
    last = None
    while time.monotonic() < end:
        text, words = capture(tag)
        if text != last:
            print(tag, text[:500], flush=True)
            last = text
        if predicate(text):
            return words
        time.sleep(3)
    raise AssertionError((tag, last))


def tool(label, confirm=False):
    tap("Setup tools")
    tap(label)
    if confirm:
        tap("Run at prompt")


# End only the disposable VM, then boot the existing test ISO with the adapter attached.
tap("Close")
tap("Close")
d.home()
tap("Windows 11")
tap("Start Windows Setup")
assert d.wait_for(lambda: any("offline" in label for label in labels()), 120, 1)
tap("Network")
assert d.wait_for(lambda: "Windows network adapter connected." in labels(), 35, 1)
wait_guest("recovery-first-page", lambda s: "microsoft" in s and "legal" in s, 450)
tool("Open command prompt")
wait_guest("recovery-prompt", lambda s: "cmd.exe" in s or "sources>" in s or "command prompt" in s, 90)
tool("Start classic Setup", True)
words = wait_guest("classic-language", lambda s: "time and currency" in s and
                   ("keyboard" in s or "input method" in s), 140)
assert clickword(words, "next"), words
wait_guest("classic-install", lambda s: "install now" in s or "repair your computer" in s, 100)
print("Classic Setup reached its install screen from the connected run.", flush=True)
# Check reporting while the Windows PE session is still running. Opening a new prompt
# keeps the test independent of the previous prompt's current foreground window.
tool("Open command prompt")
wait_guest("logs-prompt", lambda s: "cmd.exe" in s or "sources>" in s, 80)
tool("Read Setup log", True)
wait_guest("setup-log", lambda s: "notepad" in s or "no setup activity log found" in s, 140)
text, _ = capture("setup-log")
if "notepad" in text:
    tool("Go to end of log")
    time.sleep(3)
    capture("setup-log-end")
