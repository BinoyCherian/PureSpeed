#!/usr/bin/env python3
"""Smoke test for the minified release APK on an emulator, driven entirely through adb.

A release build is not debuggable and cannot be instrumented, so this reads the screen
with uiautomator and feeds simulated GPS positions through the emulator console.
It also proves that trip figures and the selected unit survive a real process restart.
"""
import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.binoycherian.purespeed"
OUTPUT = pathlib.Path("smoke-output")
latitude = 51.5000


def adb(*args, check=True):
    result = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=180)
    if check and result.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed: {result.stdout}{result.stderr}")
    return result.stdout


def shell(command, check=True):
    return adb("shell", command, check=check)


def screen():
    """Returns (label, centre_x, centre_y) for every labelled node, top to bottom."""
    for _ in range(10):
        shell("rm -f /sdcard/ui.xml", check=False)
        shell("uiautomator dump /sdcard/ui.xml", check=False)
        xml = shell("cat /sdcard/ui.xml", check=False)
        if xml.startswith("<?xml"):
            break
        time.sleep(1)
    else:
        raise AssertionError("Could not read the screen")
    nodes = []
    for node in ET.fromstring(xml).iter("node"):
        label = node.get("text") or node.get("content-desc")
        if label:
            left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
            nodes.append((label, (left + right) // 2, (top + bottom) // 2))
    return sorted(nodes, key=lambda n: (n[2], n[1]))


def labels():
    return [label for label, _, _ in screen()]


def wait_for(text, seconds=40):
    end = time.time() + seconds
    while time.time() < end:
        found = [n for n in screen() if n[0] == text]
        if found:
            return found[0]
        # A first-run system dialog can cover the app; dismiss it and keep waiting.
        for label, x, y in screen():
            if label in ("Wait", "No thanks", "Got it"):
                shell(f"input tap {x} {y}")
        time.sleep(1)
    raise AssertionError(f"'{text}' not shown. Screen: {labels()}")


def tap(text):
    _, x, y = wait_for(text)
    shell(f"input tap {x} {y}")
    time.sleep(1)


def scroll_to(text, x_fraction=0.5):
    width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm size"))[-1])
    for _ in range(5):
        if text in labels():
            return
        # "wm size" reports the portrait size even after rotating.
        if rotated():
            w, h = height, width
        else:
            w, h = width, height
        x = int(w * x_fraction)
        shell(f"input swipe {x} {int(h * 0.75)} {x} {int(h * 0.3)} 300")
        time.sleep(1)
    wait_for(text, 5)


def rotated():
    return shell("settings get system user_rotation").strip() == "1"


def press(text, x_fraction=0.5):
    """Taps a button that may be below the fold."""
    scroll_to(text, x_fraction)
    tap(text)


def toggle_screen_off_recording(confirm):
    tap("Settings")
    tap("Keep recording with screen off")
    if confirm:
        tap("Turn on")
    tap("Back")
    wait_for("Settings")


def screenshot(name):
    with open(OUTPUT / f"{name}.png", "wb") as image:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=image, timeout=60, check=True)


def drive(seconds):
    """Moves north at about 11 m/s, one position a second."""
    global latitude
    for _ in range(seconds):
        latitude += 0.0001
        adb("emu", "geo", "fix", "-0.1200", f"{latitude:.6f}", "10", "8", "21.6")
        time.sleep(1)


def metric(title):
    """The value shown under a metric card's title."""
    # Right after a restart or a system dialog, the card may not be readable yet.
    for _ in range(5):
        wait_for(title)
        nodes = screen()
        card = next((n for n in nodes if n[0] == title), None)
        if card:
            _, x, y = card
            below = [n for n in nodes if n[2] > y and abs(n[1] - x) < 150]
            if below:
                return min(below, key=lambda n: n[2])[0]
        time.sleep(1)
    raise AssertionError(f"No value for '{title}'. Screen: {labels()}")


def trip():
    return {title: metric(title) for title in ("MAX", "AVERAGE", "DISTANCE")}


def number(value):
    return float(re.match(r"[\d.,]+", value).group().replace(",", ""))


def metres(distance):
    factor = {"m": 1, "km": 1000, "ft": 0.3048, "mi": 1609.344}[distance.split()[-1]]
    return number(distance) * factor


def launch(expect="About"):
    shell(f"am start -W -n {PACKAGE}/.MainActivity")
    wait_for(expect, 90)


def kill_process():
    shell(f"am force-stop {PACKAGE}")
    assert not shell(f"pidof {PACKAGE}", check=False).strip(), "App process is still running"


def step(message):
    print(f"--- {message}", flush=True)


def run(apk):
    step("Install the release APK")
    adb("install", "-r", apk)
    for permission in ("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"):
        shell(f"pm grant {PACKAGE} android.permission.{permission}")
    shell("cmd location set-location-enabled true")
    shell("settings put system accelerometer_rotation 0")
    shell("settings put system user_rotation 0")
    step("Accept the Terms of Use on first launch")
    launch("I accept")
    tap("I accept")
    wait_for("About")

    step("Select MPH, then track a simulated drive")
    tap("KM/H")
    wait_for("MPH")
    press("START")
    drive(25)
    screenshot("tracking")
    driving = trip()
    print(driving)
    assert metres(driving["DISTANCE"]) > 50, f"No distance recorded: {driving}"
    assert number(driving["MAX"]) > 0, f"No maximum recorded: {driving}"
    assert number(driving["AVERAGE"]) > 0, f"No average recorded: {driving}"
    assert number(driving["MAX"]) < 60, f"Implausible maximum for a 25 mph drive: {driving}"

    step("The full map shows the trip being driven")
    press("Open map")
    wait_for("STOP")
    time.sleep(8)
    screenshot("map")
    tap("Back")
    wait_for("About")

    step("Stop saves the trip, and it can be continued")
    press("STOP")
    wait_for("TRIP SAVED")
    screenshot("trip-saved")
    press("Continue this trip")
    wait_for("STOP")
    assert metres(metric("DISTANCE")) >= metres(driving["DISTANCE"]), "The continued trip lost distance"
    press("STOP")
    press("DONE")
    wait_for("START")
    assert "DISTANCE" not in labels(), "Figures still shown after stopping"

    step("Screen-off recording keeps counting while another screen is open")
    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS", check=False)
    toggle_screen_off_recording(confirm=True)
    press("START")
    drive(10)
    before_leaving = metres(metric("DISTANCE"))
    shell("input keyevent KEYCODE_HOME")
    drive(20)
    screenshot("home-while-recording")
    launch("STOP")
    after_return = metres(metric("DISTANCE"))
    assert after_return > before_leaving + 100, f"Not recorded away from the app: {before_leaving} -> {after_return}"
    press("STOP")
    press("DONE")
    wait_for("START")
    toggle_screen_off_recording(confirm=False)

    step("A process killed mid-drive keeps the periodically saved trip")
    press("START")
    drive(25)
    before_kill = trip()
    kill_process()
    launch()
    restored = trip()
    print(before_kill, restored)
    # Up to one save interval of driving (about 55 m) may be lost.
    assert metres(restored["DISTANCE"]) > 0, "Nothing was saved while driving"
    assert metres(restored["DISTANCE"]) >= metres(before_kill["DISTANCE"]) - 120, "Too much was lost"
    assert "MPH" in labels(), "Unit was not restored"
    kill_process()
    launch()
    assert trip() == restored, f"Expected {restored}, got {trip()}"

    step("About screen and debug logs")
    tap("About")
    wait_for("No ads. Ever.")
    screenshot("about")
    scroll_to("Debug logs")
    tap("Debug logs")
    wait_for("DEBUG LOGS")
    screenshot("debug-logs")
    tap("BACK")
    tap("Back")
    wait_for("About")

    step("Landscape layout")
    shell("settings put system user_rotation 1")
    time.sleep(3)
    wait_for("About")
    screenshot("landscape")
    assert trip() == restored, "Rotation changed the trip"

    step("Stopping an open trip saves it, and the summary survives a restart")
    press("Stop and save", x_fraction=0.75)
    wait_for("TRIP SAVED")
    shell("settings put system user_rotation 0")
    time.sleep(3)
    kill_process()
    launch("TRIP SAVED")
    press("DONE")
    wait_for("START")
    screenshot("after-stop")

    step("The saved trips are listed and can be deleted")
    tap("Trips")
    wait_for("Trip options")
    wait_for("Export all trips (3)")
    screenshot("past-trips")
    tap("More options")
    tap("Delete all trips")
    tap("DELETE ALL")
    wait_for("No saved trips yet. A trip is saved when you press Stop.")


def main():
    OUTPUT.mkdir(exist_ok=True)
    try:
        run(sys.argv[1])
        crashes = adb("logcat", "-d", "-b", "crash")
        assert PACKAGE not in crashes, f"The app crashed:\n{crashes}"
        print("Release smoke test passed")
    except BaseException:
        screenshot("failure")
        raise
    finally:
        (OUTPUT / "logcat.txt").write_text(adb("logcat", "-d", check=False), errors="replace")


if __name__ == "__main__":
    main()
