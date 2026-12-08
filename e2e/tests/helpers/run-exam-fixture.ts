import { randomUUID } from "node:crypto";
import { mkdir, readdir, readFile } from "node:fs/promises";
import { createServer } from "node:net";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { test } from "@playwright/test";
import { runMaven } from "./maven-run";

// Each Java fixture owns its realm, database and web servers, then runs the spec again through prepare-runner.mjs.
const fixtures = {
  correction: {testClass: "ScoreCorrectionApprovalBrowserIT#issuerGrantsOnlyTheCommittedPreviewAndReviewerPublishesThroughTheUi", verified: "EXAM correction verified "},
  rejection: {testClass: "ScoreCorrectionApprovalBrowserIT#reviewerRejectsAndTheStaleTabCannotPublish", verified: "EXAM rejection verified "},
  fault: {testClass: "FaultAttemptsBrowserIT", verified: "FA4 verified "},
  prepare: {testClass: "EligibleGrantBrowserIT", verified: "EXAM prepare verified "},
} as const;

// The ports are probed here and bound minutes later by the fixture's web servers. prepare-runner checks them
// again and fails fast on a collision; only that failure on this run's ports earns a new pair.
const fixtureBox = /^(fault-browser|eligible-grant|correction-approved)-/;

async function freePorts() {
  const ports = [createServer(), createServer()];
  const numbers: string[] = [];
  try {
    for (const s of ports) {
      await new Promise<void>((ok, fail) => { s.once("error", fail); s.listen(0, "127.0.0.1", ok); });
      const address = s.address();
      if (!address || typeof address === "string") throw new Error("No local fixture port");
      numbers.push(String(address.port));
    }
  } finally { await Promise.all(ports.filter(s => s.listening).map(s => new Promise<void>(ok => s.close(() => ok())))); }
  return numbers;
}

async function fixtureBoxes(target: string) {
  const entries = await readdir(target, {withFileTypes:true}).catch(() => []);
  return new Set(entries.filter(e => e.isDirectory() && fixtureBox.test(e.name)).map(e => e.name));
}

/** The box this run created is new since `before`; its runner log names the taken port on EADDRINUSE. */
async function portsLost(target: string, before: Set<string>, ports: string[]) {
  const taken = new RegExp("EADDRINUSE.*127\\.0\\.0\\.1:(" + ports.join("|") + ")\\b");
  for (const name of await fixtureBoxes(target)) {
    if (before.has(name)) continue;
    for (const log of ["browser.log", "runner.log"])
      if (taken.test(await readFile(join(target, name, log), "utf8").catch(() => ""))) return true;
  }
  return false;
}

export async function runExamFixture(kind: keyof typeof fixtures, log: string) {
  const fixture = fixtures[kind];
  const root = fileURLToPath(new URL("../../../", import.meta.url));
  const target = resolve(root, "backend", "target");
  // Every attempt shares the calling test's budget, less a minute to report.
  const deadline = Date.now() + test.info().timeout - 60_000;
  await mkdir(dirname(log), {recursive:true});
  for (let attempt = 1; ; attempt++) {
    const before = await fixtureBoxes(target), ports = await freePorts(), file = attempt === 1 ? log : log + "." + attempt;
    if (await runOnce(fixture, root, file, ports, deadline - Date.now())) return;
    if (attempt === 3 || !(await portsLost(target, before, ports)))
      throw new Error("The isolated " + kind + " journey did not finish. See " + file);
  }
}

async function runOnce(fixture: (typeof fixtures)[keyof typeof fixtures], root: string, log: string, ports: string[], limitMs: number) {
  const id = randomUUID();
  const code = await runMaven(["-B", "-ntp", "-Dtest=" + fixture.testClass, "test"], {log, limitMs,
    env: {...process.env, EXAM_PRIVATE_STAGE: root, EXAM_WEB_PORT: ports[0], EXAM_ADMIN_PORT: ports[1], EXAM_CALL_ID: id}});
  return code === 0 && (await readFile(log, "utf8")).split(/\r?\n/).includes(fixture.verified + id);
}
