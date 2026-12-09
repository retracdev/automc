/** A published build of a mod. */
export interface VersionEntry {
  version: string;
  /** Minecraft versions this build runs on: exact ("26.3"), wildcard ("26.x"), ">=26.3" or "*". */
  minecraft: string[];
  /** Mod loaders, e.g. ["fabric"]. Empty or missing means any. */
  loaders?: string[];
  url: string;
  fileName?: string;
  sha256?: string;
  sha512?: string;
  size?: number;
  changelog?: string;
  publishedAt?: string;
  /** "release" (default), "beta" or "alpha". */
  channel?: "release" | "beta" | "alpha";
  /** Yanked builds are never offered. */
  yanked?: boolean;
}

export interface ModRecord {
  slug: string;
  name?: string;
  versions: VersionEntry[];
}

/** The JSON shape the Auto mod expects from GET /:slug/:minecraftVersion. */
export interface LatestResponse {
  slug: string;
  version: string;
  minecraft: string[];
  loaders: string[];
  url: string;
  fileName: string | null;
  sha256: string | null;
  sha512: string | null;
  size: number | null;
  changelog: string | null;
  publishedAt: string | null;
  channel: string;
}

type Part = number | string;

function parse(v: string): { core: Part[]; pre: Part[] } {
  const clean = v.trim().replace(/^v/i, "").split("+")[0]!;
  const dash = clean.indexOf("-");
  const coreStr = dash >= 0 ? clean.slice(0, dash) : clean;
  const preStr = dash >= 0 ? clean.slice(dash + 1) : "";
  const toParts = (s: string): Part[] =>
    s.length === 0 ? [] : s.split(/[.]/).map((p) => (/^\d+$/.test(p) ? Number(p) : p));
  return { core: toParts(coreStr), pre: toParts(preStr) };
}

function comparePart(a: Part | undefined, b: Part | undefined): number {
  if (a === undefined && b === undefined) return 0;
  if (a === undefined) return -1;
  if (b === undefined) return 1;
  if (typeof a === "number" && typeof b === "number") return a - b;
  if (typeof a === "number") return -1; // numeric identifiers sort before alphanumeric ones
  if (typeof b === "number") return 1;
  return a < b ? -1 : a > b ? 1 : 0;
}

/** Semver-style comparison; build metadata (+...) is ignored, pre-releases sort before releases. */
export function compareVersions(a: string, b: string): number {
  const pa = parse(a);
  const pb = parse(b);
  const len = Math.max(pa.core.length, pb.core.length);
  for (let i = 0; i < len; i++) {
    const c = comparePart(pa.core[i] ?? 0, pb.core[i] ?? 0);
    if (c !== 0) return Math.sign(c);
  }
  if (pa.pre.length === 0 && pb.pre.length === 0) return 0;
  if (pa.pre.length === 0) return 1;
  if (pb.pre.length === 0) return -1;
  const plen = Math.max(pa.pre.length, pb.pre.length);
  for (let i = 0; i < plen; i++) {
    const c = comparePart(pa.pre[i], pb.pre[i]);
    if (c !== 0) return Math.sign(c);
  }
  return 0;
}

/** True if a build declared for `pattern` runs on Minecraft `mc`. */
export function minecraftMatches(pattern: string, mc: string): boolean {
  const p = pattern.trim();
  if (p === "*" || p === mc) return true;
  if (p.endsWith(".x")) {
    const prefix = p.slice(0, -1); // "26.x" -> "26."
    return mc.startsWith(prefix) || mc === p.slice(0, -2);
  }
  const m = /^(>=|<=|>|<)\s*(.+)$/.exec(p);
  if (m) {
    const c = compareVersions(mc, m[2]!);
    switch (m[1]) {
      case ">=": return c >= 0;
      case "<=": return c <= 0;
      case ">": return c > 0;
      case "<": return c < 0;
    }
  }
  return false;
}

const CHANNEL_RANK: Record<string, number> = { release: 0, beta: 1, alpha: 2 };

/**
 * Picks the newest non-yanked build that supports `mc` and `loader`, on `channel` or a more stable one.
 */
export function pickLatest(
  record: ModRecord,
  mc: string,
  loader: string,
  channel: string = "release",
): VersionEntry | undefined {
  const maxRank = CHANNEL_RANK[channel] ?? 0;
  return record.versions
    .filter((v) => !v.yanked)
    .filter((v) => (CHANNEL_RANK[v.channel ?? "release"] ?? 0) <= maxRank)
    .filter((v) => (v.minecraft ?? []).some((p) => minecraftMatches(p, mc)))
    .filter((v) => !v.loaders || v.loaders.length === 0 || v.loaders.some((l) => l.toLowerCase() === loader.toLowerCase()))
    .sort((a, b) => {
      const c = compareVersions(b.version, a.version);
      return c !== 0 ? c : (b.publishedAt ?? "").localeCompare(a.publishedAt ?? "");
    })[0];
}

export function toResponse(slug: string, v: VersionEntry): LatestResponse {
  return {
    slug,
    version: v.version,
    minecraft: v.minecraft,
    loaders: v.loaders ?? [],
    url: v.url,
    fileName: v.fileName ?? null,
    sha256: v.sha256 ?? null,
    sha512: v.sha512 ?? null,
    size: v.size ?? null,
    changelog: v.changelog ?? null,
    publishedAt: v.publishedAt ?? null,
    channel: v.channel ?? "release",
  };
}
