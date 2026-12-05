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


tool("Open command prompt")
wait_guest("recovery-prompt", lambda s: "cmd.exe" in s or "sources>" in s or "command prompt" in s, 90)
tool("Read Setup log", True)
wait_guest("setup-log", lambda s: "notepad" in s and "setupact" in s or "no setup activity log found" in s, 120)
tool("Go to end of log")
time.sleep(3)
capture("setup-log-end")
