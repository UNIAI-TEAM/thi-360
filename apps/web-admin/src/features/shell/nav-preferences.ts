"use client";

import { useSyncExternalStore } from "react";

const changeEvent = "thi360:admin-nav-preferences";
const prefix = "thi360:admin-nav:";
const memory = new Map<string, string>();

function subscribe(notify: () => void) {
  window.addEventListener(changeEvent, notify);
  window.addEventListener("storage", notify);
  return () => {
    window.removeEventListener(changeEvent, notify);
    window.removeEventListener("storage", notify);
  };
}

/** Only presentation preferences (never permissions or session data). SSR uses the compact default. */
export function useNavPreference(name: string, initial: string): [string, (value: string) => void] {
  const key = prefix + name;
  const value = useSyncExternalStore(
    subscribe,
    () => {
      try {
        return memory.get(key) ?? localStorage.getItem(key) ?? initial;
      } catch {
        return memory.get(key) ?? initial;
      }
    },
    () => initial,
  );
  return [
    value,
    (next) => {
      try {
        localStorage.setItem(key, next);
        memory.delete(key);
      } catch {
        memory.set(key, next);
      }
      window.dispatchEvent(new Event(changeEvent));
    },
  ];
}
