#!/usr/bin/env bun
/**
 * Keeps an auto.json up to date, so you never have to work out a SHA-256 by hand.
 *
 *   bun tools/auto-json.ts add <mod.jar> --mc 26.3 [--mc 26.4 ...] [--changelog "What changed"]
 *                              [--json path/to/auto.json] [--legacy https://host/folder/]
 *   bun tools/auto-json.ts check [path/to/auto.json]
 *
 * add    Reads the version from the jar's fabric.mod.json, hashes it and puts it at the top of
 *        auto.json (replacing an entry with the same version and Minecraft versions). The same
 *        version can be listed once per Minecraft version, e.g. auto-1.0.6-26.2.jar for 26.2. The jar is referenced by file name,
 *        so upload it next to auto.json. Without --mc, the Minecraft versions of the previous newest
 *        entry are reused. --legacy <folder URL> also writes <mc>.json files for Auto 1.0.4 and
 *        older, which need the full download URL.
 * check  Validates auto.json (and the hashes of any jars sitting next to it).
 *
 * Default --json: ./auto.json
 */
import { createHash } from "node:crypto";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { basename, dirname, join, resolve } from "node:path";

interface Entry {
  version: string;
  minecraft: string | string[];
  file?: string;
  url?: string;
  sha256?: string;
  size?: number;
  changelog?: string | string[];
  [k: string]: unknown;
}
interface AutoJson {
  name?: string;
  versions: Entry[];
  [k: string]: unknown;
}

const args = process.argv.slice(2);
const cmd = args.shift();

function flag(name: string): string | undefined {
  const i = args.indexOf(name);
  if (i < 0) return undefined;
  const v = args[i + 1];
  if (v === undefined || v.startsWith("--")) fail(`${name} needs a value`);
  args.splice(i, 2);
  return v;
}
function flags(name: string): string[] {
  const out: string[] = [];
  for (let v = flag(name); v !== undefined; v = flag(name)) out.push(...v.split(",").map((s) => s.trim()).filter(Boolean));
  return out;
}
function mcList(v: Entry): string[] {
  return Array.isArray(v.minecraft) ? v.minecraft : v.minecraft ? [v.minecraft] : [];
}
/** Same version for at least one shared Minecraft version: the two entries would conflict. */
function clashes(a: Entry, b: Entry): boolean {
  return a.version === b.version && mcList(a).some((m) => mcList(b).includes(m));
}
function fail(msg: string): never {
  console.error(`error: ${msg}`);
  process.exit(1);
}

/** Minimal zip reader: finds one entry and inflates it. Enough for fabric.mod.json. */
function readZipEntry(zip: Uint8Array, name: string): Uint8Array | null {
  const dv = new DataView(zip.buffer, zip.byteOffset, zip.byteLength);
  let eocd = -1;
  for (let i = zip.length - 22; i >= Math.max(0, zip.length - 22 - 65535); i--) {
    if (dv.getUint32(i, true) === 0x06054b50) {
      eocd = i;
      break;
    }
  }
  if (eocd < 0) fail("not a jar/zip file");
  const count = dv.getUint16(eocd + 10, true);
  let p = dv.getUint32(eocd + 16, true);
  const dec = new TextDecoder();
  for (let n = 0; n < count; n++) {
    if (dv.getUint32(p, true) !== 0x02014b50) fail("corrupt zip central directory");
    const method = dv.getUint16(p + 10, true);
    const csize = dv.getUint32(p + 20, true);
    const nlen = dv.getUint16(p + 28, true);
    const elen = dv.getUint16(p + 30, true);
    const clen = dv.getUint16(p + 32, true);
    const local = dv.getUint32(p + 42, true);
    const entry = dec.decode(zip.subarray(p + 46, p + 46 + nlen));
    if (entry === name) {
      const start = local + 30 + dv.getUint16(local + 26, true) + dv.getUint16(local + 28, true);
      const data = zip.subarray(start, start + csize);
      if (method === 0) return data;
      if (method === 8) return Bun.inflateSync(data);
      fail(`unsupported compression in ${name}`);
    }
    p += 46 + nlen + elen + clen;
  }
  return null;
}

function load(path: string): AutoJson {
  if (!existsSync(path)) return { versions: [] };
  let data: AutoJson;
  try {
    data = JSON.parse(readFileSync(path, "utf8"));
  } catch (e) {
    fail(`${path} is not valid JSON: ${(e as Error).message}`);
  }
  if (!Array.isArray(data.versions)) fail(`${path} needs a "versions" list`);
  return data;
}

/** Pretty JSON, but short lists stay on one line: "minecraft": ["26.3", "26.4"]. */
function format(data: unknown): string {
  return (
    JSON.stringify(data, null, 2).replace(/\[\n\s+("(?:[^"\\]|\\.)*"(?:,\n\s+"(?:[^"\\]|\\.)*")*)\n\s+\]/g, (m, items: string) => {
      const line = `[${items.split(/,\n\s+/).join(", ")}]`;
      return line.length <= 60 ? line : m;
    }) + "\n"
  );
}

