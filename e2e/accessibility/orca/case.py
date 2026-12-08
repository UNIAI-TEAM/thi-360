"""Local-only HT screen-reader check. Read eSpeak's input, never infer speech from DOM text."""
import json
import os
import re
import secrets
import subprocess
import time
from urllib.parse import quote
from xml.etree import ElementTree

from selenium import webdriver
from selenium.webdriver.chrome.service import Service
from selenium.webdriver.common.by import By
from speech import settled_offset, speech_log


origin = "http://localhost:3000"


def wait(description, predicate, timeout=10):
    until = time.monotonic() + timeout
    while time.monotonic() < until:
        result = predicate()
        if result:
            return result
        time.sleep(.08)
    raise RuntimeError(description)


def speech_after(offset):
    with speech_log.open("rb") as log:
        log.seek(offset)
        chunk = log.read().decode(errors="replace")
    # Only complete requests actually received by the synthesizer.
    messages = re.findall(r"Requested data: \|(<speak>.*?</speak>)\|", chunk, re.S)
    return [" ".join("".join(ElementTree.fromstring(xml).itertext()).split()) for xml in messages]


def press(key):
    subprocess.run(["xdotool", "key", "--clearmodifiers", key], check=True)


def hear(key, pattern):
    offset = settled_offset()
    press(key)
    return wait(f"No matching fresh speech after {key}: {pattern}", lambda: next(
        (phrase for phrase in speech_after(offset) if re.fullmatch(pattern, phrase, re.I)), None))


def keyboard_mode():
    # Orca's sticky focus mode passes normal keyboard navigation to the app.
    offset = speech_log.stat().st_size
    subprocess.run(["xdotool", "keydown", "Insert", "key", "--repeat", "2",
                    "--delay", "90", "a", "keyup", "Insert"], check=True)
    wait("Orca did not confirm keyboard mode", lambda: any(
        "focus mode is sticky" in message.lower() for message in speech_after(offset)))


def run(driver):
    def focused(element):
        return driver.execute_script("return arguments[0].isConnected && document.activeElement === arguments[0]", element)

    def step(key, pattern, element):
        phrase = hear(key, pattern)
        wait("Focus and spoken control differ: " + key, lambda: focused(element))
        return phrase

    # Two unpredictable labels and the return trip catch stale speech and wrong focus.
    labels = [f"{color} {secrets.token_hex(4)}" for color in ("Amber", "Cobalt")]
    html = "<title>Reader calibration</title><button>Begin</button>" + "".join(
        f"<button>{name}</button>" for name in labels)
    driver.get("data:text/html," + quote(html))
    begin, first, second = driver.find_elements(By.TAG_NAME, "button")
    begin.click()
    wait("Calibration lost focus", lambda: focused(begin))
    keyboard_mode()
    for key, name, target in [("Tab", labels[0], first), ("Tab", labels[1], second),
                              ("shift+Tab", labels[0], first)]:
        step(key, re.escape(name) + r" push button\.?", target)

    driver.get(origin + "/login")
    status = driver.execute_async_script("""
        const done = arguments[arguments.length - 1];
        fetch('/api/v1/auth/login', {method:'POST',headers:{'Content-Type':'application/json'},
            body:JSON.stringify({identifier:'student01', password:arguments[0]})})
          .then(r => done(r.status), () => done(0));
    """, os.environ.get("THI360_DEV_PASSWORD", "Thi360@dev"))
    assert status == 200, f"Local fixture login: HTTP {status}"
    driver.add_cookie({"name": "thi360_locale", "value": "en", "path": "/"})
    driver.get(origin + "/account/orders")
    wait("Authenticated orders not ready", lambda: any(h.text == "My orders" for h in
         driver.find_elements(By.CSS_SELECTOR, "main h1")), 45)
    assert driver.find_element(By.TAG_NAME, "html").get_attribute("lang") == "en"
    trigger = driver.find_element(By.CSS_SELECTOR, 'button[aria-label="Account menu"]')
    language = driver.find_element(By.CSS_SELECTOR, 'button[aria-label="Change language"]')
    keyboard_mode()
    for _ in range(32):
        if focused(language):
            break
        before = driver.execute_script("return document.activeElement")
        press("Tab")
        wait("Tab did not move focus", lambda: driver.execute_script("return document.activeElement") != before)
    assert focused(language), "Cannot tab to language control"
    button = r"Account menu collapsed push button\.?"
    header = [step("Tab", button, trigger), step("shift+Tab", r"Change language collapsed push button\.?", language),
              step("Tab", button, trigger)]
    press("Return")
    wait("Menu did not open", lambda: trigger.get_attribute("aria-expanded") == "true")
    menu = driver.find_element(By.ID, trigger.get_attribute("aria-controls"))
    items = menu.find_elements(By.CSS_SELECTOR, '[role="menuitem"]')
    assert len(items) == 3 and items[0].aria_role == "menuitem"
    assert items[0].accessible_name == "Support" and items[0].get_attribute("href") == origin + "/#support"
    if focused(items[0]):
        # Chromium may already have landed on the first item when Enter opened the menu.
        step("Down", r"Change password[.,]?", items[1])
        key = "Up"
    else:
        key = "Down"
    item = step(key, r"Support(?:[, ]+(?:menu item|link))?(?:[, ]+1 of 3)?[.,]?", items[0])
    assert driver.execute_script("return arguments[0].matches(':focus-visible')", items[0])
    close = step("Escape", button, trigger)
    assert trigger.get_attribute("aria-expanded") == "false"
    assert not driver.find_elements(By.CSS_SELECTOR, '[role="menu"]') and driver.current_url == origin + "/account/orders"
    assert driver.execute_script("return arguments[0].matches(':focus-visible')", trigger)
    return {"case": "learner-en", "calibration": "A/B/A", "header": header, "itemKey": key, "item": item,
            "escape": close, "sameTrigger": True, "collapsed": True, "focusVisible": True}


options = webdriver.ChromeOptions()
options.binary_location = "/usr/bin/chromium"
for arg in ("--no-sandbox", "--force-renderer-accessibility", "--disable-background-networking",
            "--disable-component-update", "--disable-sync", "--disable-extensions", "--no-first-run",
            "--password-store=basic", "--window-size=1440,900", "--lang=en-US"):
    options.add_argument(arg)
with webdriver.Chrome(service=Service("/usr/bin/chromedriver"), options=options) as browser:
    evidence = run(browser)
    evidence.update(reader="Orca " + subprocess.check_output(["orca", "--version"], text=True).strip(),
                    browser="Chromium " + browser.capabilities["browserVersion"])
    print(json.dumps(evidence))
