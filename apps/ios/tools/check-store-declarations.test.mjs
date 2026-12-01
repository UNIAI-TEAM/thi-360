import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { checkExportCompliance, checkPrivacyManifest } from "./check-store-declarations.mjs";

const iosRoot = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const appManifest = join(iosRoot, "Thi360/Resources/PrivacyInfo.xcprivacy");

function manifest(entries, tracking = "<false/>") {
  const types = entries
    .map(
      ([category, reasons]) => `<dict>
        <key>NSPrivacyAccessedAPIType</key><string>${category}</string>
        <key>NSPrivacyAccessedAPITypeReasons</key><array>${reasons.map((r) => `<string>${r}</string>`).join("")}</array>
      </dict>`,
    )
    .join("");
  return `<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
  <key>NSPrivacyTracking</key>${tracking}
  <key>NSPrivacyAccessedAPITypes</key><array>${types}</array>
</dict></plist>`;
}

function fixture(swiftSources, manifestXml) {
  const root = mkdtempSync(join(tmpdir(), "privacy-manifest-"));
  const sourceDir = join(root, "Thi360");
  mkdirSync(join(sourceDir, "Feature"), { recursive: true });
  for (const [name, source] of Object.entries(swiftSources)) writeFileSync(join(sourceDir, name), source);
  const manifestPath = join(root, "PrivacyInfo.xcprivacy");
  if (manifestXml !== undefined) writeFileSync(manifestPath, manifestXml);
  return { root, sourceDir, manifestPath };
}

