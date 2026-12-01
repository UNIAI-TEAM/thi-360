#!/usr/bin/env node
// Fails when app Swift code calls an Apple "required reason" API whose category is not
// declared, with an Apple reason code, in the app's PrivacyInfo.xcprivacy.
// Categories, symbols and reason codes: Apple "Describing use of required reason API" and
// NSPrivacyAccessedAPIType reference, read 2026-12-01:
// https://developer.apple.com/documentation/bundleresources/describing-use-of-required-reason-api
// https://developer.apple.com/documentation/bundleresources/app-privacy-configuration/nsprivacyaccessedapitypes/nsprivacyaccessedapitype
import { readFileSync, readdirSync, statSync } from "node:fs";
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
  return source.replace(/\/\/.*$/gm, "");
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
// (URLSession HTTPS, Keychain, CryptoKit, CommonCrypto). Bundling one of these libraries makes
// that declaration need a new review.
// https://developer.apple.com/documentation/security/complying-with-encryption-export-regulations
export const NON_OS_CRYPTO_MODULES = [
  "CryptoSwift",
  "Sodium",
  "Clibsodium",
  "OpenSSL",
  "COpenSSL",
  "BoringSSL",
  "CCryptoBoringSSL",
  "Crypto",
  "_CryptoExtras",
  "RNCryptor",
  "IDZSwiftCommonCrypto",
  "SwiftyRSA",
  "Tink",
  "SQLCipher",
];
export const NON_OS_CRYPTO_PACKAGES = ["cryptoswift", "swift-sodium", "openssl", "swift-crypto", "rncryptor", "swiftyrsa", "tink-objc", "sqlcipher"];

export function checkExportCompliance({ sourceDir, infoPlistPaths, packageResolvedPath }) {
  const errors = [];
  for (const path of infoPlistPaths) {
    const value = parsePlist(readFileSync(path, "utf8")).ITSAppUsesNonExemptEncryption;
    if (value !== false) errors.push(`${path}: ITSAppUsesNonExemptEncryption must be false, found ${value}`);
  }
  const importPattern = new RegExp(`^\\s*(?:@\\w+\\s+)*import\\s+(?:\\w+\\s+)?(${NON_OS_CRYPTO_MODULES.join("|")})(?:\\.|\\s|$)`);
  for (const file of swiftFiles(sourceDir)) {
    stripLineComments(readFileSync(file, "utf8"))
      .split("\n")
      .forEach((line, index) => {
        const match = line.match(importPattern);
        if (match) {
          errors.push(
            `${relative(sourceDir, file).replaceAll("\\", "/")}:${index + 1} imports ${match[1]}, a non-OS encryption library: review ITSAppUsesNonExemptEncryption=false`,
          );
        }
      });
  }
  const pins = JSON.parse(readFileSync(packageResolvedPath, "utf8")).pins ?? [];
  for (const { identity } of pins) {
    if (NON_OS_CRYPTO_PACKAGES.includes(identity)) {
      errors.push(`Package.resolved pins ${identity}, a non-OS encryption library: review ITSAppUsesNonExemptEncryption=false`);
    }
  }
  return errors;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const iosRoot = resolve(dirname(fileURLToPath(import.meta.url)), "..");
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
    for (const error of errors) console.error(`check-privacy-manifest: ${error}`);
    process.exit(1);
  }
  console.log(
    "check-privacy-manifest: every required-reason API used in Thi360/ is declared with an Apple reason code; export compliance declares only OS-provided encryption",
  );
}
