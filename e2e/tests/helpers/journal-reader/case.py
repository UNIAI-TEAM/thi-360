"""Observe spoken labels from the isolated browser's screen reader, without retaining cookies."""
import json, os, re, subprocess, sys
from xml.etree import ElementTree
from selenium import webdriver
from selenium.webdriver.firefox.service import Service
from selenium.webdriver.common.by import By
from selenium.webdriver.support.ui import WebDriverWait
from speech import settled_offset, speech_log

port=int(os.environ['JOURNAL_PORT'])
origin=f'http://localhost:{port}'
seed=json.load(sys.stdin)
def spoken(offset, phrase):
    with speech_log.open('rb') as f:
        f.seek(offset)
        data=f.read().decode(errors='replace')
    rows=re.findall(r'Requested data: \|(<speak>.*?</speak>)\|',data,re.S)
    def words(text):
        return re.sub(r'[\W_]+',' ',text.casefold()).strip()
    normalized=[words(' '.join(ElementTree.fromstring(r).itertext())) for r in rows]
    heard=' '.join(normalized)
    spoken.summary=' '.join(w for w in heard.split() if w in {'tab','link','payment','confirmed','line','underscore','underline','capital','table','event','details','row','cell','column','focus','mode','space'})[-180:]
    # Orca reads the separator in PAYMENT_CONFIRMED as “line” in this calibrated profile.
    # Accept punctuation only where an underscore occurs in the visible label.
    parts=[re.escape(words(part)) for part in phrase.split('_')]
    pattern=r'\b'+r' (?:line |underscore |underline )?'.join(parts)+r'\b'
    return re.search(pattern,heard) is not None
options=webdriver.FirefoxOptions()
options.binary_location='/usr/bin/firefox-esr'
options.set_preference('accessibility.force_disabled',-1)
options.set_preference('layout.css.devPixelsPerPx','1.0')
with webdriver.Firefox(service=Service('/usr/local/bin/geckodriver',log_path='/tmp/gecko.log'),options=options) as d:
    # This Firefox build has a 500 CSS px minimum window. Chromium separately covers 320.
    d.set_window_rect(width=500,height=800)
    # Establish the cookie origin without the admin login redirect to a different web server.
    d.get(origin+'/logo.svg')
    for c in seed['cookies']:
        if c['domain']=='localhost':
            d.add_cookie({k:c[k] for k in ('name','value','path','secure','httpOnly')})
    d.add_cookie({'name':'thi360_locale','value':'en','path':'/'})
    d.get(origin+'/audit?'+seed['query'])
    wait=WebDriverWait(d,15)
    def measured_card(b):
        return b.execute_script("""
          const link = document.getElementById(arguments[0]);
          return innerWidth === 500 && document.documentElement.scrollWidth <= innerWidth
            && !!link?.closest('li')?.closest('[role=list]') && !link.closest('table');
        """,'event-'+seed['eventId'])
    wait.until(measured_card)
    link=d.find_element(By.ID,'event-'+seed['eventId'])
    label=link.text
    assert label
    # Put Orca in sticky focus mode. Move the keyboard from the previous real tab stop to the row.
    subprocess.run(['xdotool','keydown','Insert','key','--repeat','2','--delay','90','a','keyup','Insert'],check=True)
    d.execute_script('arguments[0].focus()',link)
    subprocess.run(['xdotool','key','shift+Tab'],check=True)
    wait.until(lambda b:b.execute_script('return document.activeElement.id')!=link.get_attribute('id'))
    offset=settled_offset()
    subprocess.run(['xdotool','key','Tab'],check=True)
    wait.until(lambda b:b.execute_script('return document.activeElement.id')==link.get_attribute('id'))
    try: wait.until(lambda _:spoken(offset,label))
    except Exception: raise RuntimeError('no focus announcement; heard: '+spoken.summary) from None
    subprocess.run(['xdotool','key','Return'],check=True)
    heading=wait.until(lambda b: next((e for e in b.find_elements(By.CSS_SELECTOR,'h1,h2,[role=heading]') if e.text==seed['detail']),False))
    assert heading.is_displayed()
    offset=settled_offset()
    subprocess.run(['xdotool','key','Escape'],check=True)
    wait.until(lambda b:b.execute_script('return document.activeElement.id')=='event-'+seed['eventId'])
    wait.until(measured_card)
    try: wait.until(lambda _:spoken(offset,label))
    except Exception: raise RuntimeError('no return announcement; heard: '+spoken.summary) from None
    print('JOURNAL_READER focus-announced detail-opened return-announced card-width=500',flush=True)
