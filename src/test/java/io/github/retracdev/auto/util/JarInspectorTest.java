package io.github.retracdev.auto.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.retracdev.auto.TestJars;

class JarInspectorTest {
	@TempDir
	Path mods;

	/** Used to find Auto's own jar in mods/ when Fabric reports the copy bundled in another mod. */
	@Test
	void indexesModsFolderById() throws Exception {
		Path auto = Files.write(mods.resolve("auto-1.0.4.jar"), TestJars.modJar("auto", "1.0.4"));
		Files.write(mods.resolve("navigator-2.0.jar"), TestJars.modJar("navigator", "2.0.0"));
		Files.writeString(mods.resolve("broken.jar"), "not a zip");
		Files.write(mods.resolve("disabled.jar.disabled"), TestJars.modJar("disabled", "1.0.0"));
		Files.createDirectories(mods.resolve("subfolder.jar"));

		Map<String, Path> index = JarInspector.indexModsFolder(mods);
		assertEquals(auto.toAbsolutePath().normalize(), index.get("auto"));
		assertTrue(index.containsKey("navigator"));
		assertFalse(index.containsKey("disabled"));
		assertEquals(2, index.size());
	}

	@Test
	void missingFolderIsEmpty() {
		assertTrue(JarInspector.indexModsFolder(mods.resolve("nope")).isEmpty());
		assertTrue(JarInspector.indexModsFolder(null).isEmpty());
	}
}
