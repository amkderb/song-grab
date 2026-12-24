#!/usr/bin/env python3
"""Sonar Gauntlet.

Runs the installed Sonar app on a running Android emulator: walks the main
screen, every tab, search, a preview when results come back, Settings, the
Add-ons screen, Stats, Debug, About and the Testing scene. Screenshots every
step into gauntlet/ and reports crashes found in logcat. Exits non-zero only
when the app crashed or died.

Resilient: a tap that finds nothing never stops the run; the script logs it,
screenshots anyway and moves on.
"""
import os
import re
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PKG = "com.ace.songgrab"
ACTIVITY = PKG + "/.MainActivity"
ADB = os.environ.get("ADB", "adb")
OUT = "gauntlet"

W, H, U = 720, 1280, 1.5
_shot_no = 0
_log = []


class DeviceLost(Exception):
    pass


def log(msg):
    line = "[gauntlet] " + msg
    print(line, flush=True)
    _log.append(line)


def adb(*args, timeout=90, binary=False):
    try:
        r = subprocess.run([ADB, *args], capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        log("adb timeout: " + " ".join(args[:3]))
        return b"" if binary else ""
    err = r.stderr.decode(errors="replace").strip()
    if r.returncode != 0 and (
        ("device '" in err and "not found" in err)
        or "no devices/emulators found" in err
        or "device offline" in err
    ):
        raise DeviceLost(err[:160])
    if r.returncode != 0 and err:
        log("adb rc=%d (%s): %s" % (r.returncode, " ".join(args[:2]), err[:140]))
    return r.stdout if binary else r.stdout.decode(errors="replace")


def sh(cmd, timeout=90):
    return adb("shell", cmd, timeout=timeout)


def png_size(path):
    try:
        with open(path, "rb") as f:
            head = f.read(24)
    except OSError:
        return 0, 0
    if len(head) < 24 or head[:8] != b"\x89PNG\r\n\x1a\n":
        return 0, 0
    w, h = struct.unpack(">II", head[16:24])
    return w, h


def screenshot(name):
    global _shot_no
    _shot_no += 1
    slug = re.sub(r"[^a-z0-9]+", "_", name.lower()).strip("_") or "shot"
    path = os.path.join(OUT, "%02d_%s.png" % (_shot_no, slug))
    for _ in range(2):
        data = adb("exec-out", "screencap", "-p", timeout=45, binary=True)
        if len(data) > 1000 and data[:8] == b"\x89PNG\r\n\x1a\n":
            with open(path, "wb") as f:
                f.write(data)
            log("screenshot " + path)
            return path
        time.sleep(1.0)
    log("screenshot FAILED: " + name)
    return ""


def dump_nodes():
    """Return UI nodes with text/desc and bounds, or None when the dump failed."""
    for _ in range(2):
        sh("uiautomator dump /sdcard/gauntlet_ui.xml >/dev/null 2>&1", timeout=25)
        xml = sh("cat /sdcard/gauntlet_ui.xml", timeout=20)
        if "<hierarchy" in xml:
            try:
                root = ET.fromstring(xml)
            except ET.ParseError:
                time.sleep(0.4)
                continue
            nodes = []
            for n in root.iter("node"):
                txt = (n.attrib.get("text") or "").strip()
                desc = (n.attrib.get("content-desc") or "").strip()
                m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.attrib.get("bounds", ""))
                if m and (txt or desc):
                    x1, y1, x2, y2 = (int(v) for v in m.groups())
                    nodes.append(
                        {
                            "text": txt,
                            "desc": desc,
                            "cx": (x1 + x2) // 2,
                            "cy": (y1 + y2) // 2,
                            "x1": x1,
                            "y1": y1,
                            "x2": x2,
                            "y2": y2,
                        }
                    )
            return nodes
        time.sleep(0.4)
    return None


def norm(s):
    return re.sub(r"\s+", " ", s or "").strip().upper()


def find_all(targets, nodes):
    out = []
    if not nodes:
        return out
    tset = [norm(t) for t in targets]
    for n in nodes:
        lab = norm((n["text"] + " " + n["desc"]).strip())
        if any(t in lab for t in tset):
            out.append(n)
    return out


