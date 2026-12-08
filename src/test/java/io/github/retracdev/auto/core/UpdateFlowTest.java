package io.github.retracdev.auto.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

import io.github.retracdev.auto.TestJars;
import io.github.retracdev.auto.apply.Applier;
import io.github.retracdev.auto.net.RemoteVersion;
import io.github.retracdev.auto.net.UpdateClient;

/** Full check -> download -> stage -> apply -> reconcile cycle against a local fake worker. */
class UpdateFlowTest {
	@TempDir
	Path tmp;

	private HttpServer server;
	private String base;
	private final Map<String, byte[]> routes = new ConcurrentHashMap<>();
	private final Map<String, String> requested = new ConcurrentHashMap<>();

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			String path = ex.getRequestURI().getPath();
			requested.put(path, String.valueOf(ex.getRequestURI().getQuery()));
			byte[] body = routes.get(path);
			if (body == null) {
				ex.sendResponseHeaders(404, -1);
			} else {
				ex.sendResponseHeaders(200, body.length);
				try (OutputStream out = ex.getResponseBody()) {
					out.write(body);
				}
			}
			ex.close();
		});
		server.start();
		base = "http://127.0.0.1:" + server.getAddress().getPort();
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	private void publish(String slug, String mc, String version, byte[] jar, boolean withHash) throws Exception {
		routes.put("/files/" + slug + "-" + version + ".jar", jar);
		String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar));
		String json = "{\"slug\":\"" + slug + "\",\"version\":\"" + version + "\",\"minecraft\":[\"" + mc + "\"],"
				+ "\"loaders\":[\"fabric\"],\"url\":\"" + base + "/files/" + slug + "-" + version + ".jar\","
				+ "\"fileName\":\"" + slug + "-" + version + ".jar\","
				+ (withHash ? "\"sha256\":\"" + sha + "\"," : "")
				+ "\"size\":" + jar.length + ",\"changelog\":\"Better things\"}";
		routes.put("/" + slug + "/" + mc, json.getBytes(StandardCharsets.UTF_8));
	}

	private UpdateManager manager(Path autoDir, ManagedMod mod, AutoConfig config) {
		UpdateManager m = new UpdateManager(autoDir, config, List.of(mod), "26.3", new UpdateClient("Auto-Test"));
		m.reconcile();
		return m;
	}

	@Test
	void fullCycle() throws Exception {
		Path mods = Files.createDirectories(tmp.resolve("mods"));
		Path autoDir = tmp.resolve(".auto");
		Path oldJar = Files.write(mods.resolve("cool-1.0.0.jar"), TestJars.modJar("cool", "1.0.0"));
		byte[] newJar = TestJars.modJar("cool", "1.1.0");
		publish("cool", "26.3", "1.1.0", newJar, true);

		ManagedMod mod = new ManagedMod("cool", "Cool Mod", "1.0.0", "", base, "cool", oldJar, null);
		UpdateManager m = manager(autoDir, mod, new AutoConfig());
		m.checkAll().get(30, TimeUnit.SECONDS);

		assertEquals(UpdateStatus.READY, m.state("cool").orElseThrow().status(), String.valueOf(m.state("cool").orElseThrow().message()));
		assertEquals("loader=fabric", requested.get("/cool/26.3"));
		assertEquals(1, m.pending().size());
		assertEquals("1.1.0", m.pending().getFirst().toVersion);
		assertEquals(HistoryEntry.Kind.STAGED, m.history().snapshot().getFirst().kind);

		// A second check doesn't download again.
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.READY, m.state("cool").orElseThrow().status());
		assertEquals(1, m.history().snapshot().size());

		// Game exits: plan is written and the applier swaps the jar.
		Path plan = m.writePlan().orElseThrow();
		assertEquals(0, Applier.run(plan, 1000));
		assertFalse(Files.exists(oldJar));
		assertArrayEquals(newJar, Files.readAllBytes(mods.resolve("cool-1.1.0.jar")));

		// Next launch: the mod now reports 1.1.0, the log shows it as applied and nothing is pending.
		ManagedMod updated = new ManagedMod("cool", "Cool Mod", "1.1.0", "", base, "cool", mods.resolve("cool-1.1.0.jar"), null);
		UpdateManager next = manager(autoDir, updated, new AutoConfig());
		assertTrue(next.pending().isEmpty());
		assertEquals(HistoryEntry.Kind.APPLIED, next.history().snapshot().getFirst().kind);
		next.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.UP_TO_DATE, next.state("cool").orElseThrow().status());
	}

	@Test
	void noBuildForThisMinecraftVersion() throws Exception {
		Path jar = Files.write(tmp.resolve("cool.jar"), TestJars.modJar("cool", "1.0.0"));
		publish("cool", "26.2", "2.0.0", TestJars.modJar("cool", "2.0.0"), true);
		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null), new AutoConfig());
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.NO_BUILD, m.state("cool").orElseThrow().status());
		assertTrue(m.pending().isEmpty());
	}

	@Test
	void rejectsUnhashedDownloadsByDefault() throws Exception {
		Path jar = Files.write(tmp.resolve("cool.jar"), TestJars.modJar("cool", "1.0.0"));
		publish("cool", "26.3", "1.1.0", TestJars.modJar("cool", "1.1.0"), false);
		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null), new AutoConfig());
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.FAILED, m.state("cool").orElseThrow().status());
		assertTrue(m.pending().isEmpty());
	}

	@Test
	void rejectsJarForAnotherMod() throws Exception {
		Path jar = Files.write(tmp.resolve("cool.jar"), TestJars.modJar("cool", "1.0.0"));
		publish("cool", "26.3", "1.1.0", TestJars.modJar("not-cool", "1.1.0"), true);
		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null), new AutoConfig());
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.FAILED, m.state("cool").orElseThrow().status());
		assertTrue(m.pending().isEmpty());
	}

	@Test
	void manualDownloadWhenAutoDownloadIsOff() throws Exception {
		Path jar = Files.write(tmp.resolve("cool.jar"), TestJars.modJar("cool", "1.0.0"));
		publish("cool", "26.3", "1.1.0", TestJars.modJar("cool", "1.1.0"), true);
		AutoConfig config = new AutoConfig();
		config.autoDownload = false;
		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null), config);
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.AVAILABLE, m.state("cool").orElseThrow().status());
		m.download("cool").get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.READY, m.state("cool").orElseThrow().status());

		m.cancelPending("cool");
		assertTrue(m.pending().isEmpty());
		assertEquals(UpdateStatus.AVAILABLE, m.state("cool").orElseThrow().status());
	}

	@Test
	void hashMismatchIsRejected() throws Exception {
		byte[] jar = TestJars.modJar("cool", "1.1.0");
		routes.put("/f.jar", jar);
		RemoteVersion v = new RemoteVersion("cool", "1.1.0", List.of(), List.of(), base + "/f.jar", "f.jar",
				"00".repeat(32), null, -1, null, null);
		Path dest = tmp.resolve("out.jar");
		IOException e = assertThrows(IOException.class, () -> new UpdateClient("t").download(v, dest, b -> { }));
		assertTrue(e.getMessage().contains("SHA-256"));
		assertFalse(Files.exists(dest));
		assertFalse(Files.exists(tmp.resolve("out.jar.part")));
	}

	@Test
	void insecureRemoteUrlsAreRefused() {
		assertThrows(IOException.class, () -> UpdateClient.requireSecure(URI.create("http://example.com/x.jar")));
		assertThrows(IOException.class, () -> UpdateClient.requireSecure(URI.create("file:///etc/passwd")));
	}

	@Test
	void notFoundMeansNoBuild() throws Exception {
		Optional<RemoteVersion> v = new UpdateClient("t").fetchLatest(base, "missing", "26.3", "fabric");
		assertTrue(v.isEmpty());
	}

	private static byte[] png(int w, int h) throws IOException {
		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB), "png", out);
		return out.toByteArray();
	}

	@Test
	void downloadsAndCachesModIcon() throws Exception {
		Path jar = Files.write(tmp.resolve("cool.jar"), TestJars.modJar("cool", "1.0.0"));
		publish("cool", "26.3", "1.0.0", TestJars.modJar("cool", "1.0.0"), true);
		byte[] icon = png(64, 64);
		routes.put("/cool/icon.png", icon);
		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null), new AutoConfig());

		m.checkAll().get(30, TimeUnit.SECONDS);
		assertArrayEquals(icon, Files.readAllBytes(m.iconFile("cool").orElseThrow()));

		// Removing icon.png from the server removes the cached copy on the next check.
		routes.remove("/cool/icon.png");
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertTrue(m.iconFile("cool").isEmpty());
	}

	@Test
	void rejectsBadIcons() throws Exception {
		Path jar = Files.write(tmp.resolve("cool.jar"), TestJars.modJar("cool", "1.0.0"));
		publish("cool", "26.3", "1.0.0", TestJars.modJar("cool", "1.0.0"), true);
		routes.put("/cool/icon.png", png(64, 32)); // not square
		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null), new AutoConfig());
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertTrue(m.iconFile("cool").isEmpty());
		assertEquals(UpdateStatus.UP_TO_DATE, m.state("cool").orElseThrow().status(), "a bad icon must not fail the update check");

		assertThrows(IOException.class, () -> UpdateClient.validateIcon(png(512, 512)));
		assertThrows(IOException.class, () -> UpdateClient.validateIcon("not a png at all, just text".getBytes()));
		UpdateClient.validateIcon(png(16, 16));
		UpdateClient.validateIcon(png(256, 256));
	}

	/** A mod with "required": true can't be switched off, cancelled, or skipped by global settings. */
	@Test
	void requiredModsCannotBeTurnedOff() throws Exception {
		Path jar = Files.write(tmp.resolve("cool.jar"), TestJars.modJar("cool", "1.0.0"));
		publish("cool", "26.3", "1.1.0", TestJars.modJar("cool", "1.1.0"), true);
		AutoConfig config = new AutoConfig();
		config.autoDownload = false;
		config.disabledMods.add("cool"); // e.g. turned off before the author made updates required
		ManagedMod mod = new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null, true, "Server protocol changes");
		UpdateManager m = manager(tmp.resolve(".auto"), mod, config);

		assertTrue(m.isEnabled(mod));
		m.setEnabled("cool", false);
		assertTrue(m.isEnabled(mod));

		m.checkRequired().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.READY, m.state("cool").orElseThrow().status(), String.valueOf(m.state("cool").orElseThrow().message()));

		m.cancelPending("cool");
		assertEquals(1, m.pending().size());
		assertTrue(m.writePlan().isPresent());
	}

	/** Static file hosts (e.g. an R2 bucket) store the manifest as <slug>/<mc>.json. */
	@Test
	void fallsBackToJsonFileOnStaticHosts() throws Exception {
		Path mods = Files.createDirectories(tmp.resolve("mods"));
		Path jar = Files.write(mods.resolve("auto-1.0.0.jar"), TestJars.modJar("auto", "1.0.0"));
		publish("auto-mc", "26.3", "1.1.0", TestJars.modJar("auto", "1.1.0"), true);
		routes.put("/auto-mc/26.3.json", routes.remove("/auto-mc/26.3"));

		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("auto", "Auto", "1.0.0", "", base, "auto-mc", jar, null), new AutoConfig());
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.READY, m.state("auto").orElseThrow().status(), String.valueOf(m.state("auto").orElseThrow().message()));
		assertEquals("1.1.0", m.pending().getFirst().toVersion);
	}

	private static String sha256(byte[] b) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
	}

	/** One auto.json lists every build for every Minecraft version; files sit next to it. */
	@Test
	void autoJsonPicksNewestBuildForThisMinecraftVersion() throws Exception {
		Path mods = Files.createDirectories(tmp.resolve("mods"));
		Path jar = Files.write(mods.resolve("cool-1.0.0.jar"), TestJars.modJar("cool", "1.0.0"));
		byte[] v11 = TestJars.modJar("cool", "1.1.0");
		byte[] v12 = TestJars.modJar("cool", "1.2.0");
		routes.put("/cool/cool-1.1.0.jar", v11);
		routes.put("/cool/cool 1.2.0.jar", v12);
		String json = """
				{
				  "name": "Cool",
				  "versions": [
				    { "version": "9.0.0", "minecraft": ["26.3"], "file": "nope.jar", "yanked": true },
				    { "version": "8.0.0", "minecraft": ["26.3"], "file": "nope.jar", "channel": "beta" },
				    { "version": "3.0.0", "minecraft": ["26.4"], "file": "cool-3.0.0.jar", "sha256": "aa" },
				    { "version": "1.1.0", "minecraft": "26.3", "file": "cool-1.1.0.jar", "sha256": "%s" },
				    { "version": "1.2.0", "minecraft": ["26.2", "26.3"], "file": "cool 1.2.0.jar", "sha256": "%s",
				      "changelog": ["Faster", "Smaller"] }
				  ]
				}
				""".formatted(sha256(v11), sha256(v12));
		routes.put("/cool/auto.json", json.getBytes(StandardCharsets.UTF_8));
		// An old-style file is ignored once auto.json exists.
		publish("cool", "26.3", "5.0.0", TestJars.modJar("cool", "5.0.0"), true);

		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null), new AutoConfig());
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.READY, m.state("cool").orElseThrow().status(), String.valueOf(m.state("cool").orElseThrow().message()));
		assertEquals("1.2.0", m.pending().getFirst().toVersion);
		assertEquals("Faster\nSmaller", m.state("cool").orElseThrow().remote().changelog());
		assertEquals(base + "/cool/cool%201.2.0.jar", m.state("cool").orElseThrow().remote().url());
		assertFalse(requested.containsKey("/cool/26.3"));
		assertFalse(requested.containsKey("/cool/26.3.json"));
	}

	@Test
	void autoJsonWithoutThisMinecraftVersionMeansNoBuild() throws Exception {
		Path jar = Files.write(tmp.resolve("cool.jar"), TestJars.modJar("cool", "1.0.0"));
		routes.put("/cool/auto.json", """
				{ "versions": [ { "version": "2.0.0", "minecraft": ["26.4", ">=27"], "file": "cool-2.0.0.jar", "sha256": "aa" } ] }
				""".getBytes(StandardCharsets.UTF_8));
		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null), new AutoConfig());
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.NO_BUILD, m.state("cool").orElseThrow().status());
	}

	@Test
	void autoJsonMistakesAreReportedClearly() throws Exception {
		Path jar = Files.write(tmp.resolve("cool.jar"), TestJars.modJar("cool", "1.0.0"));
		routes.put("/cool/auto.json", """
				{ "versions": [
				  { "version": "1.1.0", "minecraft": ["26.3"], "file": "cool-1.1.0.jar" },
				  { "version": "1.2.0", "minecraft": ["26.3"] }
				] }
				""".getBytes(StandardCharsets.UTF_8));
		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null), new AutoConfig());
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.FAILED, m.state("cool").orElseThrow().status());
		String msg = String.valueOf(m.state("cool").orElseThrow().message());
		assertTrue(msg.contains("versions[1]") && msg.contains("file"), msg);

		routes.put("/cool/auto.json", "{ \"versions\": [ { \"version\": \"1.1.0\", } ".getBytes(StandardCharsets.UTF_8));
		m.checkAll().get(30, TimeUnit.SECONDS);
		msg = String.valueOf(m.state("cool").orElseThrow().message());
		assertTrue(msg.contains("auto.json is not valid JSON"), msg);
	}

	/** Old-style manifests may use a relative "file" too. */
	@Test
	void legacyManifestAcceptsRelativeFile() throws Exception {
		Path jar = Files.write(tmp.resolve("cool.jar"), TestJars.modJar("cool", "1.0.0"));
		byte[] v11 = TestJars.modJar("cool", "1.1.0");
		routes.put("/cool/cool-1.1.0.jar", v11);
		routes.put("/cool/26.3.json", ("{\"version\":\"1.1.0\",\"file\":\"cool-1.1.0.jar\",\"sha256\":\"" + sha256(v11) + "\"}")
				.getBytes(StandardCharsets.UTF_8));
		UpdateManager m = manager(tmp.resolve(".auto"), new ManagedMod("cool", "Cool", "1.0.0", "", base, "cool", jar, null), new AutoConfig());
		m.checkAll().get(30, TimeUnit.SECONDS);
		assertEquals(UpdateStatus.READY, m.state("cool").orElseThrow().status(), String.valueOf(m.state("cool").orElseThrow().message()));
		assertTrue(requested.containsKey("/cool/auto.json"));
	}

	@Test
	void manifestUrlShape() {
		assertEquals("https://w.example.dev/my-mod/26.3?loader=fabric",
				UpdateClient.manifestUri("https://w.example.dev/", "my-mod", "26.3", "fabric").toString());
		assertEquals("https://w.example.dev/my-mod/auto.json", UpdateClient.indexUri("https://w.example.dev/", "my-mod").toString());
	}
}
