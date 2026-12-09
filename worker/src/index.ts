/**
 * Auto update worker.
 *
 *   GET    /                         service info
 *   GET    /:slug                    every published build of a mod
 *   GET    /:slug/auto.json          same, in the auto.json format Auto 1.0.5+ reads first
 *   GET    /:slug/:minecraft         latest build for that Minecraft version (what the mod calls)
 *            ?loader=fabric            loader filter (default fabric)
 *            ?channel=beta             also offer beta builds (release | beta | alpha)
 *   PUT    /:slug                    publish/replace a build           (Authorization: Bearer ADMIN_TOKEN)
 *   DELETE /:slug/versions/:version  remove a build                    (Authorization: Bearer ADMIN_TOKEN)
 *
 * Data lives in the MODS KV namespace under `mod:<slug>`. Without a KV binding the worker serves the
 * bundled src/mods.json read-only, which is handy for a first deploy.
 */
import bundled from "./mods.json";
import { type ModRecord, type VersionEntry, pickLatest, toResponse } from "./versions";

export interface Env {
  MODS?: KVNamespace;
  ADMIN_TOKEN?: string;
}

const SLUG = /^[a-z0-9][a-z0-9._-]{0,63}$/i;
const MC = /^[0-9a-z.\-_+ ]{1,32}$/i;
const MAX_HASH_BYTES = 256 * 1024 * 1024;

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    try {
      return await route(request, env);
    } catch (e) {
      if (e instanceof HttpError) return json({ error: e.message }, e.status);
      console.error(e);
      return json({ error: "internal_error" }, 500);
    }
  },
} satisfies ExportedHandler<Env>;

class HttpError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

async function route(request: Request, env: Env): Promise<Response> {
  const url = new URL(request.url);
  const parts = url.pathname.split("/").filter(Boolean).map(decodeURIComponent);

  if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: cors() });

  if (request.method === "GET" || request.method === "HEAD") {
    if (parts.length === 0) {
      return json({ service: "auto-worker", usage: "GET /:slug/:minecraftVersion?loader=fabric" }, 200, 300);
    }
    const slug = checkSlug(parts[0]!);
    const record = await load(env, slug);
    if (!record) return json({ error: "unknown_mod", slug }, 404, 60);

    if (parts.length === 1) return json(record, 200, 60);

    if (parts.length === 2 && parts[1] === "auto.json") return json(record, 200, 300);

    if (parts.length === 2) {
      const mc = parts[1]!;
      if (!MC.test(mc)) throw new HttpError(400, "invalid_minecraft_version");
      const loader = url.searchParams.get("loader") ?? "fabric";
      const channel = url.searchParams.get("channel") ?? "release";
      const latest = pickLatest(record, mc, loader, channel);
      if (!latest) return json({ error: "no_version", slug, minecraft: mc, loader }, 404, 300);
      return json(toResponse(slug, latest), 200, 300);
    }
    throw new HttpError(404, "not_found");
  }

  if (request.method === "PUT" && parts.length === 1) {
    authorize(request, env);
    const slug = checkSlug(parts[0]!);
    const body = (await request.json().catch(() => null)) as (Partial<VersionEntry> & { name?: string }) | null;
    if (!body) throw new HttpError(400, "invalid_json");
    const entry = await validateEntry(body);
    const record = (await load(env, slug)) ?? { slug, versions: [] };
    if (body.name) record.name = body.name;
    record.versions = record.versions.filter((v) => v.version !== entry.version);
    record.versions.push(entry);
    await save(env, record);
    return json({ ok: true, slug, version: entry });
  }

  if (request.method === "DELETE" && parts.length === 3 && parts[1] === "versions") {
    authorize(request, env);
    const slug = checkSlug(parts[0]!);
    const record = await load(env, slug);
    if (!record) throw new HttpError(404, "unknown_mod");
    const before = record.versions.length;
    record.versions = record.versions.filter((v) => v.version !== parts[2]);
    if (record.versions.length === before) throw new HttpError(404, "unknown_version");
    await save(env, record);
    return json({ ok: true });
  }

  throw new HttpError(405, "method_not_allowed");
}

