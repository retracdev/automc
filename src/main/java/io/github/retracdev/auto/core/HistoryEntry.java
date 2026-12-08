package io.github.retracdev.auto.core;

/** One line in the Updates log. */
public final class HistoryEntry {
	public enum Kind {
		/** Downloaded and waiting for a restart. */
		STAGED,
		/** Installed after a restart. */
		APPLIED,
		/** Downloading, verifying or installing failed. */
		FAILED,
		/** Auto copied itself into the mods folder. */
		INSTALLED
	}

	public long time;
	public Kind kind;
	public String modId;
	public String modName;
	public String fromVersion;
	public String toVersion;
	public String message;

	public HistoryEntry() {
	}

	public HistoryEntry(Kind kind, String modId, String modName, String fromVersion, String toVersion, String message) {
		this.time = System.currentTimeMillis();
		this.kind = kind;
		this.modId = modId;
		this.modName = modName;
		this.fromVersion = fromVersion;
		this.toVersion = toVersion;
		this.message = message;
	}
}
