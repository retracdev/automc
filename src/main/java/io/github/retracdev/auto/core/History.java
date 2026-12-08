package io.github.retracdev.auto.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.google.gson.reflect.TypeToken;

/** Persistent update log, newest first, capped at {@link #MAX_ENTRIES}. */
public final class History {
	public static final int MAX_ENTRIES = 200;

	private final Path file;
	private final List<HistoryEntry> entries;

	public History(Path file) {
		this.file = file;
		this.entries = JsonStore.readList(file, new TypeToken<List<HistoryEntry>>() { }.getType());
		this.entries.removeIf(e -> e == null || e.kind == null);
		this.entries.sort(Comparator.comparingLong((HistoryEntry e) -> e.time).reversed());
	}

	public synchronized void add(HistoryEntry entry) {
		entries.addFirst(entry);
		while (entries.size() > MAX_ENTRIES) {
			entries.removeLast();
		}
		JsonStore.write(file, entries);
	}

	public synchronized List<HistoryEntry> snapshot() {
		return List.copyOf(new ArrayList<>(entries));
	}

	public synchronized void clear() {
		entries.clear();
		JsonStore.write(file, entries);
	}
}
