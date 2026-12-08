package io.github.retracdev.auto.apply;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Writes the apply plan and starts the {@link Applier} as a detached process when the game exits.
 */
public final class ApplierLauncher {
	private static final Logger LOGGER = LoggerFactory.getLogger("Auto");

	public record Step(String modId, Path oldJar, Path staged, Path target) {
	}

	private ApplierLauncher() {
	}

	public static void writePlan(Path plan, List<Step> steps) throws IOException {
		List<String> lines = new ArrayList<>();
		lines.add("# Auto apply plan - generated automatically, safe to delete to cancel pending updates");
		for (Step s : steps) {
			lines.add(String.join("\t", "REPLACE", s.modId(),
					s.oldJar() == null ? "-" : s.oldJar().toAbsolutePath().toString(),
					s.staged().toAbsolutePath().toString(),
					s.target().toAbsolutePath().toString()));
		}
		Files.createDirectories(plan.toAbsolutePath().getParent());
		Files.write(plan, lines, StandardCharsets.UTF_8);
	}

	/**
	 * Builds a tiny jar containing only {@link Applier}, so the helper never locks Auto's own jar
	 * (which lets Auto update itself).
	 */
	public static Path buildApplierJar(Path dir) throws IOException {
		Path jar = dir.resolve("auto-applier.jar");
		String entry = Applier.class.getName().replace('.', '/') + ".class";
		byte[] bytes;
		try (InputStream in = Applier.class.getClassLoader().getResourceAsStream(entry)) {
			if (in == null) {
				throw new IOException("cannot find " + entry);
			}
			bytes = in.readAllBytes();
		}
		Manifest manifest = new Manifest();
		manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
		manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, Applier.class.getName());
		Files.createDirectories(dir);
		try (OutputStream out = Files.newOutputStream(jar, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
				JarOutputStream jos = new JarOutputStream(out, manifest)) {
			jos.putNextEntry(new JarEntry(entry));
			jos.write(bytes);
			jos.closeEntry();
		}
		return jar;
	}

	/** Starts the applier, which waits for this JVM to exit before touching any files. */
	public static void spawn(Path autoDir, Path plan) throws IOException {
		Path jar;
		try {
			jar = buildApplierJar(autoDir.resolve("bin"));
		} catch (IOException e) {
			// The previous helper may still hold the jar open (Windows); use a private copy instead.
			jar = buildApplierJar(autoDir.resolve("bin").resolve(Long.toString(ProcessHandle.current().pid())));
		}
		String java = ProcessHandle.current().info().command()
				.orElse(Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java").toString());
		// Prefer javaw on Windows so no console window flashes up.
		if (isWindows() && java.toLowerCase().endsWith("java.exe")) {
			Path javaw = Path.of(java).resolveSibling("javaw.exe");
			if (Files.isRegularFile(javaw)) {
				java = javaw.toString();
			}
		}
		List<String> cmd = List.of(java, "-Xmx64m", "-cp", jar.toAbsolutePath().toString(),
				Applier.class.getName(), Long.toString(ProcessHandle.current().pid()), plan.toAbsolutePath().toString());
		Path log = autoDir.resolve("applier.log");
		ProcessBuilder pb = new ProcessBuilder(cmd)
				.directory(autoDir.toFile())
				.redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()))
				.redirectInput(ProcessBuilder.Redirect.from(nullFile()));
		pb.start();
		LOGGER.info("[Auto] Started update applier; pending updates will be installed once the game has closed.");
	}

	private static java.io.File nullFile() {
		return new java.io.File(isWindows() ? "NUL" : "/dev/null");
	}

	static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase().contains("win");
	}
}
