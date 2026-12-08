package io.github.retracdev.auto.core;

public enum UpdateStatus {
	IDLE("Waiting"),
	CHECKING("Checking…"),
	UP_TO_DATE("Up to date"),
	AVAILABLE("Update available"),
	DOWNLOADING("Downloading"),
	READY("Restart to apply"),
	NO_BUILD("No build for this version"),
	DISABLED("Updates off"),
	NOT_UPDATABLE("Bundled"),
	FAILED("Check failed");

	public final String label;

	UpdateStatus(String label) {
		this.label = label;
	}
}
