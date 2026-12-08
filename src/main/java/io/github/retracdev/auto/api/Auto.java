package io.github.retracdev.auto.api;

import java.util.List;
import java.util.Optional;

import io.github.retracdev.auto.AutoPreLaunch;
import io.github.retracdev.auto.core.ModState;
import io.github.retracdev.auto.core.PendingUpdate;
import io.github.retracdev.auto.core.UpdateManager;

/**
 * Optional public API. Mods don't need to call anything to get automatic updates: declaring
 * {@code "custom": {"auto": {...}}} in {@code fabric.mod.json} is enough. This class is for mods that
 * want to show update status themselves.
 */
public final class Auto {
	private Auto() {
	}

	/** True once Auto has initialised (it does so in the {@code preLaunch} phase). */
	public static boolean isReady() {
		return AutoPreLaunch.manager() != null;
	}

	/** Update state for a mod that opted into Auto. */
	public static Optional<ModState> status(String modId) {
		UpdateManager m = AutoPreLaunch.manager();
		return m == null ? Optional.empty() : m.state(modId);
	}

	/** Updates that are downloaded and will be installed when the game restarts. */
	public static List<PendingUpdate> pendingRestart() {
		UpdateManager m = AutoPreLaunch.manager();
		return m == null ? List.of() : m.pending();
	}

	/** Runs {@code listener} (on a background thread) whenever any update state changes. */
	public static void addListener(Runnable listener) {
		UpdateManager m = AutoPreLaunch.manager();
		if (m != null) {
			m.addListener(listener);
		}
	}

	/** Starts a new update check now. */
	public static void checkNow() {
		UpdateManager m = AutoPreLaunch.manager();
		if (m != null) {
			m.checkAll();
		}
	}
}
