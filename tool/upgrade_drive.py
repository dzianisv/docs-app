#!/usr/bin/env python3
"""Drive the v0.1.6 app's real UI on the emulator (upgrade job).

Seeds the old app's index through its own flows:
  onboarding (permissions pre-granted; the finish button is the app's)
  -> tap UpgradeContract.pdf in the grid -> Inbox -> tap ITS Accept
  -> Home -> tap PXL_upgrade.jpg in the grid -> Inbox (stays pending)

Everything is found by visible text / content-description in
uiautomator dumps; failures print the last dump's texts and exit 1.
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PKG = "com.dzianisv.docsapp"
ACT = f"{PKG}/com.dzianisv.docsapp.ui.MainActivity"


def adb(*args, check=True):
    r = subprocess.run(["adb", *args], capture_output=True, text=True)
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed: {r.stdout} {r.stderr}")
    return r.stdout


def dump():
    adb("shell", "uiautomator", "dump", "/sdcard/window_dump.xml", check=False)
    xml = adb("exec-out", "cat", "/sdcard/window_dump.xml", check=False)
    try:
        return ET.fromstring(xml)
    except ET.ParseError:
        return None


def nodes(root):
    out = []
    if root is None:
        return out
    for n in root.iter("node"):
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
        if not m:
            continue
        x1, y1, x2, y2 = (int(v) for v in m.groups())
        out.append({
            "text": n.get("text", ""),
            "desc": n.get("content-desc", ""),
            "cx": (x1 + x2) // 2,
            "cy": (y1 + y2) // 2,
            "y1": y1,
        })
    return out


def tap(x, y):
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(1.5)


def swipe_up():
    adb("shell", "input", "swipe", "540", "1500", "540", "700", "400")
    time.sleep(1.2)


def dismiss_anr(ns):
    """A system '... isn't responding' dialog (seen on the loaded CI
    emulator) blocks the whole screen; 'Wait' is the only safe tap."""
    if any("isn't responding" in n["text"] for n in ns):
        for n in ns:
            if n["text"] == "Wait":
                tap(n["cx"], n["cy"])
                return True
    return False


def wait_for(pred, timeout=60, scroll=False, what=""):
    deadline = time.time() + timeout
    last = []
    while time.time() < deadline:
        ns = nodes(dump())
        last = ns
        if dismiss_anr(ns):
            time.sleep(2)
            continue
        hit = pred(ns)
        if hit is not None:
            return hit
        if scroll:
            swipe_up()
        else:
            time.sleep(2)
    texts = sorted({n["text"] for n in last if n["text"]})[:40]
    descs = sorted({n["desc"] for n in last if n["desc"]})[:20]
    print(f"TIMEOUT waiting for {what}\ntexts={texts}\ndescs={descs}", file=sys.stderr)
    sys.exit(1)


def by_text(substr):
    def pred(ns):
        for n in ns:
            if substr in n["text"]:
                return n
        return None
    return pred


def by_text_bottom(substr):
    def pred(ns):
        hits = [n for n in ns if n["text"] == substr]
        return max(hits, key=lambda n: n["y1"]) if hits else None
    return pred


def main():
    # Permissions first, so the onboarding lands on its finish step.
    adb("shell", "pm", "grant", PKG, "android.permission.READ_MEDIA_IMAGES", check=False)
    adb("shell", "cmd", "appops", "set", "--uid", PKG, "MANAGE_EXTERNAL_STORAGE", "allow", check=False)
    adb("shell", "am", "start", "-n", ACT)
    time.sleep(3)

    # Onboarding: prefer the real finish button; fall back to the
    # explicit continue-without-access button, then to step 1.
    def onboarding_pred(ns):
        for want in ("See my documents", "Continue without full access", "Allow access to documents"):
            for n in ns:
                if n["text"] == want:
                    return (want, n)
        return None

    # Tap whichever onboarding button is on screen, repeatedly, until
    # the main UI (Home tab) appears. A single tap is not reliable:
    # run 51705939798 sat on the ready screen ("See my documents"
    # visible in the timeout dump) for the whole grid wait — the tap
    # raced the system all-files-access step. If a system settings
    # page intervenes (no onboarding button, no Home tab), go Back.
    deadline = time.time() + 180
    while time.time() < deadline:
        ns = nodes(dump())
        if dismiss_anr(ns):
            time.sleep(2)
            continue
        hit = onboarding_pred(ns)
        if hit is not None:
            _, node = hit
            tap(node["cx"], node["cy"])
            time.sleep(3)
            continue
        if any(n["text"] == "Home" for n in ns):
            break
        adb("shell", "input", "keyevent", "KEYCODE_BACK", check=False)
        time.sleep(2)

    # Grid: tap the PDF -> Inbox -> accept THAT item (the Accept whose
    # row shows the contract name; a seeded txt row may also be listed).
    node = wait_for(by_text("UpgradeContract.pdf"), timeout=90, scroll=True, what="PDF grid card")
    tap(node["cx"], node["cy"])

    def accept_for_contract(ns):
        # The v0.1.6 pipeline renames the tapped PDF in the Inbox: the
        # pending row shows the PROPOSED name ("Other_Undated.pdf"),
        # not the file name "UpgradeContract.pdf" — the v0.1.13 run
        # timed out waiting for an anchor that never appears. The PDF
        # row is the pending item whose name ends in .pdf (the seeded
        # txt row ends in .txt).
        anchors = [n for n in ns if n["text"].endswith(".pdf")]
        if not anchors:
            anchors = [n for n in ns if "UpgradeContract" in n["text"]]
        accepts = [n for n in ns if n["desc"] == "Accept"]
        if not anchors or not accepts:
            return None
        anchor = anchors[0]
        return min(accepts, key=lambda a: abs(a["cy"] - anchor["cy"]))

    node = wait_for(accept_for_contract, timeout=90, what="Accept for the contract")
    tap(node["cx"], node["cy"])
    time.sleep(2)

    # Home again, tap the camera photo -> lands in the Inbox as a
    # pending item; leave it there for the upgrade to purge.
    node = wait_for(by_text_bottom("Home"), timeout=30, what="Home tab")
    tap(node["cx"], node["cy"])
    node = wait_for(by_text("PXL_upgrade.jpg"), timeout=90, scroll=True, what="photo grid card")
    tap(node["cx"], node["cy"])
    # The photo's proposal must be listed in the Inbox — an "Accept
    # exists" check would be satisfied by the seeded txt row alone
    # and prove nothing. The v0.1.6 pipeline renames the photo on
    # ingest: the proposal is "Other_Undated.jpg" (run 51709236650's
    # timeout dump), so "PXL" never appears — wait for the pending
    # row whose name ends in .jpg instead.
    wait_for(
        lambda ns: next((n for n in ns if n["text"].endswith(".jpg")), None),
        timeout=60, what="photo proposal in Inbox",
    )
    print("upgrade drive: seeded (PDF accepted, photo + txt pending)")


if __name__ == "__main__":
    main()
