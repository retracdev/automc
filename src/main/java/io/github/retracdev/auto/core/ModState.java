package io.github.retracdev.auto.core;

import io.github.retracdev.auto.net.RemoteVersion;

/** Immutable snapshot of what Auto knows about one managed mod. */
public record ModState(
		ManagedMod mod,
		UpdateStatus status,
		RemoteVersion remote,
		long downloaded,
		String message,
		long checkedAt) {

	public static ModState initial(ManagedMod mod) {
		return new ModState(mod, UpdateStatus.IDLE, null, 0, null, 0);
	}

	public ModState with(UpdateStatus status, String message) {
		return new ModState(mod, status, remote, downloaded, message, checkedAt);
	}

	public ModState withRemote(RemoteVersion remote) {
		return new ModState(mod, status, remote, downloaded, message, checkedAt);
	}

	public ModState withProgress(long downloaded) {
		return new ModState(mod, status, remote, downloaded, message, checkedAt);
	}

	public ModState checked() {
		return new ModState(mod, status, remote, downloaded, message, System.currentTimeMillis());
	}

	/** 0..1 download progress, or -1 if the size is unknown. */
	public float progress() {
		if (remote == null || remote.size() <= 0) {
			return -1;
		}
		return Math.min(1f, downloaded / (float) remote.size());
	}
}
