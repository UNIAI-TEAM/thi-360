import { spawn, type ChildProcess } from "node:child_process";
import { open } from "node:fs/promises";
import { fileURLToPath } from "node:url";

const backend = fileURLToPath(new URL("../../../backend", import.meta.url));

/** Ends the Maven wrapper with the JVM, Next servers and browsers it started. */
async function stopTree(child: ChildProcess) {
  if (!child.pid) return;
  if (process.platform === "win32") {
    // taskkill /T needs the live root to walk the tree.
    if (child.exitCode !== null || child.signalCode !== null) return;
    const kill = spawn("taskkill", ["/pid", String(child.pid), "/t", "/f"], {windowsHide: true, stdio: "ignore"});
    await new Promise<void>(resolve => { kill.once("error", () => resolve()); kill.once("exit", () => resolve()); });
  } else {
    // The group outlives its leader while any member is still running.
    try { process.kill(-child.pid, "SIGKILL"); }
    catch (err) { if ((err as NodeJS.ErrnoException).code !== "ESRCH") throw err; }
  }
}

/** Runs Maven in backend/ with its output in a new `log` file and returns the exit code.
 * Throws after `limitMs`; keep it below the calling test's timeout. Nothing it started survives the call. */
export async function runMaven(args: string[], {log, env, limitMs}: {log: string; env: NodeJS.ProcessEnv; limitMs: number}) {
  const file = await open(log, "wx"), windows = process.platform === "win32";
  try {
    const child = spawn(windows ? "cmd.exe" : "./mvnw", windows ? ["/d", "/c", ".\\mvnw.cmd " + args.join(" ")] : args,
      {cwd: backend, windowsHide: true, detached: !windows, stdio: ["ignore", file.fd, file.fd], env});
    let timer: ReturnType<typeof setTimeout> | undefined;
    try {
      return await Promise.race([
        new Promise<number | null>((resolve, reject) => { child.once("error", reject); child.once("close", resolve); }),
        new Promise<never>((_, reject) => {
          timer = setTimeout(() => reject(Error("Maven exceeded " + limitMs + " ms; see " + log)), Math.max(limitMs, 0));
        }),
      ]);
    } finally {
      clearTimeout(timer);
      await stopTree(child);
    }
  } finally { await file.close(); }
}
