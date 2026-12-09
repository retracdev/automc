/**
 * Publish a build to your Auto worker.
 *
 *   AUTO_WORKER=https://auto-updates.<you>.workers.dev AUTO_TOKEN=... \
 *     bun run scripts/publish.ts --slug my-mod --version 1.2.0 --mc 26.3 \
 *       --url https://github.com/me/my-mod/releases/download/v1.2.0/my-mod-1.2.0.jar \
 *       [--file build/libs/my-mod-1.2.0.jar] [--changelog "Fixed things"] [--channel beta]
 *
 * With --file the SHA-256 and size are computed locally; otherwise the worker downloads the URL once
 * to compute them.
 */
import { parseArgs } from "node:util";

const { values } = parseArgs({
  options: {
    slug: { type: "string" },
    version: { type: "string" },
    mc: { type: "string", multiple: true },
    url: { type: "string" },
    file: { type: "string" },
    changelog: { type: "string" },
    channel: { type: "string" },
    loader: { type: "string", multiple: true },
  },
});

const worker = process.env.AUTO_WORKER;
const token = process.env.AUTO_TOKEN;
if (!worker || !token || !values.slug || !values.version || !values.mc?.length || !values.url) {
  console.error("Missing AUTO_WORKER / AUTO_TOKEN env or --slug --version --mc --url");
  process.exit(1);
}

const body: Record<string, unknown> = {
  version: values.version,
  minecraft: values.mc,
  loaders: values.loader?.length ? values.loader : ["fabric"],
  url: values.url,
  changelog: values.changelog,
  channel: values.channel ?? "release",
};

if (values.file) {
  const bytes = new Uint8Array(await Bun.file(values.file).arrayBuffer());
  body.sha256 = new Bun.CryptoHasher("sha256").update(bytes).digest("hex");
  body.size = bytes.byteLength;
}

const res = await fetch(`${worker.replace(/\/$/, "")}/${encodeURIComponent(values.slug!)}`, {
  method: "PUT",
  headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
  body: JSON.stringify(body),
});
console.log(res.status, await res.text());
process.exit(res.ok ? 0 : 1);
