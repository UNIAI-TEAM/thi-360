#!/usr/bin/env node
// Checks the App Store declarations that app code can silently invalidate:
// 1. every Apple "required reason" API the app's Swift code calls is declared, with an Apple
//    reason code, in PrivacyInfo.xcprivacy;
// 2. ITSAppUsesNonExemptEncryption=false still holds (see checkExportCompliance).
// Categories, symbols and reason codes: Apple "Describing use of required reason API" and
// NSPrivacyAccessedAPIType reference, read 2026-12-01:
// https://developer.apple.com/documentation/bundleresources/describing-use-of-required-reason-api
// https://developer.apple.com/documentation/bundleresources/app-privacy-configuration/nsprivacyaccessedapitypes/nsprivacyaccessedapitype
import { readFileSync, readdirSync, realpathSync, statSync } from "node:fs";
import { join, relative, resolve, dirname } from "node:path";
import { fileURLToPath } from "node:url";

export const REQUIRED_REASON_CATEGORIES = {
  NSPrivacyAccessedAPICategoryUserDefaults: {
    symbols: [/\bUserDefaults\b/, /\bNSUserDefaults\b/, /@AppStorage\b/],
    reasons: ["CA92.1", "1C8F.1", "C56D.1", "AC6B.1"],
  },
  NSPrivacyAccessedAPICategorySystemBootTime: {
    symbols: [/\bsystemUptime\b/, /\bmach_absolute_time\b/],
    reasons: ["35F9.1", "8FFB.1", "3D61.1"],
  },
  NSPrivacyAccessedAPICategoryFileTimestamp: {
    symbols: [
      /\bcreationDate\b/,
      /\bmodificationDate\b/,
      /\bfileModificationDate\b/,
      /\bcontentModificationDateKey\b/,
      /\bcreationDateKey\b/,
      /\bgetattrlist\b/,
      /\bgetattrlistbulk\b/,
      /\bfgetattrlist\b/,
      /\bgetattrlistat\b/,
      /\b[fl]?stat\s*\(/,
      /\bfstatat\s*\(/,
      /\battributesOfItem\b/,
    ],
    reasons: ["DDA9.1", "C617.1", "3B52.1", "0A2A.1"],
  },
  NSPrivacyAccessedAPICategoryDiskSpace: {
    symbols: [
      /\bvolumeAvailableCapacity\w*/,
      /\bvolumeTotalCapacity\w*/,
      /\bsystemFreeSize\b/,
      /\bsystemSize\b/,
      /\bf?statv?fs\s*\(/,
      /\bf?getattrlist\b/,
      /\bgetattrlistat\b/,
    ],
    reasons: ["85F4.1", "E174.1", "7D9E.1", "B728.1"],
  },
  NSPrivacyAccessedAPICategoryActiveKeyboards: {
    symbols: [/\bactiveInputModes\b/],
    reasons: ["3EC4.1", "54BD.1"],
  },
};

function parsePlist(xml) {
  const tokens = xml
    .replace(/<\?xml[^>]*\?>|<!DOCTYPE[^>]*>|<!--[\s\S]*?-->/g, "")
    .match(/<[^>]+>|[^<]+/g)
    .filter((t) => t.trim() !== "");
  let i = 0;
  const text = (tag) => {
    const value = tokens[i] === `</${tag}>` ? "" : tokens[i++];
    if (tokens[i++] !== `</${tag}>`) throw new Error(`expected </${tag}>`);
    return value.trim();
  };
  const value = () => {
    const tag = tokens[i++];
    if (tag === "<true/>") return true;
    if (tag === "<false/>") return false;
    if (tag === "<array/>") return [];
    if (tag === "<dict/>") return {};
    if (tag === "<string>") return text("string");
    if (tag === "<integer>") return Number(text("integer"));
    if (tag === "<array>") {
      const items = [];
      while (tokens[i] !== "</array>") items.push(value());
      i++;
      return items;
    }
    if (tag === "<dict>") {
      const dict = {};
      while (tokens[i] !== "</dict>") {
        if (tokens[i++] !== "<key>") throw new Error("expected <key>");
        const key = text("key");
        dict[key] = value();
      }
      i++;
      return dict;
    }
    throw new Error(`unsupported plist token ${tag}`);
  };
  if (tokens[i++] !== '<plist version="1.0">') throw new Error("missing <plist>");
  return value();
}

function swiftFiles(dir) {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return swiftFiles(path);
    return name.endsWith(".swift") ? [path] : [];
  });
}

function stripLineComments(source) {
  return source.replace(/^((?:[^"\n]|"(?:[^"\\\n]|\\.)*")*?)\/\/.*$/gm, "$1");
}

export function usedCategories(sourceDir) {
  const used = new Map();
  for (const file of swiftFiles(sourceDir)) {
    const lines = stripLineComments(readFileSync(file, "utf8")).split("\n");
    lines.forEach((line, index) => {
      for (const [category, { symbols }] of Object.entries(REQUIRED_REASON_CATEGORIES)) {
        if (symbols.some((symbol) => symbol.test(line))) {
          if (!used.has(category)) used.set(category, []);
          used.get(category).push(`${relative(sourceDir, file).replaceAll("\\", "/")}:${index + 1}`);
        }
      }
    });
  }
  return used;
}

export function checkPrivacyManifest({ sourceDir, manifestPath }) {
  const errors = [];
  let manifest;
  try {
    manifest = parsePlist(readFileSync(manifestPath, "utf8"));
  } catch (error) {
    return [`cannot read privacy manifest ${manifestPath}: ${error.message}`];
  }
  if (manifest.NSPrivacyTracking !== false) {
    errors.push("NSPrivacyTracking must be false: the app does not track users");
  }
  const declared = new Map();
  for (const entry of manifest.NSPrivacyAccessedAPITypes ?? []) {
    const category = entry.NSPrivacyAccessedAPIType;
    const reasons = entry.NSPrivacyAccessedAPITypeReasons ?? [];
    const known = REQUIRED_REASON_CATEGORIES[category];
    if (!known) {
      errors.push(`unknown required-reason API category ${category}`);
      continue;
    }
    if (reasons.length === 0) errors.push(`${category} declares no reason`);
    for (const reason of reasons) {
      if (!known.reasons.includes(reason)) errors.push(`${category} has reason ${reason}, not one of ${known.reasons.join(", ")}`);
    }
    declared.set(category, reasons);
  }
  for (const [category, sites] of usedCategories(sourceDir)) {
    if (!declared.has(category)) {
      errors.push(`${category} is used but not declared in the privacy manifest: ${sites.join(", ")}`);
    }
  }
  return errors;
}

// ITSAppUsesNonExemptEncryption=false holds only while the app uses encryption built into the OS
// (URLSession HTTPS, Keychain, CryptoKit, CommonCrypto). These libraries ship their own
// implementation (BoringSSL, OpenSSL, libsodium, pure Swift), so adding one needs a new review.
// swift-crypto's `Crypto` module only re-exports CryptoKit on Apple platforms and is not listed;
// its package is, because it also vends `_CryptoExtras` on BoringSSL.
// https://developer.apple.com/documentation/security/complying-with-encryption-export-regulations
export const NON_OS_CRYPTO_MODULES = [
  "_CryptoExtras",
  "CCryptoBoringSSL",
  "NIOSSL",
  "CNIOBoringSSL",
  "BoringSSL",
  "OpenSSL",
  "COpenSSL",
  "CryptoSwift",
  "Sodium",
  "Clibsodium",
  "Tink",
  "SQLCipher",
];
export const NON_OS_CRYPTO_PACKAGES = ["swift-crypto", "swift-nio-ssl", "cryptoswift", "swift-sodium", "openssl", "tink-objc", "sqlcipher"];

const IMPORT_PATTERN = new RegExp(
  String.raw`^\s*(?:@\w+(?:\([^)]*\))?\s+)*(?:(?:public|package|internal|fileprivate|private)\s+)?import\s+(?:\w+\s+)?(${NON_OS_CRYPTO_MODULES.join("|")})\b`,
);

export function checkExportCompliance({ sourceDir, infoPlistPaths, packageResolvedPath }) {
  const errors = [];
  for (const path of infoPlistPaths) {
    const value = parsePlist(readFileSync(path, "utf8")).ITSAppUsesNonExemptEncryption;
    if (value !== false) errors.push(`${path}: ITSAppUsesNonExemptEncryption must be false, found ${value}`);
  }
  for (const file of swiftFiles(sourceDir)) {
    stripLineComments(readFileSync(file, "utf8"))
      .split("\n")
      .forEach((line, index) => {
        for (const statement of line.split(";")) {
          const match = statement.match(IMPORT_PATTERN);
          if (match) {
            errors.push(
              `${relative(sourceDir, file).replaceAll("\\", "/")}:${index + 1} imports ${match[1]}, a non-OS encryption library: review ITSAppUsesNonExemptEncryption=false`,
            );
          }
        }
      });
  }
  const pins = JSON.parse(readFileSync(packageResolvedPath, "utf8")).pins ?? [];
  for (const { identity } of pins) {
    if (NON_OS_CRYPTO_PACKAGES.includes(identity)) {
      errors.push(`Package.resolved pins ${identity}, which ships non-OS encryption: review ITSAppUsesNonExemptEncryption=false`);
    }
  }
  return errors;
}

const scriptPath = fileURLToPath(import.meta.url);
if (process.argv[1] && realpathSync(process.argv[1]) === realpathSync(scriptPath)) {
  const iosRoot = resolve(dirname(scriptPath), "..");
  const sourceDir = join(iosRoot, "Thi360");
  const errors = [
    ...checkPrivacyManifest({ sourceDir, manifestPath: join(iosRoot, "Thi360/Resources/PrivacyInfo.xcprivacy") }),
    ...checkExportCompliance({
      sourceDir,
      infoPlistPaths: ["Info-Dev.plist", "Info-Demo.plist"].map((name) => join(iosRoot, "Thi360/Resources", name)),
      packageResolvedPath: join(iosRoot, "Thi360.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved"),
    }),
  ];
  if (errors.length > 0) {
    for (const error of errors) console.error(`check-store-declarations: ${error}`);
    process.exit(1);
  }
  console.log(
    "check-store-declarations: every required-reason API used in Thi360/ is declared with an Apple reason code; export compliance declares only OS-provided encryption",
  );
}