function check(path: string): number {
  const data = load(path);
  let problems = 0;
  const seen: Entry[] = [];
  data.versions.forEach((v, i) => {
    const at = `versions[${i}]${v?.version ? ` (${v.version})` : ""}`;
    const bad = (msg: string) => {
      console.error(`  ${at}: ${msg}`);
      problems++;
    };
    if (!v || typeof v !== "object") return bad("is not an object");
    if (!v.version) bad('is missing "version"');
    if (seen.some((o) => clashes(o, v))) bad("is listed twice for the same Minecraft version");
    seen.push(v);
    const mc = mcList(v);
    if (mc.length === 0) bad('is missing "minecraft"');
    const file = v.url ?? v.file;
    if (!file) return bad('is missing "file"');
    if (file.includes("://") && !file.startsWith("https://")) bad("download URL must be https://");
    if (!v.sha256 && !v.sha512) bad('has no "sha256" (Auto refuses unverified downloads)');
    if (!file.includes("://")) {
      const local = join(dirname(path), file);
      if (existsSync(local)) {
        const bytes = readFileSync(local);
        if (v.sha256 && createHash("sha256").update(bytes).digest("hex") !== v.sha256.toLowerCase()) bad(`sha256 does not match ${file}`);
        if (v.size !== undefined && v.size !== bytes.length) bad(`size does not match ${file}`);
      }
    }
  });
  console.log(problems === 0 ? `${path}: OK (${data.versions.length} versions)` : `${path}: ${problems} problem(s)`);
  return problems;
}

if (cmd === "add") {
  const jsonPath = resolve(flag("--json") ?? "auto.json");
  let mc = flags("--mc");
  const changelog = flag("--changelog");
  const legacy = flag("--legacy");
  const jarPath = args.shift();
  if (!jarPath || !existsSync(jarPath)) fail("usage: bun tools/auto-json.ts add <mod.jar> --mc 26.3 [--changelog ...]");

  const jar = new Uint8Array(readFileSync(jarPath));
  const modJson = readZipEntry(jar, "fabric.mod.json");
  if (!modJson) fail(`${jarPath} has no fabric.mod.json`);
  const meta = JSON.parse(new TextDecoder().decode(modJson)) as { id?: string; name?: string; version?: string };
  if (!meta.version || meta.version.includes("${")) fail("could not read the version from fabric.mod.json");

  const data = load(jsonPath);
  if (mc.length === 0) {
    const prev = data.versions[0]?.minecraft;
    mc = Array.isArray(prev) ? prev : prev ? [prev] : [];
    if (mc.length === 0) fail("pass --mc <minecraft version> (e.g. --mc 26.3)");
  }
  const entry: Entry = {
    version: meta.version,
    minecraft: mc,
    file: basename(jarPath),
    sha256: createHash("sha256").update(jar).digest("hex"),
    size: jar.length,
    ...(changelog ? { changelog } : {}),
  };
  const old = data.versions.find((v) => clashes(v, entry));
  if (old && !changelog && old.changelog) entry.changelog = old.changelog;
  const ordered: AutoJson = { name: data.name ?? meta.name ?? meta.id, ...data, versions: [entry, ...data.versions.filter((v) => !clashes(v, entry))] };
  writeFileSync(jsonPath, format(ordered));
  console.log(`${old ? "Updated" : "Added"} ${meta.name ?? meta.id} ${entry.version} for Minecraft ${mc.join(", ")} in ${jsonPath}`);

  if (legacy) {
    for (const v of mc) {
      if (!/^[0-9][0-9a-z.\-_+]*$/i.test(v)) {
        console.log(`  (no ${v}.json: only exact Minecraft versions get a legacy file)`);
        continue;
      }
      const p = join(dirname(jsonPath), `${v}.json`);
      const url = legacy.replace(/\/?$/, "/") + encodeURIComponent(entry.file!);
      if (!url.startsWith("https://")) fail("--legacy needs the https:// URL of the folder auto.json is in");
      const { file: _file, ...rest } = entry;
      writeFileSync(p, format({ slug: meta.id, ...rest, minecraft: [v], loaders: ["fabric"], url, fileName: entry.file }));
      console.log(`  wrote ${p} (for Auto 1.0.4 and older)`);
    }
  }
  process.exit(check(jsonPath) === 0 ? 0 : 1);
} else if (cmd === "check") {
  process.exit(check(resolve(args.shift() ?? "auto.json")) === 0 ? 0 : 1);
} else {
  console.log(readFileSync(import.meta.path, "utf8").split("*/")[0]!.replace(/^#!.*\n\/\*\*?\n?/, "").replace(/^ \* ?/gm, ""));
  process.exit(cmd ? 1 : 0);
}
