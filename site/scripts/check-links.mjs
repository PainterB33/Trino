#!/usr/bin/env node
// Validates the static site: every local href/src in the HTML pages must
// resolve to a real file inside site/. External URLs, anchors, data: URIs
// and entries listed in pending-assets.txt (assets Thomas still has to
// produce) are skipped. Exits non-zero on any broken local reference.

import { existsSync, readFileSync, readdirSync } from "node:fs";
import { dirname, join, normalize } from "node:path";
import { fileURLToPath } from "node:url";

const siteRoot = join(dirname(fileURLToPath(import.meta.url)), "..");

const pending = new Set(
  existsSync(join(siteRoot, "pending-assets.txt"))
    ? readFileSync(join(siteRoot, "pending-assets.txt"), "utf8")
        .split("\n")
        .map((l) => l.trim())
        .filter((l) => l && !l.startsWith("#"))
    : [],
);

const htmlFiles = readdirSync(siteRoot).filter((f) => f.endsWith(".html"));

const refPattern = /(?:href|src)\s*=\s*"([^"]+)"/g;
const cssUrlPattern = /url\(\s*["']?([^"')]+)["']?\s*\)/g;
const skippable = /^(?:https?:|mailto:|tel:|data:|#|javascript:)/i;

let failures = 0;
let checked = 0;

function checkRef(fromFile, ref) {
  if (skippable.test(ref)) return;
  const pathOnly = ref.split("#")[0].split("?")[0];
  if (!pathOnly) return;
  const base = fromFile.includes("/")
    ? join(siteRoot, dirname(fromFile))
    : siteRoot;
  const resolved = normalize(join(base, pathOnly));
  const rel = resolved.slice(siteRoot.length + 1).replaceAll("\\", "/");
  if (!resolved.startsWith(siteRoot)) {
    console.error(`${fromFile}: link escapes site root -> ${ref}`);
    failures++;
    return;
  }
  if (pending.has(rel)) return;
  checked++;
  if (!existsSync(resolved)) {
    console.error(`${fromFile}: broken local reference -> ${ref}`);
    failures++;
  }
}

for (const file of htmlFiles) {
  const html = readFileSync(join(siteRoot, file), "utf8");
  for (const match of html.matchAll(refPattern)) {
    checkRef(file, match[1]);
  }
}

const assetsDir = join(siteRoot, "assets");
const jsFetchPattern = /loadJson\(\s*"([^"]+)"\s*\)/g;
for (const name of readdirSync(assetsDir)) {
  const lower = name.toLowerCase();
  if (lower.endsWith(".css")) {
    const rel = `assets/${name}`;
    const cssText = readFileSync(join(assetsDir, name), "utf8");
    for (const match of cssText.matchAll(cssUrlPattern)) {
      checkRef(rel, match[1]);
    }
  } else if (lower.endsWith(".js")) {
    // fetch() URLs resolve against the page URL (site root), not the
    // script location, so check them relative to the root.
    const jsText = readFileSync(join(assetsDir, name), "utf8");
    for (const match of jsText.matchAll(jsFetchPattern)) {
      checkRef(name, match[1]);
    }
  }
}

for (const f of pending) {
  if (existsSync(join(siteRoot, f))) {
    console.log(`note: ${f} now exists — remove it from pending-assets.txt`);
  }
}

if (failures > 0) {
  console.error(`\n${failures} broken local reference(s)`);
  process.exit(1);
}
console.log(`OK: ${checked} local references checked across ${htmlFiles.length} page(s)`);
