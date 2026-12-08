"""Speech-log helpers shared by the Orca checks (installed in /opt/reader by the Dockerfile)."""
import time
from pathlib import Path

speech_log = Path("/tmp/speechd-debug/espeak-ng.log")


def settled_offset(still=.4, timeout=10):
    """Return the log size once the synthesizer has received nothing new for `still` seconds."""
    size, since = speech_log.stat().st_size, time.monotonic()
    until = since + timeout
    while time.monotonic() - since < still:
        if time.monotonic() > until:
            raise RuntimeError("Reader speech did not settle")
        time.sleep(.05)
        now = speech_log.stat().st_size
        if now != size:
            size, since = now, time.monotonic()
    return size