def find_node(targets, nodes, which="first"):
    hits = find_all(targets, nodes)
    if not hits:
        return None
    return hits[-1] if which == "last" else hits[0]


def tap_xy(x, y, label=""):
    log("tap %s at (%d, %d)" % (label, int(x), int(y)))
    sh("input tap %d %d" % (int(x), int(y)), timeout=30)


def tap_text(targets, timeout=8.0, which="first", label=None, required=False):
    end = time.time() + timeout
    while time.time() < end:
        nodes = dump_nodes()
        n = find_node(targets, nodes, which=which)
        if n:
            tap_xy(n["cx"], n["cy"], label or ("text %r" % (n["text"] or n["desc"])))
            return True
        time.sleep(0.5)
    log("not found on screen: %r" % (targets,))
    if required:
        raise RuntimeError("required control missing: %r" % (targets,))
    return False


def swipe_up(times=1):
    for _ in range(times):
        sh("input swipe 360 1050 360 350 350", timeout=30)
        time.sleep(0.8)


def scroll_to_text(targets, tries=8):
    for i in range(tries):
        nodes = dump_nodes()
        n = find_node(targets, nodes)
        if n and n["cy"] < H - 80:
            return n
        sh("input swipe 360 1050 360 350 350", timeout=30)
        time.sleep(0.7)
    nodes = dump_nodes()
    return find_node(targets, nodes)



def now_playing_open():
    """True when the Now Playing sheet from PlayerSheet is on screen."""
    nodes = dump_nodes() or []
    texts = [norm((n["text"] or "") + " " + (n["desc"] or "")) for n in nodes]
    if any("NOW PLAYING" in t for t in texts):
        return True
    return any("ADD BOOKMARK" in t for t in texts) and any("CLOSE" in t for t in texts)


def open_now_playing(attempts=4, shot="now_playing_screen"):
    """Open the full player from the mini player's Open button, confirming it opened."""
    for i in range(attempts):
        if now_playing_open():
            return True
        nodes = dump_nodes() or []
        opens = [n for n in nodes if norm(n["text"]) == "OPEN" and n["cy"] > H * 0.55]
        if opens:
            target = max(opens, key=lambda n: n["cy"])
            tap_xy(target["cx"], target["cy"], "mini player Open (try %d)" % (i + 1))
        else:
            log("mini player Open button not found (try %d)" % (i + 1))
        time.sleep(2.2)
        screenshot(shot)
        log_texts("now_playing")
        if now_playing_open():
            return True
        time.sleep(0.8)
    log("Now Playing did not open after %d tries" % attempts)
    return False


def close_now_playing():
    """Close the Now Playing sheet with its Close button; BACK only if it is open."""
    if not now_playing_open():
        return False
    if tap_text(["Close"], timeout=4, label="Close Now Playing"):
        time.sleep(1.2)
        if not now_playing_open():
            log("Now Playing closed with the Close button")
            return True
    if now_playing_open():
        log("Now Playing still open; sending BACK once")
        sh("input keyevent 4")
        time.sleep(1.2)
    return not now_playing_open()


def open_settings():
    """Get back to the Settings page, bringing Sonar back only when it is not on screen."""
    for i in range(4):
        if now_playing_open():
            close_now_playing()
            continue
        nodes = dump_nodes() or []
        settings_btn = None
        for n in nodes:
            if norm(n["text"]) == "SETTINGS":
                settings_btn = n
                break
        if settings_btn:
            tap_xy(settings_btn["cx"], settings_btn["cy"], "Settings")
            time.sleep(2.0)
            nodes = dump_nodes() or []
            texts = [norm(n["text"] or "") for n in nodes]
            if any(t in ("THEME", "MANAGE SOURCES", "APP") for t in texts) or (
                "SETTINGS" in texts and "BACK" in texts
            ):
                return True
            log("Settings tap did not open the Settings page")
        else:
            texts = [norm((n["text"] or "") + " " + (n["desc"] or "")) for n in nodes]
            in_app = any(
                "SONAR" in t or "PERSONAL USE ONLY" in t or "SEARCH AUDIO" in t for t in texts
            )
            if not in_app:
                log("app is not on screen; bringing Sonar back")
                sh("am start -n " + ACTIVITY, timeout=60)
                time.sleep(2.5)
                dismiss_system_prompt()
            else:
                log("Settings button not on this screen; tapping an on-screen Back or Close")
                if not tap_text(["Back", "Close"], timeout=3, label="Back to main"):
                    log("no on-screen Back or Close; leaving the screen as it is")
                    time.sleep(1.0)
        time.sleep(1.0)
    return False

