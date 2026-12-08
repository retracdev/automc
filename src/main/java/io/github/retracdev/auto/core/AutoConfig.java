package io.github.retracdev.auto.core;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** User settings, stored in {@code config/auto.json}. */
public final class AutoConfig {
	private static final Logger LOGGER = LoggerFactory.getLogger("Auto");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/** Check for updates in the background at launch and periodically while the game runs. */
	public boolean checkOnLaunch = true;
	/** Minutes between background checks while the game runs (minimum 5). */
	public int checkIntervalMinutes = 30;
	/** Download updates automatically (otherwise they are listed and wait for a click). */
	public boolean autoDownload = true;
	/** Refuse to stage downloads whose endpoint didn't publish a SHA-256/SHA-512 hash. */
	public boolean requireHash = true;
	/** Overrides Auto's built-in default endpoint for mods that don't declare their own. */
	public String defaultEndpoint = null;
	/** Per-mod endpoint overrides: mod id -> endpoint base URL. */
	public Map<String, String> endpointOverrides = new LinkedHashMap<>();
	/** Mod ids the user turned automatic updates off for. */
	public Set<String> disabledMods = new LinkedHashSet<>();

	private transient Path file;

	public static AutoConfig load(Path file) {
		AutoConfig config = null;
		if (Files.isRegularFile(file)) {
			try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				config = GSON.fromJson(r, AutoConfig.class);
			} catch (IOException | RuntimeException e) {
				LOGGER.warn("[Auto] Could not read {}, using defaults: {}", file, e.toString());
			}
		}
		if (config == null) {
			config = new AutoConfig();
		}
		if (config.endpointOverrides == null) {
			config.endpointOverrides = new LinkedHashMap<>();
		}
		if (config.disabledMods == null) {
			config.disabledMods = new LinkedHashSet<>();
		}
		config.file = file;
		config.save();
		return config;
	}

	public synchronized void save() {
		if (file == null) {
			return;
		}
		try {
			Files.createDirectories(file.toAbsolutePath().getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				GSON.toJson(this, w);
			}
			Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			LOGGER.warn("[Auto] Could not save {}: {}", file, e.toString());
		}
	}

	public boolean isEnabled(String modId) {
		return !disabledMods.contains(modId);
	}

	public void setEnabled(String modId, boolean enabled) {
		if (enabled) {
			disabledMods.remove(modId);
		} else {
			disabledMods.add(modId);
		}
		save();
	}
}
