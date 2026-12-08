import {setTimeout as pause} from "node:timers/promises";

/** Waits until the Next server started as `child` serves its static logo at `origin`.
 * Fails at once when the process exits, for example on a port already in use. */
export async function waitForNext(child, origin) {
  const url = new URL("/logo.svg", origin);
  for (let i = 0; i < 120; i++) {
    if (child.exitCode !== null || child.signalCode) throw Error("app exited");
    try { if ((await fetch(url, {redirect: "manual", signal: AbortSignal.timeout(1500)})).ok) return; } catch { /* not listening yet */ }
    await pause(500);
  }
  throw Error("app unavailable: " + url.origin);
}