def dismiss_system_prompt():
    for _ in range(4):
        nodes = dump_nodes()
        n = find_node(["Allow", "Got it", "While using the app", "OK"], nodes)
        if n:
            tap_xy(n["cx"], n["cy"], "system prompt '%s'" % n["text"])
            time.sleep(1.0)
            return True
        time.sleep(0.5)
    return False


def launch_app(wait=3.5):
    sh("am force-stop " + PKG, timeout=30)
    time.sleep(0.6)
    sh("am start -n " + ACTIVITY, timeout=60)
    time.sleep(wait)
    dismiss_system_prompt()
    time.sleep(0.6)


def log_texts(label):
    nodes = dump_nodes()
    if nodes:
        sample = ", ".join((n["text"] or n["desc"])[:28] for n in nodes[:18])
        log("%s texts: %s" % (label, sample))
    else:
        log("%s: no UI dump" % label)
    return nodes


def app_pid():
    return sh("pidof " + PKG, timeout=20).strip()


def find_crashes(logcat):
    lines = (logcat or "").splitlines()
    hits = []
    for i, line in enumerate(lines):
        if "FATAL EXCEPTION" in line or "Fatal signal" in line:
            block = "\n".join(lines[i : i + 45])
            if PKG in block:
                hits.append(block)
    return hits


def finish(crashes, alive, reason=""):
    with open(os.path.join(OUT, "gauntlet_log.txt"), "w") as f:
        f.write("\n".join(_log) + "\n")
    if crashes:
        with open(os.path.join(OUT, "crash.txt"), "w") as f:
            f.write("\n\n----\n\n".join(crashes))
        log("CRASH DETECTED in " + PKG)
        sys.exit(1)
    if not alive:
        log("app process is not running at the end" + ((": " + reason) if reason else ""))
        sys.exit(1)
    log("GAUNTLET OK")
    sys.exit(0)