function check(swiftSources, manifestXml) {
  const { root, sourceDir, manifestPath } = fixture(swiftSources, manifestXml);
  try {
    return checkPrivacyManifest({ sourceDir, manifestPath });
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
}

const appDeclared = [
  ["NSPrivacyAccessedAPICategoryUserDefaults", ["CA92.1"]],
  ["NSPrivacyAccessedAPICategorySystemBootTime", ["35F9.1"]],
];

test("app sources pass against the committed manifest", () => {
  assert.deepEqual(checkPrivacyManifest({ sourceDir: join(iosRoot, "Thi360"), manifestPath: appManifest }), []);
});

test("missing manifest fails", () => {
  const errors = check({ "A.swift": "let d = UserDefaults.standard\n" }, undefined);
  assert.equal(errors.length, 1);
  assert.match(errors[0], /cannot read privacy manifest/);
});

test("canary: a newly used required-reason API not in the manifest fails and names the call site", () => {
  const errors = check(
    {
      "A.swift": "let d = UserDefaults.standard\nlet t = ProcessInfo.processInfo.systemUptime\n",
      "Feature/Cache.swift": "import Foundation\nlet attrs = try FileManager.default.attributesOfItem(atPath: path)\n",
    },
    manifest(appDeclared),
  );
  assert.deepEqual(errors, [
    "NSPrivacyAccessedAPICategoryFileTimestamp is used but not declared in the privacy manifest: Feature/Cache.swift:2",
  ]);
});

test("canary: dropping a declared category that the code still uses fails", () => {
  const errors = check(
    { "Audio.swift": "let now = ProcessInfo.processInfo.systemUptime\n" },
    manifest([["NSPrivacyAccessedAPICategoryUserDefaults", ["CA92.1"]]]),
  );
  assert.deepEqual(errors, [
    "NSPrivacyAccessedAPICategorySystemBootTime is used but not declared in the privacy manifest: Audio.swift:1",
  ]);
});

test("every category is detected from its Apple API symbols", () => {
  const errors = check(
    {
      "Disk.swift": "let v = values.volumeAvailableCapacityForImportantUsage\n",
      "Keys.swift": "let m = UITextInputMode.activeInputModes\n",
      "Boot.swift": "let t = mach_absolute_time()\n",
      "Prefs.swift": "@AppStorage(\"k\") var k = false\n",
    },
    manifest([]),
  );
  assert.deepEqual(
    errors.map((e) => e.split(" ")[0]).sort(),
    [
      "NSPrivacyAccessedAPICategoryActiveKeyboards",
      "NSPrivacyAccessedAPICategoryDiskSpace",
      "NSPrivacyAccessedAPICategorySystemBootTime",
      "NSPrivacyAccessedAPICategoryUserDefaults",
    ],
  );
});

test("a reason code that is not Apple's for that category fails", () => {
  const errors = check(
    { "A.swift": "let d = UserDefaults.standard\n" },
    manifest([["NSPrivacyAccessedAPICategoryUserDefaults", ["35F9.1"]]]),
  );
  assert.deepEqual(errors, [
    "NSPrivacyAccessedAPICategoryUserDefaults has reason 35F9.1, not one of CA92.1, 1C8F.1, C56D.1, AC6B.1",
  ]);
});

test("tracking must stay off", () => {
  const errors = check({}, manifest([], "<true/>"));
  assert.deepEqual(errors, ["NSPrivacyTracking must be false: the app does not track users"]);
});

test("a symbol mentioned only in a line comment is not a use", () => {
  assert.deepEqual(check({ "A.swift": "// UserDefaults is not used here\nlet x = 1 // systemUptime\n" }, manifest([])), []);
});

test("a use after a string containing // on the same line is still found", () => {
  const errors = check(
    { "A.swift": 'let u = URL(string: "https://x.vn")!; let d = UserDefaults.standard\n' },
    manifest([]),
  );
  assert.deepEqual(errors, ["NSPrivacyAccessedAPICategoryUserDefaults is used but not declared in the privacy manifest: A.swift:1"]);
});

test("canary: getattrlist needs DiskSpace as well as FileTimestamp", () => {
  const errors = check(
    { "Attrs.swift": "let rc = getattrlist(path, &list, &buffer, size, 0)\n" },
    manifest([["NSPrivacyAccessedAPICategoryFileTimestamp", ["C617.1"]]]),
  );
  assert.deepEqual(errors, ["NSPrivacyAccessedAPICategoryDiskSpace is used but not declared in the privacy manifest: Attrs.swift:1"]);
});

const appResources = join(iosRoot, "Thi360/Resources");
const appPackageResolved = join(iosRoot, "Thi360.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved");

function infoPlist(encryptionKey) {
  return `<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
  <key>CFBundleDisplayName</key><string>Thi360</string>
  ${encryptionKey}
  <key>UILaunchScreen</key><dict/>
</dict></plist>`;
}

function exportCheck(swiftSources, plistXml, pins = []) {
  const { root, sourceDir } = fixture(swiftSources, undefined);
  const plistPath = join(root, "Info.plist");
  const resolvedPath = join(root, "Package.resolved");
  writeFileSync(plistPath, plistXml);
  writeFileSync(resolvedPath, JSON.stringify({ pins: pins.map((identity) => ({ identity })) }));
  try {
    return checkExportCompliance({ sourceDir, infoPlistPaths: [plistPath], packageResolvedPath: resolvedPath });
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
}

const exempt = "<key>ITSAppUsesNonExemptEncryption</key><false/>";

test("app plists and packages pass the export-compliance check", () => {
  assert.deepEqual(
    checkExportCompliance({
      sourceDir: join(iosRoot, "Thi360"),
      infoPlistPaths: ["Info-Dev.plist", "Info-Demo.plist"].map((name) => join(appResources, name)),
      packageResolvedPath: appPackageResolved,
    }),
    [],
  );
});

test("missing ITSAppUsesNonExemptEncryption fails", () => {
  const errors = exportCheck({}, infoPlist(""));
  assert.equal(errors.length, 1);
  assert.match(errors[0], /ITSAppUsesNonExemptEncryption must be false, found undefined/);
});

test("ITSAppUsesNonExemptEncryption=true fails", () => {
  const errors = exportCheck({}, infoPlist("<key>ITSAppUsesNonExemptEncryption</key><true/>"));
  assert.match(errors[0], /must be false, found true/);
});

test("OS-provided encryption imports pass, including swift-crypto's CryptoKit re-export", () => {
  assert.deepEqual(
    exportCheck(
      { "A.swift": "import CryptoKit\nimport CommonCrypto\nimport Security\nimport CryptoTokenKit\nimport struct Crypto.SHA256\n" },
      infoPlist(exempt),
    ),
    [],
  );
});

test("canary: importing a non-OS encryption library fails and names the call site", () => {
  const errors = exportCheck(
    {
      "Feature/Vault.swift": "import Foundation\n@preconcurrency import CryptoSwift\n",
      "B.swift": "import _CryptoExtras\n",
      "C.swift": "internal import NIOSSL\n",
      "D.swift": '@_spi(Internal) public import Sodium\nimport Foundation; import OpenSSL\nlet u = "https://x.vn" // import Tink\n',
    },
    infoPlist(exempt),
  );
  assert.deepEqual(errors.sort(), [
    "B.swift:1 imports _CryptoExtras, a non-OS encryption library: review ITSAppUsesNonExemptEncryption=false",
    "C.swift:1 imports NIOSSL, a non-OS encryption library: review ITSAppUsesNonExemptEncryption=false",
    "D.swift:1 imports Sodium, a non-OS encryption library: review ITSAppUsesNonExemptEncryption=false",
    "D.swift:2 imports OpenSSL, a non-OS encryption library: review ITSAppUsesNonExemptEncryption=false",
    "Feature/Vault.swift:2 imports CryptoSwift, a non-OS encryption library: review ITSAppUsesNonExemptEncryption=false",
  ]);
});

test("canary: pinning a package that ships non-OS encryption fails", () => {
  assert.deepEqual(exportCheck({}, infoPlist(exempt), ["swiftsoup", "swift-crypto", "swift-nio-ssl"]), [
    "Package.resolved pins swift-crypto, which ships non-OS encryption: review ITSAppUsesNonExemptEncryption=false",
    "Package.resolved pins swift-nio-ssl, which ships non-OS encryption: review ITSAppUsesNonExemptEncryption=false",
  ]);
});
