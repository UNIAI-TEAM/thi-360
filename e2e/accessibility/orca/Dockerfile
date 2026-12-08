FROM node:22.23.3-bookworm-slim@sha256:c3de60bf2f9dd0ac6370e6117950ff62d6e339527e7472301c9c78a017978392
# chromium: the learner menu check in this folder. firefox: the journal check (tests/helpers/journal-reader).
ARG BROWSER=chromium
ARG GECKODRIVER_VERSION=0.36.0
ARG GECKODRIVER_SHA256=0bde38707eb0a686a20c6bd50f4adcc7d60d4f73c60eb83ee9e0db8f65823e04
RUN set -eu; \
    case "$BROWSER" in \
      chromium) browser="chromium chromium-driver" ;; \
      firefox) browser="firefox-esr curl ca-certificates" ;; \
      *) echo "BROWSER must be chromium or firefox" >&2; exit 1 ;; \
    esac; \
    apt-get update; \
    DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      orca speech-dispatcher speech-dispatcher-espeak-ng pulseaudio dbus-x11 at-spi2-core \
      xvfb xauth x11-utils openbox python3-selenium xdotool socat $browser; \
    if [ "$BROWSER" = firefox ]; then \
      curl -fsSL -o /tmp/geckodriver.tgz \
        "https://github.com/mozilla/geckodriver/releases/download/v$GECKODRIVER_VERSION/geckodriver-v$GECKODRIVER_VERSION-linux64.tar.gz"; \
      echo "$GECKODRIVER_SHA256  /tmp/geckodriver.tgz" | sha256sum -c -; \
      tar -xzf /tmp/geckodriver.tgz -C /usr/local/bin geckodriver; \
      rm /tmp/geckodriver.tgz; \
    fi; \
    rm -rf /var/lib/apt/lists/*
COPY boot.sh speech.py /opt/reader/
COPY case.py /runner/
USER node
WORKDIR /home/node
ENV READER_FORWARD=3000:3000

ENTRYPOINT ["dbus-run-session","--","bash","/opt/reader/boot.sh"]