function checkSlug(slug: string): string {
  if (!SLUG.test(slug)) throw new HttpError(400, "invalid_slug");
  return slug.toLowerCase();
}

async function load(env: Env, slug: string): Promise<ModRecord | null> {
  if (env.MODS) {
    return (await env.MODS.get<ModRecord>(`mod:${slug}`, "json")) ?? null;
  }
  const mods = (bundled as { mods: ModRecord[] }).mods;
  return mods.find((m) => m.slug.toLowerCase() === slug) ?? null;
}

async function save(env: Env, record: ModRecord): Promise<void> {
  if (!env.MODS) throw new HttpError(501, "no_kv_binding: bind a KV namespace as MODS to publish");
  await env.MODS.put(`mod:${record.slug}`, JSON.stringify(record));
}

function authorize(request: Request, env: Env): void {
  const token = env.ADMIN_TOKEN;
  if (!token) throw new HttpError(403, "publishing_disabled: set the ADMIN_TOKEN secret");
  const header = request.headers.get("Authorization") ?? "";
  const given = header.startsWith("Bearer ") ? header.slice(7) : "";
  if (!timingSafeEqual(given, token)) throw new HttpError(401, "unauthorized");
}

function timingSafeEqual(a: string, b: string): boolean {
  const ea = new TextEncoder().encode(a);
  const eb = new TextEncoder().encode(b);
  let diff = ea.length ^ eb.length;
  for (let i = 0; i < Math.max(ea.length, eb.length); i++) diff |= (ea[i] ?? 0) ^ (eb[i] ?? 0);
  return diff === 0;
}

async function validateEntry(body: Partial<VersionEntry>): Promise<VersionEntry> {
  if (typeof body.version !== "string" || !body.version.trim()) throw new HttpError(400, "missing_version");
  if (typeof body.url !== "string" || !body.url.startsWith("https://")) throw new HttpError(400, "url_must_be_https");
  const minecraft = Array.isArray(body.minecraft) ? body.minecraft.map(String) : [];
  if (minecraft.length === 0) throw new HttpError(400, "missing_minecraft");

  const entry: VersionEntry = {
    version: body.version.trim(),
    minecraft,
    loaders: Array.isArray(body.loaders) ? body.loaders.map(String) : ["fabric"],
    url: body.url,
    fileName: body.fileName ?? decodeURIComponent(new URL(body.url).pathname.split("/").pop() ?? "") ?? undefined,
    sha256: body.sha256?.toLowerCase(),
    sha512: body.sha512?.toLowerCase(),
    size: body.size,
    changelog: body.changelog,
    publishedAt: body.publishedAt ?? new Date().toISOString(),
    channel: body.channel ?? "release",
    yanked: body.yanked ?? false,
  };

  // The mod refuses unverifiable downloads by default, so compute the hash if the publisher didn't.
  if (!entry.sha256 && !entry.sha512) {
    const res = await fetch(entry.url);
    if (!res.ok) throw new HttpError(400, `could_not_fetch_url: HTTP ${res.status}`);
    const buf = await res.arrayBuffer();
    if (buf.byteLength > MAX_HASH_BYTES) throw new HttpError(400, "file_too_large");
    entry.sha256 = toHex(await crypto.subtle.digest("SHA-256", buf));
    entry.size = buf.byteLength;
  }
  return entry;
}

function toHex(buf: ArrayBuffer): string {
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function cors(): HeadersInit {
  return {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, HEAD, PUT, DELETE, OPTIONS",
    "Access-Control-Allow-Headers": "Authorization, Content-Type",
  };
}

function json(data: unknown, status = 200, maxAge = 0): Response {
  return new Response(JSON.stringify(data, null, 2), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": maxAge > 0 ? `public, max-age=${maxAge}` : "no-store",
      ...cors(),
    },
  });
}
