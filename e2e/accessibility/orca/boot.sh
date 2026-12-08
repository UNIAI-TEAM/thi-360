# Shared by the Orca checks: virtual display, accessibility bus, logged speech, Orca, then /runner/case.py.
# READER_FORWARD lists "<loopback port>:<host port>" pairs forwarded to host.docker.internal.
set -euo pipefail
export HOME=/home/node DISPLAY=:71 LANG=C.UTF-8 GTK_MODULES=gail:atk-bridge NO_AT_BRIDGE=0 PYTHONPATH=/opt/reader
export XDG_RUNTIME_DIR=/tmp/reader-runtime
mkdir -m 700 "$XDG_RUNTIME_DIR"
Xvfb "$DISPLAY" -screen 0 1440x900x24 -nolisten tcp >/tmp/xvfb.log 2>&1 &
for i in {1..60}; do xdpyinfo >/dev/null 2>&1 && break; [ -S /tmp/.X11-unix/X71 ] && break; sleep .1; done
openbox >/tmp/wm.log 2>&1 &
dbus-update-activation-environment DISPLAY GTK_MODULES XDG_RUNTIME_DIR
python3 -c "from gi.repository import Gio; s=Gio.Settings.new('org.gnome.desktop.interface'); assert s.set_boolean('toolkit-accessibility', True); Gio.Settings.sync()"
pulseaudio --start --exit-idle-time=-1 >/tmp/pulse.log 2>&1
pactl load-module module-null-sink sink_name=local_test >/dev/null
pactl set-default-sink local_test
speech-dispatcher --debug -d -t 0 >/tmp/dispatch.log 2>&1
mkdir -p "$HOME/.local/share/orca"
printf '%s\n' 'from orca import settings' 'settings.sayAllOnLoad = False' > "$HOME/.local/share/orca/orca-customizations.py"
orca --replace --enable speech --disable braille >/tmp/reader.log 2>&1 &
reader=$!
for pair in ${READER_FORWARD:-}; do
  socat "TCP4-LISTEN:${pair%%:*},bind=127.0.0.1,reuseaddr,fork" "TCP4:host.docker.internal:${pair#*:}" >/dev/null 2>&1 &
done
for i in {1..100}; do grep -q 'Requested data:' /tmp/speechd-debug/espeak-ng.log 2>/dev/null && break; kill -0 "$reader"; sleep .1; done
python3 -u /runner/case.py "$@"
