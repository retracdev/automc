import { describe, expect, test } from "bun:test";
import worker, { type Env } from "../src/index";
import { compareVersions, minecraftMatches, pickLatest, type ModRecord } from "../src/versions";

class MemoryKV {
  store = new Map<string, string>();
  async get(key: string, type?: string) {
    const v = this.store.get(key);
    if (v === undefined) return null;
    return type === "json" ? JSON.parse(v) : v;
  }
  async put(key: string, value: string) {
    this.store.set(key, value);
  }
}

const record: ModRecord = {
  slug: "cool",
  versions: [
    { version: "1.0.0", minecraft: ["26.2", "26.3"], loaders: ["fabric"], url: "https://x/1.jar", sha256: "aa" },
    { version: "1.1.0", minecraft: ["26.3"], loaders: ["fabric"], url: "https://x/2.jar", sha256: "bb" },
    { version: "1.2.0-beta.1", minecraft: ["26.3"], loaders: ["fabric"], url: "https://x/3.jar", channel: "beta" },
    { version: "1.3.0", minecraft: ["26.3"], loaders: ["fabric"], url: "https://x/4.jar", yanked: true },
    { version: "9.0.0", minecraft: ["26.3"], loaders: ["neoforge"], url: "https://x/5.jar" },
  ],
};

function env(): Env & { MODS: MemoryKV } {
  const kv = new MemoryKV();
  kv.store.set("mod:cool", JSON.stringify(record));
  return { MODS: kv as unknown as KVNamespace & MemoryKV, ADMIN_TOKEN: "secret" } as Env & { MODS: MemoryKV };
}

const call = (e: Env, path: string, init?: RequestInit) => worker.fetch(new Request(`https://w.test${path}`, init), e);

describe("versions", () => {
  test("compare", () => {
    expect(compareVersions("1.10.0", "1.9.0")).toBe(1);
    expect(compareVersions("1.0.0", "1.0.0-beta.2")).toBe(1);
    expect(compareVersions("1.0.0-beta.10", "1.0.0-beta.2")).toBe(1);
    expect(compareVersions("1.0.0+26.3", "1.0.0+26.2")).toBe(0);
    expect(compareVersions("v2.0", "2.0.0")).toBe(0);
  });

  test("minecraft patterns", () => {
    expect(minecraftMatches("26.3", "26.3")).toBe(true);
    expect(minecraftMatches("26.x", "26.3")).toBe(true);
    expect(minecraftMatches("26.x", "27.1")).toBe(false);
    expect(minecraftMatches(">=26.2", "26.3")).toBe(true);
    expect(minecraftMatches("<26.3", "26.3")).toBe(false);
    expect(minecraftMatches("*", "26.3")).toBe(true);
  });

  test("picks per minecraft version, loader and channel", () => {
    expect(pickLatest(record, "26.3", "fabric")?.version).toBe("1.1.0");
    expect(pickLatest(record, "26.2", "fabric")?.version).toBe("1.0.0");
    expect(pickLatest(record, "26.3", "fabric", "beta")?.version).toBe("1.2.0-beta.1");
    expect(pickLatest(record, "26.1", "fabric")).toBeUndefined();
    expect(pickLatest(record, "26.3", "neoforge")?.version).toBe("9.0.0");
  });
});

describe("worker", () => {
  test("GET /:slug/:mc returns the mod's expected shape", async () => {
    const res = await call(env(), "/cool/26.3?loader=fabric");
    expect(res.status).toBe(200);
    const body = (await res.json()) as Record<string, unknown>;
    expect(body.version).toBe("1.1.0");
    expect(body.url).toBe("https://x/2.jar");
    expect(body.sha256).toBe("bb");
    expect(body.minecraft).toEqual(["26.3"]);
  });

  test("26.2 gets an older build than 26.3", async () => {
    const body = (await (await call(env(), "/cool/26.2")).json()) as Record<string, unknown>;
    expect(body.version).toBe("1.0.0");
  });

  test("404 when nothing matches", async () => {
    expect((await call(env(), "/cool/25.0")).status).toBe(404);
    expect((await call(env(), "/nope/26.3")).status).toBe(404);
  });

  test("rejects bad slugs", async () => {
    expect((await call(env(), "/..%2F..%2Fetc/26.3")).status).toBe(400);
  });

  test("publishing requires the token", async () => {
    const e = env();
    const body = JSON.stringify({ version: "2.0.0", minecraft: ["26.3"], url: "https://x/6.jar", sha256: "cc" });
    expect((await call(e, "/cool", { method: "PUT", body })).status).toBe(401);
    const ok = await call(e, "/cool", { method: "PUT", body, headers: { Authorization: "Bearer secret" } });
    expect(ok.status).toBe(200);
    const latest = (await (await call(e, "/cool/26.3")).json()) as Record<string, unknown>;
    expect(latest.version).toBe("2.0.0");
    expect(latest.fileName).toBe("6.jar");
  });

  test("publishing rejects http URLs", async () => {
    const body = JSON.stringify({ version: "2.0.0", minecraft: ["26.3"], url: "http://x/6.jar", sha256: "cc" });
    const res = await call(env(), "/cool", { method: "PUT", body, headers: { Authorization: "Bearer secret" } });
    expect(res.status).toBe(400);
  });

  test("delete a build", async () => {
    const e = env();
    const res = await call(e, "/cool/versions/1.1.0", { method: "DELETE", headers: { Authorization: "Bearer secret" } });
    expect(res.status).toBe(200);
    const latest = (await (await call(e, "/cool/26.3")).json()) as Record<string, unknown>;
    expect(latest.version).toBe("1.0.0");
  });

  test("falls back to bundled mods.json without KV", async () => {
    const res = await call({}, "/auto-mc/26.3");
    expect(res.status).toBe(200);
    expect(((await res.json()) as Record<string, unknown>).version).toBe("1.0.5");
  });

  test("GET /:slug/auto.json lists every build", async () => {
    const res = await call(env(), "/cool/auto.json");
    expect(res.status).toBe(200);
    const body = (await res.json()) as { versions: { version: string }[] };
    expect(body.versions.map((v) => v.version)).toContain("1.1.0");
    expect(body.versions.length).toBe(record.versions.length);
  });
});
