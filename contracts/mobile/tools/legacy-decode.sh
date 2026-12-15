#!/usr/bin/env bash
set -euo pipefail

to_native_path() {
  if command -v cygpath >/dev/null 2>&1; then
    cygpath -m "$1"
  else
    printf '%s\n' "$1"
  fi
}

sh_quote() {
  local sq="'"
  local esc="'\\''"
  printf "'%s'" "${1//$sq/$esc}"
}

ensure_remote_commit() {
  local ssh_host="$1"
  local remote_bare="$2"
  local legacy_sha="$3"
  local remote_ref="$4"

  if ! ssh -n "${SSH_OPTS[@]}" "$ssh_host" "git --git-dir=$(sh_quote "$remote_bare") cat-file -e $(sh_quote "${legacy_sha}^{commit}")" 2>/dev/null; then
    local push_url="ssh://${ssh_host}/${remote_bare#/}"
    local git_ssh_cmd="ssh"
    local opt
    for opt in "${SSH_OPTS[@]}"; do
      git_ssh_cmd="${git_ssh_cmd} $(sh_quote "$opt")"
    done
    ACTIVE_REMOTE_HOST="$ssh_host"
    ACTIVE_REMOTE_BARE="$remote_bare"
    ACTIVE_REMOTE_REF="$remote_ref"
    GIT_SSH_COMMAND="$git_ssh_cmd" git -C "$REPO_ROOT" push -q "$push_url" "${legacy_sha}:${remote_ref}" &
    ACTIVE_CHILD_PID=$!
    wait "$ACTIVE_CHILD_PID"
    ACTIVE_CHILD_PID=""
  fi
}

cleanup_remote_artifacts() {
  local host="$ACTIVE_REMOTE_HOST"
  local bare="$ACTIVE_REMOTE_BARE"
  local ref="$ACTIVE_REMOTE_REF"
  local tar_path="$ACTIVE_REMOTE_TAR"
  ACTIVE_REMOTE_HOST=""
  ACTIVE_REMOTE_BARE=""
  ACTIVE_REMOTE_REF=""
  ACTIVE_REMOTE_TAR=""

  if [[ -z "$host" ]] || [[ -z "$ref" && -z "$tar_path" ]]; then
    return 0
  fi

  local cmd=""
  if [[ -n "$bare" && -n "$ref" ]]; then
    cmd="git --git-dir=$(sh_quote "$bare") update-ref -d $(sh_quote "$ref") >/dev/null 2>&1 || true"
  fi
  if [[ -n "$tar_path" ]]; then
    local rm_cmd="rm -f $(sh_quote "$tar_path") >/dev/null 2>&1 || true"
    if [[ -n "$cmd" ]]; then
      cmd="${cmd}; ${rm_cmd}"
    else
      cmd="$rm_cmd"
    fi
  fi
  if [[ -n "$cmd" ]]; then
    ssh -n "${SSH_OPTS[@]}" "$host" "$cmd" >/dev/null 2>&1 || true
  fi
}

