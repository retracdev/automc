package io.github.retracdev.auto.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.google.gson.reflect.TypeToken;

/** Persistent list of staged updates ({@code .auto/pending.json}). One entry per mod. */
public final class PendingStore {
	private final Path file;
	private final List<PendingUpdate> pending;

	public PendingStore(Path file) {
		this.file = file;
		this.pending = JsonStore.readList(file, new TypeToken<List<PendingUpdate>>() { }.getType());
		this.pending.removeIf(p -> p == null || p.modId == null || p.stagedFile == null);
	}

	public synchronized void put(PendingUpdate update) {
		pending.removeIf(p -> p.modId.equals(update.modId));
		pending.add(update);
		save();
	}

	public synchronized void remove(String modId) {
		if (pending.removeIf(p -> p.modId.equals(modId))) {
			save();
		}
	}

	public synchronized Optional<PendingUpdate> get(String modId) {
		return pending.stream().filter(p -> p.modId.equals(modId)).findFirst();
	}

	public synchronized List<PendingUpdate> snapshot() {
		return List.copyOf(new ArrayList<>(pending));
	}

	public synchronized boolean isEmpty() {
		return pending.isEmpty();
	}

	private void save() {
		JsonStore.write(file, pending);
	}
}