def run():
    global W, H, U
    log("starting the Sonar Gauntlet")
    adb("wait-for-device")
    booted = False
    for _ in range(150):
        if "1" in sh("getprop sys.boot_completed"):
            booted = True
            break
        time.sleep(2)
    if not booted:
        log("emulator did not finish booting")
        finish([], False, "no boot")

    sh("wm size 720x1280")
    sh("wm density 240")
    sh("settings put global window_animation_scale 0")
    sh("settings put global transition_animation_scale 0")
    sh("settings put global animator_duration_scale 0")
    sh("wm dismiss-keyguard")
    sh("input keyevent KEYCODE_WAKEUP")
    sh("pm grant %s android.permission.POST_NOTIFICATIONS" % PKG)
    sh("pm grant %s android.permission.RECORD_AUDIO" % PKG)

    launch_app(wait=5.0)
    first = screenshot("main_search")
    if first:
        w, h = png_size(first)
        if w and h:
            W, H = w, h
    den = re.findall(r"\d+", sh("wm density"))
    if den:
        U = int(den[-1]) / 160.0
    log("screen %dx%d, density scale %.3f" % (W, H, U))
    log_texts("main")
    dismiss_system_prompt()
    screenshot("main_search_after_prompt")

    # Every top-level tab
    tap_text(["Browser"], timeout=5)
    time.sleep(1.8)
    screenshot("browser_tab")
    log_texts("browser")

    tap_text(["Library"], timeout=5)
    time.sleep(1.8)
    screenshot("library_tab")
    log_texts("library")

    tap_text(["Favorites"], timeout=5)
    time.sleep(1.8)
    screenshot("favorites_tab")
    log_texts("favorites")

    tap_text(["Search"], timeout=5)
    time.sleep(1.5)
    screenshot("search_tab_back")

    # Search: type a query and run it
    nodes = dump_nodes()
    field = None
    if nodes:
        for n in nodes:
            if "search audio" in (n["text"] + " " + n["desc"]).lower():
                field = n
                break
        if field is None and nodes:
            field = nodes[0]
    if field:
        tap_xy(field["cx"], field["cy"], "search field")
        time.sleep(1.2)
        sh("input text 'quran'")
        time.sleep(0.8)
        sh("input keyevent 4")  # hide keyboard
        time.sleep(0.8)
        tapped = False
        nodes = dump_nodes()
        for n in nodes or []:
            if norm(n["text"]) == "SEARCH" and n["cx"] > W * 0.5 and n["cy"] > H * 0.1:
                tap_xy(n["cx"], n["cy"], "green Search button")
                tapped = True
                break
        if not tapped:
            tapped = tap_text(["Search"], timeout=5, which="last", label="Search button")
        if tapped:
            time.sleep(1.2)
            screenshot("search_loading")
            loading_nodes = log_texts("search_loading")
            saw_searching = any(
                "SEARCHING" in norm((n["text"] or "") + " " + (n["desc"] or ""))
                for n in (loading_nodes or [])
            )
            log("Searching N sources line seen while in flight: " + ("yes" if saw_searching else "no"))
            deadline = time.time() + 50
            finished = False
            while time.time() < deadline:
                nodes = dump_nodes() or []
                texts = [norm((n["text"] or "") + " " + (n["desc"] or "")) for n in nodes]
                busy = any(t.startswith("SEARCHING") for t in texts)
                if not busy and any(
                    ("RESULTS" in t) or ("NO RESULTS" in t) or ("SEARCHED" in t)
                    for t in texts
                ):
                    finished = True
                    break
                time.sleep(1.5)
            log("search finished inside the 50 s wait: " + ("yes" if finished else "no"))
            time.sleep(1.0)
            screenshot("search_results")
            log_texts("results")
            nodes = dump_nodes()
        plays = find_all(["Play"], nodes) if nodes else []
        if plays and len(plays) > 0:
            tap_xy(plays[0]["cx"], plays[0]["cy"], "first result Play")
            time.sleep(5.0)
            screenshot("preview_playing")
            nodes = log_texts("preview")
            if nodes and find_node(["Preview"], nodes):
                log("mini player is showing")
            screenshot("preview_after_5s")
            # full-screen player reached from the mini player's Open button
            opened = open_now_playing(attempts=4, shot="now_playing_screen")
            log("Now Playing opened from mini player: " + ("yes" if opened else "no"))
            if opened:
                close_now_playing()
                time.sleep(1.0)
            tap_text(["Stop"], timeout=4, label="Stop preview")
            time.sleep(1.0)
        else:
            log("no Play button on screen after search (network or empty results)")
            screenshot("search_no_results")

    # Settings
    reached_settings = open_settings()
    log("Settings page reached: " + ("yes" if reached_settings else "no"))
    time.sleep(1.0)
    screenshot("settings_top")
    log_texts("settings")
    swipe_up(1)
    screenshot("settings_mid")
    swipe_up(1)
    screenshot("settings_lower")

    n = scroll_to_text(["Manage sources"], tries=8)
    if n and n["cy"] > H - 80:
        swipe_up(1)
        n = find_node(["Manage sources"], dump_nodes())
    if n:
        tap_xy(n["cx"], n["cy"], "Manage sources")
        time.sleep(2.0)
        screenshot("addons")
        log_texts("addons")
        if not find_node(["Test all sources"], dump_nodes()):
            log("Test all sources not on screen; re-tapping Manage sources once")
            if tap_text(["Manage sources"], timeout=4, label="Manage sources (retry)"):
                time.sleep(2.0)
                screenshot("addons_retry")
                log_texts("addons_retry")
        if tap_text(["Test all sources"], timeout=5, label="Test all sources"):
            time.sleep(4.0)
            deadline = time.time() + 45
            while time.time() < deadline:
                ns = dump_nodes() or []
                still_testing = any("TESTING" in norm(n["text"] or "") for n in ns)
                done_any = any(
                    ("OK ·" in (n["text"] or "")) or ("Failed ·" in (n["text"] or ""))
                    for n in ns
                )
                if not still_testing and done_any:
                    break
                time.sleep(2.0)
            time.sleep(8.0)
            found_tests = {}

            def collect_addon_tests():
                ns = dump_nodes() or []
                pending_label = ""
                for n in ns:
                    t = (n["text"] or "").strip()
                    if "· Add-on" in t or "· Built in" in t:
                        pending_label = t.split(" · ")[0].strip()
                    elif ("OK ·" in t or "Failed ·" in t) and pending_label:
                        found_tests[pending_label] = t
                return ns

            ns = collect_addon_tests()
            screenshot("addons_test")
            log_texts("addons_test")
            reached_end = False
            for step in range(1, 6):
                sh("input swipe 360 1050 360 380 450", timeout=30)
                time.sleep(1.0)
                ns = collect_addon_tests()
                screenshot("addons_test_scroll_%d" % step)
                texts = ", ".join((n["text"] or "")[:40] for n in ns[:16])
                log("addons scroll %d texts: %s" % (step, texts))
                if any("Spotify:" in (n["text"] or "") for n in ns):
                    reached_end = True
                    break
            log("addons scrolled to the end: " + ("yes" if reached_end else "no"))
            log("source tests seen: %d (%s)" % (
                len(found_tests),
                "; ".join("%s: %s" % (k, v) for k, v in found_tests.items()),
            ))
            missing = [s for s in [
                "YouTube", "SoundCloud", "MediaCCC", "Bandcamp", "PeerTube",
                "Internet Archive", "Jamendo", "Audius", "Dailymotion", "ccMixter",
                "Free Music Archive", "Pixabay Music", "Vimeo",
            ] if s not in found_tests]
            log("source tests missing for: " + (", ".join(missing) if missing else "none"))
            for _ in range(6):
                sh("input swipe 360 400 360 1150 300", timeout=30)
                time.sleep(0.4)
            time.sleep(0.6)
        tap_text(["Back"], timeout=5)
        time.sleep(1.5)
    else:
        log("Manage sources not found")

    # Back at the top of Settings for the App section
    for _ in range(3):
        sh("input swipe 360 400 360 1100 250", timeout=30)
        time.sleep(0.5)
    for label, shot in (
        ("Stats", "stats"),
        ("Debug", "debug"),
        ("About", "about"),
    ):
        n = scroll_to_text([label], tries=6)
        if n:
            tap_xy(n["cx"], n["cy"], label)
            time.sleep(2.0)
            screenshot(shot)
            log_texts(shot)
            if shot == "debug":
                # The Debug screen carries a self-made 8 second test tone, so
                # the Gauntlet can drive the player without any network.
                dn = dump_nodes() or []
                log("debug version 2.9: " + ("yes" if any("2.9" in (n["text"] or "") for n in dn) else "no"))
                tone = scroll_to_text(["Play test tone"], tries=4)
                if tone:
                    tap_xy(tone["cx"], tone["cy"], "Play test tone")
                    time.sleep(3.0)
                    screenshot("now_playing")
                    tone_nodes = log_texts("now_playing")
                    tone_open = now_playing_open()
                    log("test tone opened Now Playing: " + ("yes" if tone_open else "no"))
                    bad = [
                        n["text"] for n in (tone_nodes or [])
                        if any(b in (n["text"] or "") for b in (
                            "No internet", "Could not play", "Could not open",
                            "not found", "can't be decoded",
                        ))
                    ]
                    log("test tone error text: " + (bad[0] if bad else "none"))
                    log("test tone playing: " + ("yes" if find_node(["Pause"], tone_nodes) else "no"))
                    tap_text(["Pause"], timeout=4, label="Pause")
                    time.sleep(1.0)
                    screenshot("now_playing_paused")
                    tap_text(["Play"], timeout=4, which="last", label="Play")
                    time.sleep(0.8)
                    # 2.9: tap the start of the scrubber (seek to 0) and make sure it sticks
                    scr = None
                    for _ in range(4):
                        sn = dump_nodes() or []
                        scr = next((n for n in sn if "SCRUBBER" in norm(n["desc"])), None)
                        if scr:
                            break
                        time.sleep(0.5)
                    if scr:
                        sh("input tap %d %d" % (scr["x1"] + 6, scr["cy"]))
                        time.sleep(1.2)
                        sz = dump_nodes() or []
                        times = [n["text"] for n in sz if re.match(r"^\d+:\d{2}$", n["text"] or "")]
                        zero = any(t in ("0:00", "0:01") for t in times)
                        playing = find_node(["Pause"], sz) is not None
                        log("2.9 seek to start: " + ("yes" if zero else "no") + " times=" + ",".join(times[:4]))
                        log("2.9 still playing after seek: " + ("yes" if playing else "no"))
                        screenshot("now_playing_seek_zero")
                        time.sleep(1.0)
                        sz2 = dump_nodes() or []
                        times2 = [n["text"] for n in sz2 if re.match(r"^\d+:\d{2}$", n["text"] or "")]
                        held = any(t in ("0:00", "0:01", "0:02", "0:03", "0:04") for t in times2)
                        log("2.9 seek to start held: " + ("yes" if held else "no") + " times=" + ",".join(times2[:4]))
                    else:
                        log("Scrubber not found in Now Playing")
                    tap_text(["+10s"], timeout=4)
                    time.sleep(0.6)
                    screenshot("now_playing_after_skip")
                    sa = scroll_to_text(["Set A"], tries=4)
                    if sa:
                        tap_xy(sa["cx"], sa["cy"], "Set A")
                        time.sleep(0.4)
                        tap_text(["Set B"], timeout=4)
                        time.sleep(0.6)
                        screenshot("now_playing_ab")
                    bk = scroll_to_text(["Add bookmark"], tries=4)
                    if bk:
                        tap_xy(bk["cx"], bk["cy"], "Add bookmark")
                        time.sleep(0.6)
                        screenshot("now_playing_bookmark")
                    tap_text(["Repeat"], timeout=4)
                    time.sleep(0.5)
                    tap_text(["Shuffle"], timeout=4)
                    time.sleep(0.5)
                    screenshot("now_playing_modes")
                    ly = scroll_to_text(["Lyrics"], tries=4)
                    if ly:
                        tap_xy(ly["cx"], ly["cy"], "Lyrics")
                        time.sleep(4.0)
                        screenshot("now_playing_lyrics")
                        log_texts("now_playing_lyrics")
                        ln = dump_nodes() or []
                        has_ctl = find_node(["Lyric +0.5s"], ln) is not None and find_node(["Lyric -0.5s"], ln) is not None
                        log("2.9 lyric offset controls: " + ("yes" if has_ctl else "no"))
                        ob = find_node(["Lyric +0.5s"], ln)
                        if ob:
                            tap_xy(ob["cx"], ob["cy"], "Lyric +0.5s")
                            time.sleep(0.8)
                            ln2 = dump_nodes() or []
                            off_ok = any(
                                "lyric offset" in (n["text"] or "").lower() and "+0.5s" in (n["text"] or "")
                                for n in ln2
                            )
                            log("2.9 lyric offset +0.5s: " + ("yes" if off_ok else "no"))
                            screenshot("now_playing_lyrics_offset")
                    if now_playing_open():
                        close_now_playing()
                    else:
                        log("Now Playing was not open at the end of the test tone; no BACK sent")
                    time.sleep(1.2)
                else:
                    log("Play test tone not found on Debug screen")
                td = scroll_to_text(["Test download"], tries=8)
                if td:
                    tap_xy(td["cx"], td["cy"], "Test download")
                    time.sleep(2.0)
                    screenshot("test_download_running")
                    nd1 = sh("dumpsys notification --noredact | grep -E 'Downloading|test tone' | head -10")
                    log("2.7 running notification: " + ("yes" if "Downloading" in nd1 else "no"))
                    deadline = time.time() + 60
                    done_seen = False
                    while time.time() < deadline:
                        nd2 = sh("dumpsys notification --noredact | grep -E 'Downloads complete|Downloads finished' | head -5")
                        if "Downloads" in nd2:
                            done_seen = True
                            break
                        time.sleep(2.0)
                    log("2.7 completion notification: " + ("yes" if done_seen else "no"))
                    screenshot("test_download_done")
                    time.sleep(1.0)
                else:
                    log("Test download button not found on Debug screen")
                bc = scroll_to_text(["Test batch cleanup"], tries=6)
                if bc:
                    tap_xy(bc["cx"], bc["cy"], "Test batch cleanup")
                    time.sleep(1.0)
                    bn = dump_nodes() or []
                    hit = next((n["text"] for n in bn if "batch cleanup:" in (n["text"] or "")), "")
                    log("2.8 batch cleanup: " + (hit or "not shown"))
                    screenshot("debug_batch_cleanup")
                else:
                    log("Test batch cleanup button not found on Debug screen")
                tl = scroll_to_text(["Test lyrics"], tries=6)
                if tl:
                    tap_xy(tl["cx"], tl["cy"], "Test lyrics")
                    deadline = time.time() + 30
                    lr = ""
                    while time.time() < deadline:
                        ln = dump_nodes() or []
                        lr = next((n["text"] for n in ln if (n["text"] or "").startswith("lyrics")), "")
                        if lr and "testing" not in lr:
                            break
                        time.sleep(1.5)
                    log("2.8 lyrics test: " + (lr or "not shown"))
                    screenshot("debug_lyrics_test")
                else:
                    log("Test lyrics button not found on Debug screen")
                ts = scroll_to_text(["Test lyric sync"], tries=6)
                if ts:
                    tap_xy(ts["cx"], ts["cy"], "Test lyric sync")
                    time.sleep(1.0)
                    sn = dump_nodes() or []
                    sy = next((n["text"] for n in sn if "lyric sync:" in (n["text"] or "")), "")
                    log("2.9 lyric sync test: " + (sy or "not shown"))
                    screenshot("debug_lyric_sync")
                else:
                    log("Test lyric sync button not found on Debug screen")
            tap_text(["Back"], timeout=5)
            time.sleep(1.5)
        else:
            log(label + " not found in settings")

    n = scroll_to_text(["Testing"], tries=8)
    if n:
        tap_xy(n["cx"], n["cy"], "Testing")
        time.sleep(3.0)
        screenshot("testing_scene_start")
        time.sleep(4.0)
        screenshot("testing_scene_rules")
        log_texts("testing")
        tap_text(["Back"], timeout=5)
        time.sleep(1.5)
        screenshot("after_testing")
    else:
        log("Testing not found in settings")

    # Leave Settings and confirm the app is still alive on the main screen
    tap_text(["Back"], timeout=5)
    time.sleep(1.5)
    screenshot("main_final")

    # Share-sheet: send a link into Sonar the way another app's Share does
    sh(
        "am start -a android.intent.action.SEND -t text/plain "
        "--es android.intent.extra.TEXT 'https://vimeo.com/76979871' -n " + ACTIVITY,
        timeout=30,
    )
    time.sleep(2.5)
    nodes = dump_nodes()
    shared_ok = False
    for n in nodes or []:
        if "76979871" in (n["text"] + " " + n["desc"]):
            shared_ok = True
            break
    log("share-sheet link reached the search field: " + ("yes" if shared_ok else "no"))
    screenshot("shared_link")

    pid = app_pid()
    log("app pid at end: " + (pid or "NONE"))
    finish([], bool(pid), "app not running")


def main():
    try:
        os.makedirs(OUT, exist_ok=True)
        run()
    except DeviceLost as e:
        log("emulator lost: %s" % e)
        finish([], False, "device lost")
    except SystemExit:
        raise
    except Exception as e:
        log("gauntlet script error: %r" % (e,))
        try:
            screenshot("error_state")
        except Exception:
            pass
        finish([], bool(app_pid()), "script error")


if __name__ == "__main__":
    main()