run_remote_session() {
  local platform_tag="$1"
  local platform_label="$2"
  local ssh_host="$3"
  local bare_repo_arg="$4"
  local baseline_id="$5"
  local legacy_sha="$6"
  local stage_dir="$7"
  local has_pass2="$8"
  local run_id="$9"
  local remote_script="${10}"
  shift 10

  echo "Connecting to ${platform_label} host ${ssh_host} ..."
  if ! ssh -n "${SSH_OPTS[@]}" "$ssh_host" "true" >/dev/null 2>&1; then
    echo "ERROR: Cannot reach ${platform_label} host ${ssh_host} over SSH" >&2
    return 2
  fi

  local remote_home
  remote_home="$(ssh -n "${SSH_OPTS[@]}" "$ssh_host" 'printf "%s" "$HOME"' | tr -d '\r')"
  if [[ -z "$remote_home" ]]; then
    echo "ERROR: Failed to resolve remote HOME on ${ssh_host}" >&2
    return 2
  fi

  local safe_baseline="${baseline_id//[!A-Za-z0-9._-]/_}"
  local remote_bare="${bare_repo_arg:-$remote_home/git/thi-360.git}"
  local remote_wt="$remote_home/tmp/legacy-${platform_tag}-${baseline_id}-${run_id}"
  local remote_tar="$remote_home/tmp/legacy-${platform_tag}-pass2-${baseline_id}-${run_id}.tar"
  local remote_ref="refs/heads/legacy-decode/${run_id}-${safe_baseline}"

  ACTIVE_REMOTE_HOST="$ssh_host"
  ACTIVE_REMOTE_BARE="$remote_bare"
  ACTIVE_REMOTE_REF=""
  ACTIVE_REMOTE_TAR=""

  if [[ "$has_pass2" == "1" ]]; then
    local local_tar="$stage_dir/pass2.tar"
    tar -C "$stage_dir/pass2" -cf - contracts/mobile > "$local_tar"
    ACTIVE_REMOTE_TAR="$remote_tar"
    ssh "${SSH_OPTS[@]}" "$ssh_host" "mkdir -p $(sh_quote "$remote_home/tmp") && cat > $(sh_quote "$remote_tar")" < "$local_tar" &
    ACTIVE_CHILD_PID=$!
    wait "$ACTIVE_CHILD_PID"
    ACTIVE_CHILD_PID=""
  fi

  ensure_remote_commit "$ssh_host" "$remote_bare" "$legacy_sha" "$remote_ref"

  local remote_cmd
  remote_cmd="bash -s -- $(sh_quote "$remote_bare") $(sh_quote "$baseline_id") $(sh_quote "$legacy_sha") $(sh_quote "$remote_wt") $(sh_quote "$remote_tar") $(sh_quote "$has_pass2") $(sh_quote "$ACTIVE_REMOTE_REF")"
  if [[ $# -gt 0 ]]; then
    local extra
    for extra in "$@"; do
      remote_cmd="${remote_cmd} $(sh_quote "$extra")"
    done
  fi

  ssh "${SSH_OPTS[@]}" "$ssh_host" "$remote_cmd" < "$remote_script" &
  ACTIVE_CHILD_PID=$!
  set +e
  wait "$ACTIVE_CHILD_PID"
  local rc=$?
  set -e
  ACTIVE_CHILD_PID=""

  cleanup_remote_artifacts
  return "$rc"
}

SCRIPT_DIR="$(to_native_path "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)")"
DEFAULT_REPO="$(to_native_path "$(cd "$SCRIPT_DIR/../../.." && pwd)")"
DEFAULT_SET="$SCRIPT_DIR/legacy-decode-set.json"
SSH_OPTS=(-o BatchMode=yes -o ConnectTimeout=15 -o ServerAliveInterval=30 -o ServerAliveCountMax=4)

usage() {
  cat >&2 <<'EOF'
Usage:
  legacy-decode.sh android|ios [options] [fixture...]

Options:
  --baseline <id>                   Run only a specific baseline id (default: all baselines for the platform)
  --baselines <dir>                 Baselines directory (default: <repo>/contracts/mobile/baselines)
  --source <sha>                    Source commit SHA to take HEAD fixtures and index entries from (default: HEAD)
  --set <file>                      JSON fixture set file (default: contracts/mobile/tools/legacy-decode-set.json)
  --repo <dir>                      Git repository directory (default: current repo toplevel)
  --override <relpath>=<localfile>  Replace a selected HEAD fixture's bytes with local bytes

Environment (Android):
  ANDROID_SSH_HOST                  Optional remote Linux host for Gradle (empty = run locally)
  ANDROID_BARE_REPO                 Bare repo path on ANDROID_SSH_HOST (default: $HOME/git/thi-360.git)

Environment (iOS):
  IOS_SSH_HOST                      Remote macOS host for xcodebuild (required on non-macOS; empty on macOS = run locally)
  IOS_BARE_REPO                     Bare repo path on IOS_SSH_HOST (default: $HOME/git/thi-360.git)
  IOS_SIMULATOR                     Optional xcodebuild -destination override (empty = auto-select available simulator)
EOF
  exit 2
}

if [[ $# -lt 1 ]]; then
  usage
fi

PLATFORM="$1"
shift
if [[ "$PLATFORM" != "android" && "$PLATFORM" != "ios" ]]; then
  echo "ERROR: platform must be 'android' or 'ios', got '$PLATFORM'" >&2
  usage
fi

BASELINE_FILTER=""
BASELINES_OVERRIDE=""
SOURCE_REF="HEAD"
SET_FILE="$DEFAULT_SET"
REPO_OVERRIDE=""
OVERRIDES=()
CLI_FIXTURES=()

while [[ $# -gt 0 ]]; do
  case "$1" in
    --baseline)
      [[ $# -ge 2 && -n "$2" ]] || usage
      BASELINE_FILTER="$2"
      shift 2
      ;;
    --baselines)
      [[ $# -ge 2 && -n "$2" ]] || usage
      BASELINES_OVERRIDE="$(to_native_path "$2")"
      shift 2
      ;;
    --source)
      [[ $# -ge 2 && -n "$2" ]] || usage
      SOURCE_REF="$2"
      shift 2
      ;;
    --set)
      [[ $# -ge 2 && -n "$2" ]] || usage
      SET_FILE="$(to_native_path "$2")"
      shift 2
      ;;
    --repo)
      [[ $# -ge 2 && -n "$2" ]] || usage
      REPO_OVERRIDE="$(to_native_path "$2")"
      shift 2
      ;;
    --override)
      [[ $# -ge 2 && -n "$2" ]] || usage
      OV_REL="${2%%=*}"
      OV_LOCAL="${2#*=}"
      OVERRIDES+=("${OV_REL}=$(to_native_path "$OV_LOCAL")")
      shift 2
      ;;
    -h|--help)
      usage
      ;;
    --*)
      echo "ERROR: unknown option $1" >&2
      usage
      ;;
    *)
      CLI_FIXTURES+=("$1")
      shift
      ;;
  esac
done

if [[ -n "$REPO_OVERRIDE" ]]; then
  REPO_ROOT="$(to_native_path "$(git -C "$REPO_OVERRIDE" rev-parse --show-toplevel)")"
elif git rev-parse --show-toplevel >/dev/null 2>&1; then
  REPO_ROOT="$(to_native_path "$(git rev-parse --show-toplevel)")"
else
  REPO_ROOT="$DEFAULT_REPO"
fi

BASELINES_DIR="${BASELINES_OVERRIDE:-$REPO_ROOT/contracts/mobile/baselines}"
SOURCE_SHA="$(git -C "$REPO_ROOT" rev-parse --verify "${SOURCE_REF}^{commit}")"
TMP_ROOT="$(to_native_path "$(mktemp -d "${TMPDIR:-/tmp}/thi360-legacy-decode.XXXXXX")")"
ACTIVE_WORKTREES=()
ACTIVE_CHILD_PID=""
SIGNAL_RC=""
ACTIVE_REMOTE_HOST=""
ACTIVE_REMOTE_BARE=""
ACTIVE_REMOTE_REF=""
ACTIVE_REMOTE_TAR=""

cleanup() {
  local rc="${SIGNAL_RC:-$?}"
  trap - EXIT INT TERM HUP
  set +e
  if [[ -n "$ACTIVE_CHILD_PID" ]]; then
    kill "$ACTIVE_CHILD_PID" >/dev/null 2>&1 || true
    wait "$ACTIVE_CHILD_PID" >/dev/null 2>&1 || true
    ACTIVE_CHILD_PID=""
  fi
  cleanup_remote_artifacts
  for wt in "${ACTIVE_WORKTREES[@]+"${ACTIVE_WORKTREES[@]}"}"; do
    if [[ -n "$wt" && -e "$wt" ]]; then
      git -C "$REPO_ROOT" worktree remove --force "$wt" >/dev/null 2>&1 || true
      rm -rf "$wt" >/dev/null 2>&1 || true
    fi
  done
  rm -rf "$TMP_ROOT" >/dev/null 2>&1 || true
  exit "$rc"
}
trap cleanup EXIT
trap 'SIGNAL_RC=130; exit 130' INT
trap 'SIGNAL_RC=143; exit 143' TERM
trap 'SIGNAL_RC=129; exit 129' HUP

EXPECTED_PLATFORM="ANDROID"
if [[ "$PLATFORM" == "ios" ]]; then
  EXPECTED_PLATFORM="IOS"
fi

BASELINE_RAW="$(
  node - "$BASELINES_DIR" "$EXPECTED_PLATFORM" "$BASELINE_FILTER" <<'NODE'
const fs = require("node:fs");
const path = require("node:path");

const [baselinesDir, expectedPlatform, filterId] = process.argv.slice(2);
if (!fs.existsSync(baselinesDir) || !fs.statSync(baselinesDir).isDirectory()) {
  console.error(`ERROR: baselines directory not found: ${baselinesDir}`);
  process.exit(2);
}
const dirs = fs.readdirSync(baselinesDir, { withFileTypes: true })
  .filter((d) => d.isDirectory())
  .map((d) => d.name)
  .sort();

const matched = [];
for (const dirName of dirs) {
  if (filterId && dirName !== filterId) continue;
  const metaPath = path.join(baselinesDir, dirName, "baseline.json");
  if (!fs.existsSync(metaPath)) {
    console.error(`ERROR: missing baseline.json in ${dirName}`);
    process.exit(2);
  }
  let meta;
  try {
    meta = JSON.parse(fs.readFileSync(metaPath, "utf8"));
  } catch (err) {
    console.error(`ERROR: invalid JSON in ${metaPath}: ${err.message}`);
    process.exit(2);
  }
  if (
    !meta ||
    typeof meta !== "object" ||
    Array.isArray(meta) ||
    meta.id !== dirName ||
    (meta.platform !== "ANDROID" && meta.platform !== "IOS") ||
    !Number.isSafeInteger(meta.build) ||
    meta.build <= 0 ||
    typeof meta.version !== "string" ||
    !meta.version.trim() ||
    typeof meta.sourceSha !== "string" ||
    !/^[0-9a-f]{7,40}$/i.test(meta.sourceSha) ||
    typeof meta.toleratesUnknown !== "boolean"
  ) {
    console.error(`ERROR: invalid baseline.json in ${dirName}`);
    process.exit(2);
  }
  if (filterId && meta.platform !== expectedPlatform) {
    console.error(`ERROR: baseline ${dirName} has platform ${meta.platform}, expected ${expectedPlatform}`);
    process.exit(2);
  }
  if (meta.platform === expectedPlatform) {
    matched.push(`${meta.id}\t${meta.sourceSha}`);
  }
}

if (matched.length === 0) {
  console.error(`ERROR: no baselines found for platform ${expectedPlatform}${filterId ? ` (id=${filterId})` : ""} in ${baselinesDir}`);
  process.exit(2);
}
for (const line of matched) console.log(line);
NODE
)"

BASELINE_LINES=()
while IFS= read -r line; do
  line="${line%$'\r'}"
  if [[ -n "$line" ]]; then
    BASELINE_LINES+=("$line")
  fi
done <<EOF
$BASELINE_RAW
EOF

if [[ "${#BASELINE_LINES[@]}" -eq 0 ]]; then
  echo "ERROR: no baselines resolved for platform $EXPECTED_PLATFORM" >&2
  exit 2
fi

prepare_stage() {
  local baseline_id="$1"
  local legacy_sha="$2"
  local stage_dir="$3"
  mkdir -p "$stage_dir"

  local node_args=("$REPO_ROOT" "$baseline_id" "$legacy_sha" "$SOURCE_SHA" "$SET_FILE" "$stage_dir")
  for fx in "${CLI_FIXTURES[@]+"${CLI_FIXTURES[@]}"}"; do
    node_args+=("--fixture" "$fx")
  done
  for ov in "${OVERRIDES[@]+"${OVERRIDES[@]}"}"; do
    node_args+=("--override" "$ov")
  done

  node - "${node_args[@]}" <<'NODE'
const { execFileSync } = require("node:child_process");
const crypto = require("node:crypto");
const fs = require("node:fs");
const path = require("node:path");

const argv = process.argv.slice(2);
const [repoRoot, baselineId, legacySha, sourceSha, setFile, stageDir] = argv.slice(0, 6);
const cliList = [];
const overrideList = [];
for (let i = 6; i < argv.length; i += 2) {
  if (argv[i] === "--fixture") cliList.push(argv[i + 1]);
  else if (argv[i] === "--override") overrideList.push(argv[i + 1]);
}

function gitShowBuffer(sha, relPath) {
  return execFileSync("git", ["-C", repoRoot, "show", `${sha}:${relPath}`], { maxBuffer: 64 * 1024 * 1024 });
}
function gitShowBufferOrNull(sha, relPath) {
  try {
    return execFileSync("git", ["-C", repoRoot, "show", `${sha}:${relPath}`], {
      maxBuffer: 64 * 1024 * 1024,
      stdio: ["ignore", "pipe", "ignore"],
    });
  } catch {
    return null;
  }
}
function gitShowJson(sha, relPath) {
  return JSON.parse(gitShowBuffer(sha, relPath).toString("utf8"));
}
function sha256(buf) {
  return crypto.createHash("sha256").update(buf).digest("hex").slice(0, 16);
}
function canonicalJson(v) {
  if (v === null || typeof v !== "object") return JSON.stringify(v);
  if (Array.isArray(v)) return `[${v.map(canonicalJson).join(",")}]`;
  return `{${Object.keys(v).sort().map((k) => `${JSON.stringify(k)}:${canonicalJson(v[k])}`).join(",")}}`;
}
function normalizeRel(name) {
  const clean = name.replace(/\\/g, "/").replace(/^contracts\/mobile\//, "");
  return clean.includes("/") ? clean : `api/${clean}`;
}

const legacyOpenApi = gitShowJson(legacySha, "contracts/mobile/openapi-mobile.json");
const legacyOpIds = new Set();
for (const pathItem of Object.values(legacyOpenApi.paths || {})) {
  for (const method of ["get", "head", "post", "put", "patch", "delete"]) {
    if (pathItem?.[method]?.operationId) legacyOpIds.add(pathItem[method].operationId);
  }
}

const legacyIndex = gitShowJson(legacySha, "contracts/mobile/api/index.json");
if (!Array.isArray(legacyIndex) || legacyIndex.length === 0) {
  console.error(`ERROR: empty or invalid legacy fixture index in ${legacySha}`);
  process.exit(2);
}
const legacyIndexByFile = new Map(legacyIndex.map((e, i) => [e.file, { entry: e, pos: i }]));
const sourceIndex = gitShowJson(sourceSha, "contracts/mobile/api/index.json");
if (!Array.isArray(sourceIndex) || sourceIndex.length === 0) {
  console.error(`ERROR: empty or invalid source fixture index in ${sourceSha}`);
  process.exit(2);
}
const sourceIndexByFile = new Map(sourceIndex.map((e) => [e.file, e]));

let selectedFiles;
if (cliList.length > 0) {
  selectedFiles = cliList.map(normalizeRel);
} else {
  if (!fs.existsSync(setFile)) {
    console.error(`ERROR: fixture set file not found: ${setFile}`);
    process.exit(2);
  }
  let setDoc;
  try {
    setDoc = JSON.parse(fs.readFileSync(setFile, "utf8"));
  } catch (err) {
    console.error(`ERROR: invalid JSON in fixture set ${setFile}: ${err.message}`);
    process.exit(2);
  }
  if (!setDoc || typeof setDoc !== "object" || !Array.isArray(setDoc.include)) {
    console.error(`ERROR: invalid fixture set ${setFile}: missing "include" array`);
    process.exit(2);
  }
  selectedFiles = setDoc.include.map((item) => {
    const raw = typeof item === "string" ? item : item?.file;
    if (typeof raw !== "string" || !raw.trim()) {
      console.error(`ERROR: invalid fixture entry in ${setFile}`);
      process.exit(2);
    }
    return normalizeRel(raw);
  });
}
if (selectedFiles.length === 0) {
  console.error("ERROR: no fixtures selected for legacy-decode");
  process.exit(2);
}

const overrideMap = new Map();
for (const item of overrideList) {
  const eq = item.indexOf("=");
  if (eq <= 0) {
    console.error(`ERROR: invalid --override format (expected <relpath>=<localfile>): ${item}`);
    process.exit(2);
  }
  overrideMap.set(normalizeRel(item.slice(0, eq)), item.slice(eq + 1));
}
for (const rel of overrideMap.keys()) {
  if (!selectedFiles.includes(rel)) {
    console.error(`ERROR: --override target ${rel} is not in selected fixture list`);
    process.exit(2);
  }
}

const pass2Index = legacyIndex.map((e) => ({ ...e }));
const pass2PosByFile = new Map(pass2Index.map((e, i) => [e.file, i]));
const records = [];
let pass2Count = 0;

for (const rel of selectedFiles) {
  const headEntry = sourceIndexByFile.get(rel);
  if (!headEntry) {
    console.error(`ERROR: fixture ${rel} not found in ${sourceSha}:contracts/mobile/api/index.json`);
    process.exit(2);
  }
  if (!legacyOpIds.has(headEntry.operationId)) {
    console.error(`ERROR: fixture ${rel} references operationId=${headEntry.operationId}, absent in baseline ${baselineId}`);
    process.exit(2);
  }

  let headBytes;
  let sourceLabel;
  if (overrideMap.has(rel)) {
    headBytes = fs.readFileSync(overrideMap.get(rel));
    sourceLabel = `override:${path.basename(overrideMap.get(rel))}`;
  } else {
    headBytes = gitShowBuffer(sourceSha, `contracts/mobile/${rel}`);
    sourceLabel = `${sourceSha.slice(0, 9)}:contracts/mobile/${rel}`;
  }

  const legacyRec = legacyIndexByFile.get(rel);
  const legacyBytes = legacyRec ? gitShowBufferOrNull(legacySha, `contracts/mobile/${rel}`) : null;
  const headHash = sha256(headBytes);
  const legacyHash = legacyBytes ? sha256(legacyBytes) : null;

  let classification;
  if (legacyRec && legacyBytes) {
    const sameBytes = legacyBytes.equals(headBytes);
    const sameEntry = canonicalJson(legacyRec.entry) === canonicalJson(headEntry);
    if (sameBytes && sameEntry) classification = "shared-identical";
    else if (!sameBytes && !sameEntry) classification = "colliding-diff-both";
    else if (!sameBytes) classification = "colliding-diff-bytes";
    else classification = "colliding-diff-entry";
  } else {
    classification = "new-fixture";
  }

  if (classification !== "shared-identical") {
    pass2Count += 1;
    const outPath = path.join(stageDir, "pass2", "contracts", "mobile", rel);
    fs.mkdirSync(path.dirname(outPath), { recursive: true });
    fs.writeFileSync(outPath, headBytes);

    const existingIdx = pass2PosByFile.get(rel);
    if (existingIdx !== undefined) {
      pass2Index[existingIdx] = { ...headEntry };
    } else {
      pass2PosByFile.set(rel, pass2Index.length);
      pass2Index.push({ ...headEntry });
    }
  }

  records.push({
    file: rel,
    operationId: headEntry.operationId,
    status: headEntry.status,
    classification,
    legacyHash,
    headHash,
    source: sourceLabel,
  });
}

if (pass2Count > 0) {
  const outIndexPath = path.join(stageDir, "pass2", "contracts", "mobile", "api", "index.json");
  fs.mkdirSync(path.dirname(outIndexPath), { recursive: true });
  fs.writeFileSync(outIndexPath, `${JSON.stringify(pass2Index, null, 2)}\n`, "utf8");
}

fs.writeFileSync(
  path.join(stageDir, "plan.json"),
  JSON.stringify({ hasPass2: pass2Count > 0, legacyCount: legacyIndex.length, pass2IndexCount: pass2Index.length, records }, null, 2),
  "utf8",
);

const sharedCount = records.filter((r) => r.classification === "shared-identical").length;
const collidingCount = records.filter((r) => r.classification.startsWith("colliding-diff")).length;
const newCount = records.filter((r) => r.classification === "new-fixture").length;

console.log(`LEGACY-DECODE staging plan (baseline=${baselineId})`);
console.log(`  legacy_sha:           ${legacySha}`);
console.log(`  source_sha:           ${sourceSha}`);
console.log(`  legacy_index_entries: ${legacyIndex.length} (immutable pass 1)`);
console.log(`  selected_head_total:  ${records.length} (shared-identical=${sharedCount}, colliding-diff=${collidingCount}, new-fixture=${newCount})`);
console.log(`  pass2_head_delta:     ${pass2Count > 0 ? `REQUIRED (${collidingCount} colliding-diff + ${newCount} new-fixture -> ${pass2Index.length} entries)` : "NOT NEEDED"}`);
for (const r of records) {
  const hashes = r.legacyHash ? `legacy=${r.legacyHash} head=${r.headHash}` : `legacy=none head=${r.headHash}`;
  console.log(`    - ${r.file} [${r.classification}] (${r.operationId} ${r.status}) ${hashes} <- ${r.source}`);
}
NODE
}

run_android_local() {
  local baseline_id="$1"
  local legacy_sha="$2"
  local stage_dir="$3"
  local has_pass2="$4"
  local run_id="$5"

  if [[ -f "$HOME/.gradle/gradle.properties" ]] && grep -q '^thi360\.googleServicesJson' "$HOME/.gradle/gradle.properties"; then
    echo "ERROR: ~/.gradle/gradle.properties defines thi360.googleServicesJson" >&2
    return 2
  fi

  if [[ -z "${ANDROID_HOME:-}" && -n "${LOCALAPPDATA:-}" && -d "$LOCALAPPDATA/Android/Sdk" ]]; then
    if command -v cygpath >/dev/null 2>&1; then
      local android_home_win
      android_home_win="$(cygpath -w "$LOCALAPPDATA/Android/Sdk")"
      export ANDROID_HOME="$android_home_win"
    else
      export ANDROID_HOME="$LOCALAPPDATA/Android/Sdk"
    fi
  fi

  local worktree_dir="$TMP_ROOT/wt-${baseline_id}-${run_id}"
  ACTIVE_WORKTREES+=("$worktree_dir")
  git -C "$REPO_ROOT" worktree add --detach "$worktree_dir" "$legacy_sha" >/dev/null

  local gradle_cmd="./gradlew"
  if [[ -f "$worktree_dir/apps/android/gradlew.bat" ]] && [[ "$(uname -s)" =~ MINGW|MSYS|CYGWIN ]]; then
    gradle_cmd="./gradlew.bat"
  fi

  verify_junit() {
    local pass_label="$1"
    local require_pass="$2"
    local xml_report="$worktree_dir/apps/android/app/build/test-results/testDevDebugUnitTest/TEST-vn.unicom.thi360.core.network.ContractFixturesTest.xml"
    if [[ ! -f "$xml_report" ]]; then
      if [[ "$require_pass" == "1" ]]; then
        echo "ERROR: $pass_label missing Android JUnit report: $xml_report" >&2
        return 1
      fi
      return 0
    fi
    node - "$pass_label" "$xml_report" "$require_pass" <<'NODE'
const fs = require("node:fs");
const [label, xmlPath, requirePass] = process.argv.slice(2);
const xml = fs.readFileSync(xmlPath, "utf8");
const m = xml.match(/<testsuite\b[^>]*>/);
if (!m) {
  console.error(`ERROR: ${label} malformed JUnit XML: ${xmlPath}`);
  process.exit(1);
}
const attr = (k) => Number((m[0].match(new RegExp(`${k}="([^"]+)"`)) || [])[1] || "0");
const tests = attr("tests");
const failures = attr("failures");
const errors = attr("errors");
const skipped = attr("skipped");
console.log(`${label} ANDROID JUnit summary: tests=${tests} failures=${failures} errors=${errors} skipped=${skipped}`);
if (requirePass === "1" && (tests <= 0 || failures > 0 || errors > 0 || skipped > 0)) {
  console.error(`ERROR: ${label} expected tests>0 and 0 failures/errors/skipped`);
  process.exit(1);
}
NODE
  }

  echo "=== PASS 1 [immutable-legacy] Android ContractFixturesTest (baseline=$baseline_id @ $legacy_sha) ==="
  set +e
  (
    cd "$worktree_dir/apps/android"
    env -u THI360_GOOGLE_SERVICES_JSON "$gradle_cmd" \
      :app:generateMobileOpenApiClient \
      :app:testDevDebugUnitTest \
      --tests 'vn.unicom.thi360.core.network.ContractFixturesTest' \
      --rerun-tasks
  )
  local pass1_rc=$?
  set -e
  if [[ "$pass1_rc" -ne 0 ]]; then
    verify_junit "PASS 1 [immutable-legacy]" "0" || true
    return "$pass1_rc"
  fi
  verify_junit "PASS 1 [immutable-legacy]" "1"

  if [[ "$has_pass2" == "1" ]]; then
    echo "=== PASS 2 [head-delta] Android ContractFixturesTest (baseline=$baseline_id) ==="
    cp -R "$stage_dir/pass2/contracts/mobile/." "$worktree_dir/contracts/mobile/"
    set +e
    (
      cd "$worktree_dir/apps/android"
      env -u THI360_GOOGLE_SERVICES_JSON "$gradle_cmd" \
        :app:testDevDebugUnitTest \
        --tests 'vn.unicom.thi360.core.network.ContractFixturesTest' \
        --rerun-tasks
    )
    local pass2_rc=$?
    set -e
    git -C "$worktree_dir" checkout -- contracts/mobile >/dev/null 2>&1 || true
    git -C "$worktree_dir" clean -fd contracts/mobile >/dev/null 2>&1 || true
    if [[ "$pass2_rc" -ne 0 ]]; then
      verify_junit "PASS 2 [head-delta]" "0" || true
      return "$pass2_rc"
    fi
    verify_junit "PASS 2 [head-delta]" "1"
    return 0
  fi

  return 0
}

run_android_remote() {
  local baseline_id="$1"
  local legacy_sha="$2"
  local stage_dir="$3"
  local has_pass2="$4"
  local run_id="$5"

  local remote_script="$stage_dir/remote-android.sh"
  cat > "$remote_script" <<'REMOTE'
set -euo pipefail
BARE_REPO="$1"
BASELINE_ID="$2"
LEGACY_SHA="$3"
REMOTE_WT="$4"
REMOTE_TAR="$5"
HAS_PASS2="$6"
REMOTE_REF="$7"

LOCK_DIR="$HOME/ci-locks/android-legacy-decode"
LOCK_ACQUIRED=0
SIGNAL_RC=""
ACTIVE_REMOTE_PID=""
mkdir -p "$HOME/ci-locks" "$HOME/tmp"

cleanup_remote() {
  local rc="${SIGNAL_RC:-$?}"
  trap - EXIT INT TERM HUP
  set +e
  if [[ -n "$ACTIVE_REMOTE_PID" ]]; then
    kill "$ACTIVE_REMOTE_PID" >/dev/null 2>&1 || true
    wait "$ACTIVE_REMOTE_PID" >/dev/null 2>&1 || true
    ACTIVE_REMOTE_PID=""
  fi
  cd "$HOME" >/dev/null 2>&1 || cd / >/dev/null 2>&1 || true
  git --git-dir="$BARE_REPO" worktree remove --force "$REMOTE_WT" >/dev/null 2>&1 || true
  rm -rf "$REMOTE_WT" "$REMOTE_TAR" >/dev/null 2>&1 || true
  if [[ -n "$REMOTE_REF" ]]; then
    git --git-dir="$BARE_REPO" update-ref -d "$REMOTE_REF" >/dev/null 2>&1 || true
  fi
  if [[ "$LOCK_ACQUIRED" == "1" ]]; then
    rmdir "$LOCK_DIR" >/dev/null 2>&1 || true
  fi
  exit "$rc"
}
trap cleanup_remote EXIT
trap 'SIGNAL_RC=130; exit 130' INT
trap 'SIGNAL_RC=143; exit 143' TERM
trap 'SIGNAL_RC=129; exit 129' HUP

until mkdir "$LOCK_DIR" 2>/dev/null; do
  sleep 10 &
  ACTIVE_REMOTE_PID=$!
  wait "$ACTIVE_REMOTE_PID" || true
  ACTIVE_REMOTE_PID=""
done
LOCK_ACQUIRED=1

if [[ -f "$HOME/.gradle/gradle.properties" ]] && grep -q '^thi360\.googleServicesJson' "$HOME/.gradle/gradle.properties"; then
  echo "ERROR: ~/.gradle/gradle.properties defines thi360.googleServicesJson" >&2
  exit 2
fi

if [[ -z "${ANDROID_HOME:-}" ]]; then
  for candidate in "$HOME/Android/Sdk" "$HOME/android-sdk" "/opt/android-sdk"; do
    if [[ -d "$candidate" ]]; then
      export ANDROID_HOME="$candidate"
      break
    fi
  done
fi

git --git-dir="$BARE_REPO" worktree add --detach "$REMOTE_WT" "$LEGACY_SHA" >/dev/null

verify_junit() {
  local pass_label="$1"
  local require_pass="$2"
  local xml_report="$REMOTE_WT/apps/android/app/build/test-results/testDevDebugUnitTest/TEST-vn.unicom.thi360.core.network.ContractFixturesTest.xml"
  if [[ ! -f "$xml_report" ]]; then
    if [[ "$require_pass" == "1" ]]; then
      echo "ERROR: $pass_label missing Android JUnit report: $xml_report" >&2
      return 1
    fi
    return 0
  fi
  python3 - "$pass_label" "$xml_report" "$require_pass" <<'PY'
import sys, xml.etree.ElementTree as ET
label, path, require_pass = sys.argv[1], sys.argv[2], sys.argv[3]
root = ET.parse(path).getroot()
tests = int(root.attrib.get("tests", "0"))
failures = int(root.attrib.get("failures", "0"))
errors = int(root.attrib.get("errors", "0"))
skipped = int(root.attrib.get("skipped", "0"))
print(f"{label} ANDROID JUnit summary: tests={tests} failures={failures} errors={errors} skipped={skipped}")
if require_pass == "1" and (tests <= 0 or failures > 0 or errors > 0 or skipped > 0):
    print(f"ERROR: {label} expected tests>0 and 0 failures/errors/skipped", file=sys.stderr)
    sys.exit(1)
PY
}

echo "=== PASS 1 [immutable-legacy] Android ContractFixturesTest (baseline=$BASELINE_ID @ $LEGACY_SHA) ==="
(
  cd "$REMOTE_WT/apps/android"
  exec env -u THI360_GOOGLE_SERVICES_JSON ./gradlew --no-daemon \
    :app:generateMobileOpenApiClient \
    :app:testDevDebugUnitTest \
    --tests 'vn.unicom.thi360.core.network.ContractFixturesTest' \
    --rerun-tasks
) &
ACTIVE_REMOTE_PID=$!
set +e
wait "$ACTIVE_REMOTE_PID"
PASS1_RC=$?
set -e
ACTIVE_REMOTE_PID=""
if [[ "$PASS1_RC" -ne 0 ]]; then
  verify_junit "PASS 1 [immutable-legacy]" "0" || true
  exit "$PASS1_RC"
fi
verify_junit "PASS 1 [immutable-legacy]" "1"

if [[ "$HAS_PASS2" == "1" ]]; then
  echo "=== PASS 2 [head-delta] Android ContractFixturesTest (baseline=$BASELINE_ID) ==="
  tar -xf "$REMOTE_TAR" -C "$REMOTE_WT"
  (
    cd "$REMOTE_WT/apps/android"
    exec env -u THI360_GOOGLE_SERVICES_JSON ./gradlew --no-daemon \
      :app:testDevDebugUnitTest \
      --tests 'vn.unicom.thi360.core.network.ContractFixturesTest' \
      --rerun-tasks
  ) &
  ACTIVE_REMOTE_PID=$!
  set +e
  wait "$ACTIVE_REMOTE_PID"
  PASS2_RC=$?
  set -e
  ACTIVE_REMOTE_PID=""
  if [[ "$PASS2_RC" -ne 0 ]]; then
    verify_junit "PASS 2 [head-delta]" "0" || true
    exit "$PASS2_RC"
  fi
  verify_junit "PASS 2 [head-delta]" "1"
  exit 0
fi

exit 0
REMOTE

  run_remote_session \
    "android" \
    "Android remote" \
    "$ANDROID_SSH_HOST" \
    "${ANDROID_BARE_REPO:-}" \
    "$baseline_id" \
    "$legacy_sha" \
    "$stage_dir" \
    "$has_pass2" \
    "$run_id" \
    "$remote_script"
}

run_ios_local() {
  local baseline_id="$1"
  local legacy_sha="$2"
  local stage_dir="$3"
  local has_pass2="$4"
  local run_id="$5"

  local sim_override="${IOS_SIMULATOR:-}"
  local worktree_dir="$TMP_ROOT/wt-${baseline_id}-${run_id}"
  local derived_data="$TMP_ROOT/dd-${baseline_id}-${run_id}"
  local xcresult_p1="$TMP_ROOT/pass1-${baseline_id}-${run_id}.xcresult"
  local xcresult_p2="$TMP_ROOT/pass2-${baseline_id}-${run_id}.xcresult"
  ACTIVE_WORKTREES+=("$worktree_dir")

  local dest="$sim_override"
  if [[ -z "$dest" ]]; then
    local sim_udid
    sim_udid="$(xcrun simctl list devices available -j | python3 -c '
import json, sys
data = json.load(sys.stdin)
for rt, devs in sorted(data.get("devices", {}).items(), reverse=True):
    if "iOS-" in rt:
        for d in devs:
            if d.get("isAvailable"):
                print(d["udid"])
                sys.exit(0)
')"
    if [[ -z "$sim_udid" ]]; then
      echo "ERROR: No available iOS simulator found" >&2
      return 2
    fi
    dest="platform=iOS Simulator,id=${sim_udid}"
  fi

  git -C "$REPO_ROOT" worktree add --detach "$worktree_dir" "$legacy_sha" >/dev/null
  (cd "$worktree_dir/apps/ios" && xcodegen generate)

  verify_xcresult_local() {
    local pass_label="$1"
    local bundle_path="$2"
    local require_pass="$3"
    if [[ ! -d "$bundle_path" ]]; then
      if [[ "$require_pass" == "1" ]]; then
        echo "ERROR: $pass_label missing xcresult bundle: $bundle_path" >&2
        return 1
      fi
      return 0
    fi
    local summary_json
    if ! summary_json="$(xcrun xcresulttool get test-results summary --path "$bundle_path")"; then
      if [[ "$require_pass" == "1" ]]; then
        echo "ERROR: $pass_label failed to read xcresult summary" >&2
        return 1
      fi
      return 0
    fi
    printf '%s\n' "$summary_json"
    if [[ "$require_pass" == "1" ]]; then
      printf '%s' "$summary_json" | python3 -c '
import json, sys
label = sys.argv[1]
data = json.load(sys.stdin)
passed = int(data.get("passedTests", 0))
failed = int(data.get("failedTests", 0))
skipped = int(data.get("skippedTests", 0))
if passed <= 0 or failed > 0 or skipped > 0:
    print(f"ERROR: {label} expected passedTests>0 and 0 failed/skipped (got passed={passed}, failed={failed}, skipped={skipped})", file=sys.stderr)
    sys.exit(1)
' "$pass_label"
    fi
  }

  echo "=== PASS 1 [immutable-legacy] iOS ContractFixturesTests (baseline=$baseline_id @ $legacy_sha) ==="
  set +e
  (
    cd "$worktree_dir/apps/ios"
    xcodebuild test \
      -project Thi360.xcodeproj \
      -scheme Thi360Dev \
      -configuration DevDebug \
      -destination "$dest" \
      -derivedDataPath "$derived_data" \
      -onlyUsePackageVersionsFromResolvedFile \
      -skipPackagePluginValidation \
      -resultBundlePath "$xcresult_p1" \
      -only-testing:Thi360Tests/ContractFixturesTests
  )
  local pass1_rc=$?
  set -e
  if [[ "$pass1_rc" -ne 0 ]]; then
    verify_xcresult_local "PASS 1 [immutable-legacy]" "$xcresult_p1" "0" || true
    rm -rf "$derived_data" >/dev/null 2>&1 || true
    return "$pass1_rc"
  fi
  if ! verify_xcresult_local "PASS 1 [immutable-legacy]" "$xcresult_p1" "1"; then
    rm -rf "$derived_data" >/dev/null 2>&1 || true
    return 1
  fi

  if [[ "$has_pass2" == "1" ]]; then
    echo "=== PASS 2 [head-delta] iOS ContractFixturesTests (baseline=$baseline_id) ==="
    cp -R "$stage_dir/pass2/contracts/mobile/." "$worktree_dir/contracts/mobile/"
    set +e
    (
      cd "$worktree_dir/apps/ios"
      xcodebuild test \
        -project Thi360.xcodeproj \
        -scheme Thi360Dev \
        -configuration DevDebug \
        -destination "$dest" \
        -derivedDataPath "$derived_data" \
        -onlyUsePackageVersionsFromResolvedFile \
        -skipPackagePluginValidation \
        -resultBundlePath "$xcresult_p2" \
        -only-testing:Thi360Tests/ContractFixturesTests
    )
    local pass2_rc=$?
    set -e
    if [[ "$pass2_rc" -ne 0 ]]; then
      verify_xcresult_local "PASS 2 [head-delta]" "$xcresult_p2" "0" || true
      rm -rf "$derived_data" >/dev/null 2>&1 || true
      return "$pass2_rc"
    fi
    if ! verify_xcresult_local "PASS 2 [head-delta]" "$xcresult_p2" "1"; then
      rm -rf "$derived_data" >/dev/null 2>&1 || true
      return 1
    fi
    rm -rf "$derived_data" >/dev/null 2>&1 || true
    return 0
  fi

  rm -rf "$derived_data" >/dev/null 2>&1 || true
  return 0
}

run_ios_remote() {
  local baseline_id="$1"
  local legacy_sha="$2"
  local stage_dir="$3"
  local has_pass2="$4"
  local run_id="$5"

  local remote_script="$stage_dir/remote-ios.sh"
  cat > "$remote_script" <<'REMOTE'
set -euo pipefail
BARE_REPO="$1"
BASELINE_ID="$2"
LEGACY_SHA="$3"
REMOTE_WT="$4"
REMOTE_TAR="$5"
HAS_PASS2="$6"
REMOTE_REF="$7"
SIM_OVERRIDE="$8"

LOCK_DIR="$HOME/ci-locks/ios-simulator"
LOCK_ACQUIRED=0
SIGNAL_RC=""
ACTIVE_REMOTE_PID=""
DERIVED_DATA="${REMOTE_WT}-dd"
XCRESULT_P1="${REMOTE_WT}-pass1.xcresult"
XCRESULT_P2="${REMOTE_WT}-pass2.xcresult"
mkdir -p "$HOME/ci-locks" "$HOME/tmp"

cleanup_remote() {
  local rc="${SIGNAL_RC:-$?}"
  trap - EXIT INT TERM HUP
  set +e
  if [[ -n "$ACTIVE_REMOTE_PID" ]]; then
    kill "$ACTIVE_REMOTE_PID" >/dev/null 2>&1 || true
    wait "$ACTIVE_REMOTE_PID" >/dev/null 2>&1 || true
    ACTIVE_REMOTE_PID=""
  fi
  cd "$HOME" >/dev/null 2>&1 || cd / >/dev/null 2>&1 || true
  git --git-dir="$BARE_REPO" worktree remove --force "$REMOTE_WT" >/dev/null 2>&1 || true
  rm -rf "$REMOTE_WT" "$REMOTE_TAR" "$DERIVED_DATA" "$XCRESULT_P1" "$XCRESULT_P2" >/dev/null 2>&1 || true
  if [[ -n "$REMOTE_REF" ]]; then
    git --git-dir="$BARE_REPO" update-ref -d "$REMOTE_REF" >/dev/null 2>&1 || true
  fi
  if [[ "$LOCK_ACQUIRED" == "1" ]]; then
    rmdir "$LOCK_DIR" >/dev/null 2>&1 || true
  fi
  exit "$rc"
}
trap cleanup_remote EXIT
trap 'SIGNAL_RC=130; exit 130' INT
trap 'SIGNAL_RC=143; exit 143' TERM
trap 'SIGNAL_RC=129; exit 129' HUP

until mkdir "$LOCK_DIR" 2>/dev/null; do
  sleep 10 &
  ACTIVE_REMOTE_PID=$!
  wait "$ACTIVE_REMOTE_PID" || true
  ACTIVE_REMOTE_PID=""
done
LOCK_ACQUIRED=1

export DEVELOPER_DIR="/Applications/Xcode.app/Contents/Developer"
echo "=== iOS build host environment ==="
echo "  baseline:     $BASELINE_ID"
echo "  sim_override: ${SIM_OVERRIDE:-<auto>}"
echo "  has_pass2:    $HAS_PASS2"
xcodebuild -version

if [[ -n "$SIM_OVERRIDE" ]]; then
  DEST="$SIM_OVERRIDE"
else
  SIM_UDID="$(xcrun simctl list devices available -j | python3 -c '
import json, sys
data = json.load(sys.stdin)
for rt, devs in sorted(data.get("devices", {}).items(), reverse=True):
    if "iOS-27-1" in rt or "iOS-27-0" in rt or "iOS-26-5" in rt:
        for d in devs:
            if d.get("isAvailable"):
                print(d["udid"])
                sys.exit(0)
for rt, devs in sorted(data.get("devices", {}).items(), reverse=True):
    if "iOS-" in rt:
        for d in devs:
            if d.get("isAvailable"):
                print(d["udid"])
                sys.exit(0)
')"
  if [[ -z "$SIM_UDID" ]]; then
    echo "ERROR: No available iOS simulator found on iOS host" >&2
    exit 2
  fi
  DEST="platform=iOS Simulator,id=${SIM_UDID}"
fi
echo "  destination:  $DEST"

git --git-dir="$BARE_REPO" worktree add --detach "$REMOTE_WT" "$LEGACY_SHA" >/dev/null

DIRTY_LEGACY="$(git -C "$REMOTE_WT" status --porcelain -- contracts/mobile)"
if [[ -n "$DIRTY_LEGACY" ]]; then
  echo "ERROR: remote legacy worktree contracts/mobile is unexpectedly modified before Pass 1" >&2
  exit 2
fi

(cd "$REMOTE_WT/apps/ios" && xcodegen generate)

verify_xcresult_remote() {
  local pass_label="$1"
  local bundle_path="$2"
  local require_pass="$3"
  if [[ ! -d "$bundle_path" ]]; then
    if [[ "$require_pass" == "1" ]]; then
      echo "ERROR: $pass_label missing xcresult bundle: $bundle_path" >&2
      return 1
    fi
    return 0
  fi
  echo "--- $pass_label xcresult summary ---"
  local summary_json
  if ! summary_json="$(xcrun xcresulttool get test-results summary --path "$bundle_path")"; then
    if [[ "$require_pass" == "1" ]]; then
      echo "ERROR: $pass_label failed to read xcresult summary" >&2
      return 1
    fi
    return 0
  fi
  printf '%s\n' "$summary_json"
  if [[ "$require_pass" == "1" ]]; then
    printf '%s' "$summary_json" | python3 -c '
import json, sys
label = sys.argv[1]
data = json.load(sys.stdin)
passed = int(data.get("passedTests", 0))
failed = int(data.get("failedTests", 0))
skipped = int(data.get("skippedTests", 0))
if passed <= 0 or failed > 0 or skipped > 0:
    print(f"ERROR: {label} expected passedTests>0 and 0 failed/skipped (got passed={passed}, failed={failed}, skipped={skipped})", file=sys.stderr)
    sys.exit(1)
' "$pass_label"
  fi
}

echo "=== PASS 1 [immutable-legacy] iOS ContractFixturesTests (baseline=$BASELINE_ID @ $LEGACY_SHA) ==="
(
  cd "$REMOTE_WT/apps/ios"
  exec xcodebuild test \
    -project Thi360.xcodeproj \
    -scheme Thi360Dev \
    -configuration DevDebug \
    -destination "$DEST" \
    -derivedDataPath "$DERIVED_DATA" \
    -onlyUsePackageVersionsFromResolvedFile \
    -skipPackagePluginValidation \
    -resultBundlePath "$XCRESULT_P1" \
    -only-testing:Thi360Tests/ContractFixturesTests
) &
ACTIVE_REMOTE_PID=$!
set +e
wait "$ACTIVE_REMOTE_PID"
PASS1_RC=$?
set -e
ACTIVE_REMOTE_PID=""

if [[ "$PASS1_RC" -ne 0 ]]; then
  verify_xcresult_remote "PASS 1 [immutable-legacy]" "$XCRESULT_P1" "0" || true
  exit "$PASS1_RC"
fi
verify_xcresult_remote "PASS 1 [immutable-legacy]" "$XCRESULT_P1" "1"

if [[ "$HAS_PASS2" == "1" ]]; then
  echo "=== PASS 2 [head-delta] iOS ContractFixturesTests (baseline=$BASELINE_ID) ==="
  tar -xf "$REMOTE_TAR" -C "$REMOTE_WT"
  (
    cd "$REMOTE_WT/apps/ios"
    exec xcodebuild test \
      -project Thi360.xcodeproj \
      -scheme Thi360Dev \
      -configuration DevDebug \
      -destination "$DEST" \
      -derivedDataPath "$DERIVED_DATA" \
      -onlyUsePackageVersionsFromResolvedFile \
      -skipPackagePluginValidation \
      -resultBundlePath "$XCRESULT_P2" \
      -only-testing:Thi360Tests/ContractFixturesTests
  ) &
  ACTIVE_REMOTE_PID=$!
  set +e
  wait "$ACTIVE_REMOTE_PID"
  PASS2_RC=$?
  set -e
  ACTIVE_REMOTE_PID=""

  if [[ "$PASS2_RC" -ne 0 ]]; then
    verify_xcresult_remote "PASS 2 [head-delta]" "$XCRESULT_P2" "0" || true
    exit "$PASS2_RC"
  fi
  verify_xcresult_remote "PASS 2 [head-delta]" "$XCRESULT_P2" "1"
  exit 0
fi

exit 0
REMOTE

  run_remote_session \
    "ios" \
    "iOS" \
    "$IOS_SSH_HOST" \
    "${IOS_BARE_REPO:-}" \
    "$baseline_id" \
    "$legacy_sha" \
    "$stage_dir" \
    "$has_pass2" \
    "$run_id" \
    "$remote_script" \
    "${IOS_SIMULATOR:-}"
}

RUN_ID="$(date +%Y%m%d%H%M%S)-$$"
PROCESSED_BASELINES=0

for line in "${BASELINE_LINES[@]}"; do
  BASELINE_ID="${line%%$'\t'*}"
  LEGACY_SHA_RAW="${line#*$'\t'}"
  LEGACY_SHA="$(git -C "$REPO_ROOT" rev-parse --verify "${LEGACY_SHA_RAW}^{commit}")"
  STAGE_DIR="$TMP_ROOT/stage-${BASELINE_ID}"

  prepare_stage "$BASELINE_ID" "$LEGACY_SHA" "$STAGE_DIR"
  PLAN_SUMMARY="$(node -e '
const p = JSON.parse(require("node:fs").readFileSync(process.argv[1], "utf8"));
console.log(`${p.hasPass2 ? "1" : "0"}\t${p.legacyCount || 0}\t${Array.isArray(p.records) ? p.records.length : 0}`);
' "$STAGE_DIR/plan.json" | tr -d '\r')"
  IFS=$'\t' read -r HAS_PASS2 LEGACY_COUNT SELECTED_COUNT <<EOF
$PLAN_SUMMARY
EOF
  if [[ "${LEGACY_COUNT:-0}" -le 0 || "${SELECTED_COUNT:-0}" -le 0 ]]; then
    echo "ERROR: staging plan for baseline $BASELINE_ID decoded 0 fixtures (legacy=${LEGACY_COUNT:-0}, selected=${SELECTED_COUNT:-0})" >&2
    exit 2
  fi

  if [[ "$PLATFORM" == "android" ]]; then
    if [[ -n "${ANDROID_SSH_HOST:-}" ]]; then
      run_android_remote "$BASELINE_ID" "$LEGACY_SHA" "$STAGE_DIR" "$HAS_PASS2" "$RUN_ID"
    else
      run_android_local "$BASELINE_ID" "$LEGACY_SHA" "$STAGE_DIR" "$HAS_PASS2" "$RUN_ID"
    fi
  else
    if [[ -n "${IOS_SSH_HOST:-}" ]]; then
      run_ios_remote "$BASELINE_ID" "$LEGACY_SHA" "$STAGE_DIR" "$HAS_PASS2" "$RUN_ID"
    elif [[ "$(uname -s)" == "Darwin" ]]; then
      run_ios_local "$BASELINE_ID" "$LEGACY_SHA" "$STAGE_DIR" "$HAS_PASS2" "$RUN_ID"
    else
      echo "ERROR: IOS_SSH_HOST must be set when running iOS legacy-decode on $(uname -s)" >&2
      exit 2
    fi
  fi
  PROCESSED_BASELINES=$((PROCESSED_BASELINES + 1))
done

if [[ "$PROCESSED_BASELINES" -eq 0 ]]; then
  echo "ERROR: no baselines executed" >&2
  exit 2
fi
