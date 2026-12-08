"""Collect only a completed, known VoiceOver announcement from this W5 simulator."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import plistlib
import subprocess
import time
import uuid

CASE = "SupportFlowUITests/testReceivesNewPublicMessageAfterRefresh"


def container(device, bundle):
    q = subprocess.run(["xcrun", "simctl", "get_app_container", device, bundle, "data"],
                       capture_output=True, text=True)
    return Path(q.stdout.strip()) if q.returncode == 0 else None


def marker(device, locale):
    root = container(device, "vn.unicom.thi360")
    if root:
        path = root / "Library/Caches" / ("vo-" + locale + "-support.newMessage.json")
        if path.is_file():
            row = json.loads(path.read_text())
            if (row["key"], row["locale"], row["completed"], row["voiceOver"]) != ("support.newMessage", locale, True, True):
                raise ValueError("Unexpected speech record")
            return row
    return {"count": 0, "unixTime": 0}


def cases(nodes):
    for node in nodes:
        if node.get("nodeType") == "Test Case":
            yield node
        yield from cases(node.get("children", []))


def voice(device, enabled):
    subprocess.run(["xcrun", "devicectl", "device", "settings", "voiceover", "--device", device,
                    "--enable" if enabled else "--disable"], check=True, stdout=subprocess.DEVNULL)


def run(args):
    device = str(uuid.UUID(args.simulator)).upper()
    plan = args.xctestrun.resolve(strict=True)
    result = args.result.resolve()
    if result.suffix != ".xcresult" or result.exists() or args.packet.exists():
        raise ValueError("Choose unused evidence paths")
    product = plan.parent / "DevDebug-iphonesimulator/Thi360.app"
    config = plistlib.loads((product / "NativeEnrollment.plist").read_bytes())
    if config["apiOrigin"] != "http://127.0.0.1:23106" or config["issuer"] != "https://127.0.0.1:23842/presentation":
        raise ValueError("Requires the pinned, isolated fixture")
    if hashlib.sha256(args.public_der.read_bytes()).hexdigest() != config["certificateSHA256"]:
        raise ValueError("Wrong app holder for this build")
    if os.environ["HT_WEB_URL"] != "http://127.0.0.1:23104":
        raise ValueError("Requires the isolated web fixture")
    run_id = str(uuid.uuid4())
    env = os.environ.copy()
    for key in ("HT_A_USER", "HT_A_PASSWORD", "HT_WEB_URL"):
        if not env[key]:
            raise ValueError("Missing private account environment")
        env["TEST_RUNNER_" + key] = env[key]
    env.update(TEST_RUNNER_THI360_SMOKE_API_URL=config["apiOrigin"], TEST_RUNNER_HT_SPEECH_RUN=run_id,
               TEST_RUNNER_HT_UI_LOCALE=args.locale)
    # Query the actual service; restore the original setting even when a test fails.
    state = json.loads(subprocess.check_output(["xcrun", "devicectl", "device", "info", "voiceover",
                                                "--device", device, "--json-output", "-"], stderr=subprocess.DEVNULL))
    enabled = state["result"]["enabled"]
    cmd = ["xcodebuild", "-xctestrun", str(plan), "-destination", "platform=iOS Simulator,id="+device,
           "-parallel-testing-enabled", "NO", "-collect-test-diagnostics", "never", "-resultBundlePath", str(result),
           "test-without-building", "-only-testing:Thi360UITests/"+CASE]
    proc = None
    try:
        voice(device, False)
        # No raw runner output or environment dump is retained.
        proc = subprocess.Popen(cmd, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        deadline = time.monotonic() + 360
        while time.monotonic() < deadline and proc.poll() is None:
            root = container(device, "vn.unicom.thi360.uitests.xctrunner")
            if root and (root/"Library/Caches"/("speech-ready-"+run_id)).is_file():
                break
            time.sleep(.5)
        else:
            raise RuntimeError("Reader did not open the initial thread")
        before = marker(device, args.locale)
        start = time.time()
        voice(device, True)
        if proc.wait(timeout=150):
            raise RuntimeError("Native new-message test failed")
        tests = json.loads(subprocess.check_output(["xcrun", "xcresulttool", "get", "test-results", "tests", "--path", str(result)]))
        actual = list(cases(tests["testNodes"]))
        if len(actual) != 1 or actual[0]["result"] != "Passed" or actual[0]["nodeIdentifier"].removesuffix("()") != CASE:
            raise RuntimeError("Expected one real, passing reader")
        after = marker(device, args.locale)
        if after["count"] - before["count"] != 1 or after["unixTime"] < start:
            raise RuntimeError("Expected exactly one new completed VoiceOver announcement")
        provenance = json.loads((root/"Library/Caches"/("speech-result-"+run_id)).read_text())
        if set(provenance) != {"run", "ticketID", "messageID", "messageKey", "ownerID"} or provenance["run"] != run_id:
            raise RuntimeError("Invalid live receipt provenance")
        for value in provenance.values():
            if not uuid.UUID(value).int:
                raise RuntimeError("Expected live, nonzero fixture IDs")
        with args.packet.open("x") as f:
            json.dump({"fixtureIDs":provenance, "test": CASE, "simulator":device, "locale":args.locale, "confirmed":1, "run":run_id,
                       "xcresult":str(result), "holderSHA256":config["certificateSHA256"],
                       "completedAt":after["unixTime"]}, f, indent=2)
    finally:
        if proc and proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=15)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
        voice(device, enabled)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--simulator", required=True)
    parser.add_argument("--locale", choices=("vi", "en"), required=True)
    for flag in ("xctestrun", "result", "packet", "public-der"):
        parser.add_argument("--"+flag, type=Path, required=True)
    run(parser.parse_args())
