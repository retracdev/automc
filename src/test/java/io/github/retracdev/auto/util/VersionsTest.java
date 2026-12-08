package io.github.retracdev.auto.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class VersionsTest {
	@Test
	void newerSemver() {
		assertTrue(Versions.isNewer("1.2.0", "1.1.9"));
		assertTrue(Versions.isNewer("1.10.0", "1.9.0"));
		assertTrue(Versions.isNewer("2.0.0", "2.0.0-beta.3"));
		assertFalse(Versions.isNewer("1.0.0", "1.0.0"));
		assertFalse(Versions.isNewer("1.0.0", "1.0.1"));
		assertFalse(Versions.isNewer("1.0.0+26.3", "1.0.0+26.2"), "build metadata must not count as newer");
	}

	@Test
	void sameVersion() {
		assertTrue(Versions.sameVersion("1.2.0", "1.2.0"));
		assertFalse(Versions.sameVersion("1.2.0", "1.2.1"));
	}

	@Test
	void minecraftMatching() {
		assertTrue(Versions.matchesMinecraft(List.of(), "26.3"));
		assertTrue(Versions.matchesMinecraft(List.of("26.2", "26.3"), "26.3"));
		assertFalse(Versions.matchesMinecraft(List.of("26.2"), "26.3"));
		assertTrue(Versions.matchesMinecraft(List.of(">=26.3"), "26.3"));
		assertTrue(Versions.matchesMinecraft(List.of("~26.3"), "26.3"));
		assertFalse(Versions.matchesMinecraft(List.of(">=26.4"), "26.3"));
		assertTrue(Versions.matchesMinecraft(List.of("*"), "26.3"));
		assertTrue(Versions.matchesMinecraft(List.of("26.x"), "26.3"));
		assertTrue(Versions.matchesMinecraft(List.of("26.3.x"), "26.3.1"));
		assertFalse(Versions.matchesMinecraft(List.of("26.x"), "27.1"));
	}

	@Test
	void loaderMatching() {
		assertTrue(Versions.matchesLoader(List.of(), "fabric"));
		assertTrue(Versions.matchesLoader(List.of("Fabric", "quilt"), "fabric"));
		assertFalse(Versions.matchesLoader(List.of("neoforge"), "fabric"));
	}

	@Test
	void safeFileNames() {
		assertEquals("evil.jar", FileNames.safeJarName("../../evil.jar", "x"));
		assertEquals("evil.jar", FileNames.safeJarName("..\\..\\evil.jar", "x"));
		assertEquals("my-mod-1.0.jar", FileNames.safeJarName("https://cdn/x/my-mod-1.0.jar?sig=1", "x"));
		assertEquals("fallback-1.0.jar", FileNames.safeJarName(null, "fallback-1.0"));
		assertEquals("fallback.jar", FileNames.safeJarName(".hidden", "fallback"));
		assertEquals("a_b.jar", FileNames.safeJarName("a b", "x"));
	}
}
