package io.github.retracdev.auto.apply;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ApplierTest {
	@TempDir
	Path tmp;

	@Test
	void replacesJarAndKeepsBackup() throws Exception {
		Path mods = Files.createDirectories(tmp.resolve("mods"));
		Path auto = Files.createDirectories(tmp.resolve(".auto"));
		Path old = Files.write(mods.resolve("cool-1.0.jar"), "old".getBytes());
		Path staged = Files.write(Files.createDirectories(auto.resolve("staging")).resolve("cool-1.1.jar"), "new".getBytes());
		Path target = mods.resolve("cool-1.1.jar");
		Path plan = auto.resolve(Applier.PLAN_FILE);
		ApplierLauncher.writePlan(plan, List.of(new ApplierLauncher.Step("cool", old, staged, target)));

		assertEquals(0, Applier.run(plan, 1000));

		assertFalse(Files.exists(old));
		assertFalse(Files.exists(staged));
		assertArrayEquals("new".getBytes(), Files.readAllBytes(target));
		assertFalse(Files.exists(plan));
		try (var backups = Files.list(auto.resolve("backup"))) {
			assertEquals(1, backups.count());
		}
		assertEquals(List.of("OK\tcool"), Files.readAllLines(auto.resolve(Applier.RESULT_FILE)));
	}

	@Test
	void sameFileNameIsReplaced() throws Exception {
		Path mods = Files.createDirectories(tmp.resolve("mods"));
		Path auto = Files.createDirectories(tmp.resolve(".auto"));
		Path old = Files.write(mods.resolve("cool.jar"), "old".getBytes());
		Path staged = Files.write(auto.resolve("cool.jar"), "new".getBytes());
		Path plan = auto.resolve(Applier.PLAN_FILE);
		ApplierLauncher.writePlan(plan, List.of(new ApplierLauncher.Step("cool", old, staged, old)));

		assertEquals(0, Applier.run(plan, 1000));
		assertArrayEquals("new".getBytes(), Files.readAllBytes(old));
	}

	@Test
	void missingStagedFileFailsWithoutTouchingOldJar() throws Exception {
		Path mods = Files.createDirectories(tmp.resolve("mods"));
		Path auto = Files.createDirectories(tmp.resolve(".auto"));
		Path old = Files.write(mods.resolve("cool-1.0.jar"), "old".getBytes());
		Path plan = auto.resolve(Applier.PLAN_FILE);
		ApplierLauncher.writePlan(plan, List.of(new ApplierLauncher.Step("cool", old, auto.resolve("gone.jar"), mods.resolve("cool-1.1.jar"))));

		assertEquals(1, Applier.run(plan, 200));
		assertArrayEquals("old".getBytes(), Files.readAllBytes(old));
		assertTrue(Files.readString(auto.resolve(Applier.RESULT_FILE)).startsWith("FAIL\tcool\t"));
	}

	/** Runs the extracted helper jar in a separate JVM, exactly as the game would. */
	@Test
	void standaloneApplierJarRuns() throws Exception {
		Path mods = Files.createDirectories(tmp.resolve("mods"));
		Path auto = Files.createDirectories(tmp.resolve(".auto"));
		Path old = Files.write(mods.resolve("cool-1.0.jar"), "old".getBytes());
		Path staged = Files.write(auto.resolve("cool-1.1.jar"), "new".getBytes());
		Path plan = auto.resolve(Applier.PLAN_FILE);
		ApplierLauncher.writePlan(plan, List.of(new ApplierLauncher.Step("cool", old, staged, mods.resolve("cool-1.1.jar"))));

		Path jar = ApplierLauncher.buildApplierJar(auto.resolve("bin"));
		String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
		Process p = new ProcessBuilder(java, "-cp", jar.toString(), Applier.class.getName(), "-", plan.toString())
				.redirectErrorStream(true).start();
		String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertTrue(p.waitFor(60, TimeUnit.SECONDS));
		assertEquals(0, p.exitValue(), out);
		assertArrayEquals("new".getBytes(), Files.readAllBytes(mods.resolve("cool-1.1.jar")));
		assertFalse(Files.exists(old));
	}
}
