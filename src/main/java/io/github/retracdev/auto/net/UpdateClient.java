package io.github.retracdev.auto.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.function.LongConsumer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Talks to update endpoints and downloads jars. Thread-safe. */
public final class UpdateClient {
	/** Hard cap on download size so a misconfigured endpoint can't fill the disk. */
	public static final long MAX_DOWNLOAD_BYTES = 256L * 1024 * 1024;

	private final HttpClient http;
	private final String userAgent;

	public UpdateClient(String userAgent) {
		this.userAgent = userAgent;
		this.http = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(10))
				// NORMAL never follows an https -> http downgrade.
				.followRedirects(HttpClient.Redirect.NORMAL)
				.build();
	}

	/** Builds {@code <endpoint>/<slug>/<minecraftVersion>}. */
	public static URI manifestUri(String endpoint, String slug, String minecraftVersion, String loader) {
		return manifestUri(endpoint, slug, minecraftVersion, loader, "");
	}

	/** Builds {@code <endpoint>/<slug>/<minecraftVersion><suffix>}. */
	public static URI manifestUri(String endpoint, String slug, String minecraftVersion, String loader, String suffix) {
		String base = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
		return URI.create(base + "/" + encode(slug) + "/" + encode(minecraftVersion) + suffix + "?loader=" + encode(loader));
	}

	/** Builds {@code <endpoint>/<slug>/auto.json}. */
	public static URI indexUri(String endpoint, String slug) {
		String base = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
		return URI.create(base + "/" + encode(slug) + "/" + VersionIndex.FILE_NAME);
	}

	/**
	 * Returns the newest build the endpoint offers for this Minecraft version, or empty if it has
	 * none.
	 *
	 * <ol>
	 *   <li>{@code <endpoint>/<slug>/auto.json}: one file listing every build (see {@link VersionIndex}).</li>
	 *   <li>Only if that file doesn't exist (HTTP 404): the older one-file-per-Minecraft-version layout,
	 *       {@code <endpoint>/<slug>/<mc>} (dynamic worker) and then {@code <endpoint>/<slug>/<mc>.json}.</li>
	 * </ol>
	 */
	public Optional<RemoteVersion> fetchLatest(String endpoint, String slug, String minecraftVersion, String loader)
			throws IOException, InterruptedException {
		URI index = indexUri(endpoint, slug);
		Optional<JsonObject> all = fetchJson(index);
		if (all.isPresent()) {
			try {
				return VersionIndex.pickLatest(all.get(), index, slug, minecraftVersion, loader);
			} catch (RuntimeException e) {
				throw new IOException(e.getMessage(), e);
			}
		}
		Optional<RemoteVersion> found = fetchManifest(manifestUri(endpoint, slug, minecraftVersion, loader, ""), slug);
		if (found.isPresent()) {
			return found;
		}
		return fetchManifest(manifestUri(endpoint, slug, minecraftVersion, loader, ".json"), slug);
	}

	/** Icon rules: a square PNG, {@value #ICON_MIN}–{@value #ICON_MAX} px (64x64 recommended), at most 256 KiB. */
	public static final int ICON_MIN = 16;
	public static final int ICON_MAX = 256;
	public static final int ICON_MAX_BYTES = 256 * 1024;

	/**
	 * Fetches {@code <endpoint>/<slug>/icon.png}. Returns empty if there is none (HTTP 404).
	 * Throws if the file exists but breaks the icon rules.
	 */
	public Optional<byte[]> fetchIcon(String endpoint, String slug) throws IOException, InterruptedException {
		String base = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
		URI uri = URI.create(base + "/" + encode(slug) + "/icon.png");
		requireSecure(uri);
		HttpRequest req = HttpRequest.newBuilder(uri)
				.timeout(Duration.ofSeconds(20))
				.header("User-Agent", userAgent)
				.header("Accept", "image/png")
				.GET()
				.build();
		HttpResponse<InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
		try (InputStream in = res.body()) {
			if (res.statusCode() == 404) {
				return Optional.empty();
			}
			if (res.statusCode() / 100 != 2) {
				throw new IOException("icon: HTTP " + res.statusCode());
			}
			byte[] bytes = in.readNBytes(ICON_MAX_BYTES + 1);
			if (bytes.length > ICON_MAX_BYTES) {
				throw new IOException("icon.png is larger than " + (ICON_MAX_BYTES / 1024) + " KiB");
			}
			validateIcon(bytes);
			return Optional.of(bytes);
		}
	}

	/** Checks the PNG signature and that the image is square and within the allowed size. */
	public static void validateIcon(byte[] png) throws IOException {
		byte[] sig = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
		if (png.length < 24) {
			throw new IOException("icon.png is not a PNG");
		}
		for (int i = 0; i < sig.length; i++) {
			if (png[i] != sig[i]) {
				throw new IOException("icon.png is not a PNG");
			}
		}
		// The first chunk is always IHDR: width and height are big-endian ints at offsets 16 and 20.
		int w = ((png[16] & 0xFF) << 24) | ((png[17] & 0xFF) << 16) | ((png[18] & 0xFF) << 8) | (png[19] & 0xFF);
		int h = ((png[20] & 0xFF) << 24) | ((png[21] & 0xFF) << 16) | ((png[22] & 0xFF) << 8) | (png[23] & 0xFF);
		if (w != h || w < ICON_MIN || w > ICON_MAX) {
			throw new IOException("icon.png must be square and " + ICON_MIN + "-" + ICON_MAX + " px (is " + w + "x" + h + ")");
		}
	}

	private Optional<RemoteVersion> fetchManifest(URI uri, String slug) throws IOException, InterruptedException {
		Optional<JsonObject> json = fetchJson(uri);
		if (json.isEmpty()) {
			return Optional.empty();
		}
		try {
			return Optional.of(RemoteVersion.fromJson(json.get(), uri, slug));
		} catch (RuntimeException e) {
			throw new IOException("manifest " + e.getMessage(), e);
		}
	}

	/** GETs a JSON object. Empty on HTTP 404. */
	private Optional<JsonObject> fetchJson(URI uri) throws IOException, InterruptedException {
		requireSecure(uri);
		HttpRequest req = HttpRequest.newBuilder(uri)
				.timeout(Duration.ofSeconds(20))
				.header("User-Agent", userAgent)
				.header("Accept", "application/json")
				.GET()
				.build();
		HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (res.statusCode() == 404) {
			return Optional.empty();
		}
		if (res.statusCode() / 100 != 2) {
			throw new IOException("HTTP " + res.statusCode() + " from " + uri.getHost());
		}
		String name = uri.getPath().substring(uri.getPath().lastIndexOf('/') + 1);
		JsonElement json;
		try {
			json = JsonParser.parseString(res.body());
		} catch (RuntimeException e) {
			throw new IOException(name + " is not valid JSON: " + rootMessage(e), e);
		}
		if (!json.isJsonObject()) {
			throw new IOException(name + " must be a JSON object ({ ... })");
		}
		return Optional.of(json.getAsJsonObject());
	}

	private static String rootMessage(Throwable t) {
		while (t.getCause() != null) {
			t = t.getCause();
		}
		return String.valueOf(t.getMessage());
	}

	/**
	 * Downloads {@code version.url()} to {@code dest}, verifying size and hashes. The file is
	 * written to a temporary sibling first and only moved to {@code dest} once verified.
	 */
	public void download(RemoteVersion version, Path dest, LongConsumer progress) throws IOException, InterruptedException {
		URI uri = URI.create(version.url());
		requireSecure(uri);
		HttpRequest req = HttpRequest.newBuilder(uri)
				.timeout(Duration.ofMinutes(5))
				.header("User-Agent", userAgent)
				.GET()
				.build();
		HttpResponse<InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
		if (res.statusCode() / 100 != 2) {
			res.body().close();
			throw new IOException("download failed: HTTP " + res.statusCode());
		}
		requireSecure(res.uri());

		Files.createDirectories(dest.toAbsolutePath().getParent());
		Path part = dest.resolveSibling(dest.getFileName() + ".part");
		MessageDigest sha256 = digest("SHA-256");
		MessageDigest sha512 = digest("SHA-512");
		long total = 0;
		try (InputStream in = res.body(); OutputStream out = Files.newOutputStream(part)) {
			byte[] buf = new byte[64 * 1024];
			int n;
			while ((n = in.read(buf)) > 0) {
				total += n;
				if (total > MAX_DOWNLOAD_BYTES) {
					throw new IOException("download exceeds " + (MAX_DOWNLOAD_BYTES >> 20) + " MiB");
				}
				sha256.update(buf, 0, n);
				sha512.update(buf, 0, n);
				out.write(buf, 0, n);
				progress.accept(total);
				if (Thread.interrupted()) {
					throw new InterruptedException();
				}
			}
		} catch (IOException | InterruptedException | RuntimeException e) {
			Files.deleteIfExists(part);
			throw e;
		}

		try {
			if (version.size() > 0 && version.size() != total) {
				throw new IOException("size mismatch: expected " + version.size() + " bytes, got " + total);
			}
			checkHash("SHA-256", version.sha256(), sha256);
			checkHash("SHA-512", version.sha512(), sha512);
		} catch (IOException e) {
			Files.deleteIfExists(part);
			throw e;
		}
		Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING);
	}

	private static void checkHash(String name, String expected, MessageDigest digest) throws IOException {
		if (expected == null || expected.isBlank()) {
			return;
		}
		String actual = HexFormat.of().formatHex(digest.digest());
		if (!actual.equalsIgnoreCase(expected.trim())) {
			throw new IOException(name + " mismatch: the downloaded file does not match the published hash");
		}
	}

	/** Only HTTPS is allowed, except plain HTTP to the local machine (for testing a local worker). */
	public static void requireSecure(URI uri) throws IOException {
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		if (scheme.equals("https")) {
			return;
		}
		String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
		if (scheme.equals("http") && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"))) {
			return;
		}
		throw new IOException("refusing insecure URL (HTTPS required): " + uri);
	}

	private static MessageDigest digest(String alg) {
		try {
			return MessageDigest.getInstance(alg);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String encode(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
	}
}
