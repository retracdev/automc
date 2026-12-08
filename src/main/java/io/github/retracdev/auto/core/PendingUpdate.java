package io.github.retracdev.auto.core;

/** A verified download in the staging folder, waiting to be swapped in after the game exits. */
public final class PendingUpdate {
	public String modId;
	public String modName;
	public String fromVersion;
	public String toVersion;
	/** Absolute path of the staged jar. */
	public String stagedFile;
	/** File name the jar should have in the mods folder. */
	public String targetFileName;
	public String changelog;
	public long stagedAt;

	public PendingUpdate() {
	}

	public PendingUpdate(String modId, String modName, String fromVersion, String toVersion, String stagedFile,
			String targetFileName, String changelog) {
		this.modId = modId;
		this.modName = modName;
		this.fromVersion = fromVersion;
		this.toVersion = toVersion;
		this.stagedFile = stagedFile;
		this.targetFileName = targetFileName;
		this.changelog = changelog;
		this.stagedAt = System.currentTimeMillis();
	}
}
