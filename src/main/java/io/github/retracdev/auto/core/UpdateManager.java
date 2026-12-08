package io.github.retracdev.auto.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import io.github.retracdev.auto.apply.Applier;
import io.github.retracdev.auto.apply.ApplierLauncher;
import io.github.retracdev.auto.net.RemoteVersion;
import io.github.retracdev.auto.net.UpdateClient;
import io.github.retracdev.auto.util.FileNames;
import io.github.retracdev.auto.util.JarInspector;
import io.github.retracdev.auto.util.Versions;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Checks endpoints, downloads and verifies updates into a staging folder, and hands staged
 * updates to the {@link Applier} when the game shuts down.
 */
public final class UpdateManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("Auto");
	public static final String LOADER = "fabric";

	private final Path autoDir;
	private final Path stagingDir;
	private final Path iconsDir;
	private final AutoConfig config;
	private final History history;
	private final PendingStore pending;
	private final UpdateClient client;
	private final String minecraftVersion;
	private final Map<String, ManagedMod> mods = new LinkedHashMap<>();
	private final Map<String, ModState> states = new java.util.concurrent.ConcurrentHashMap<>();
	private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
	private final AtomicLong revision = new AtomicLong();
	private final AtomicBoolean checking = new AtomicBoolean();
	private final AtomicBoolean shutdownHandled = new AtomicBoolean();
	private final ExecutorService executor;
	private volatile ScheduledExecutorService scheduler;
	private volatile long lastCheck;

	public UpdateManager(Path autoDir, AutoConfig config, List<ManagedMod> managed, String minecraftVersion, UpdateClient client) {
		this.autoDir = autoDir;
		this.stagingDir = autoDir.resolve("staging");
		this.iconsDir = autoDir.resolve("icons");
		this.config = config;
		this.history = new History(autoDir.resolve("history.json"));
		this.pending = new PendingStore(autoDir.resolve("pending.json"));
		this.client = client;
		this.minecraftVersion = minecraftVersion;
		for (ManagedMod mod : managed) {
			mods.put(mod.id(), mod);
			states.put(mod.id(), ModState.initial(mod));
		}
		AtomicInteger n = new AtomicInteger();
		this.executor = Executors.newFixedThreadPool(3, r -> {
			Thread t = new Thread(r, "Auto Updater #" + n.incrementAndGet());
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		});
	}

	// ---------------------------------------------------------------- startup

	/**
	 * Reconciles what happened since the last session: reads the applier's results, drops pending
	 * entries that are already installed, and marks still-pending ones as ready.
	 */
	public void reconcile() {
		Path result = autoDir.resolve(Applier.RESULT_FILE);
		if (Files.isRegularFile(result)) {
			try {
				for (String line : Files.readAllLines(result, StandardCharsets.UTF_8)) {
					String[] p = line.split("\t", 3);
					if (p.length < 2) {
						continue;
					}
					String modId = p[1];
					Optional<PendingUpdate> pu = pending.get(modId);
					String name = pu.map(x -> x.modName).orElse(mods.containsKey(modId) ? mods.get(modId).name() : modId);
					String from = pu.map(x -> x.fromVersion).orElse(null);
					String to = pu.map(x -> x.toVersion).orElse(null);
					if ("OK".equals(p[0])) {
						history.add(new HistoryEntry(HistoryEntry.Kind.APPLIED, modId, name, from, to, null));
						pending.remove(modId);
					} else {
						history.add(new HistoryEntry(HistoryEntry.Kind.FAILED, modId, name, from, to,
								"Install failed: " + (p.length > 2 ? p[2] : "unknown error") + ". Will retry next time the game closes."));
					}
				}
				Files.delete(result);
			} catch (IOException e) {
				LOGGER.warn("[Auto] Could not read applier results: {}", e.toString());
			}
		}

		for (PendingUpdate p : pending.snapshot()) {
			ManagedMod mod = mods.get(p.modId);
			boolean stagedExists = p.stagedFile != null && Files.isRegularFile(Path.of(p.stagedFile));
			if (mod != null && Versions.sameVersion(mod.version(), p.toVersion)) {
				// Applied, but the result file was lost (e.g. it was applied by a previous applier run).
				history.add(new HistoryEntry(HistoryEntry.Kind.APPLIED, p.modId, p.modName, p.fromVersion, p.toVersion, null));
				pending.remove(p.modId);
				deleteQuietly(p.stagedFile);
			} else if (!stagedExists || mod == null || (mod.version() != null && !Versions.isNewer(p.toVersion, mod.version()))) {
				// Staged file vanished, mod was removed, or the user installed something newer by hand.
				pending.remove(p.modId);
				deleteQuietly(p.stagedFile);
			} else {
				update(p.modId, s -> s.with(UpdateStatus.READY, null));
			}
		}
		for (ManagedMod mod : mods.values()) {
			if (!isEnabled(mod)) {
				update(mod.id(), s -> s.with(UpdateStatus.DISABLED, null));
			} else if (!mod.updatable()) {
				update(mod.id(), s -> s.with(UpdateStatus.NOT_UPDATABLE, notUpdatableReason(mod)));
			}
		}
		cleanStaging();
	}

	private static String notUpdatableReason(ManagedMod mod) {
		if (mod.bundledIn() != null) {
			return "Bundled inside " + mod.bundledIn() + "; it updates together with that mod.";
		}
		return "Not loaded from a jar in the mods folder (development environment?).";
	}

	/** Removes staged files that no pending entry refers to (left over from cancelled or failed runs). */
	private void cleanStaging() {
		if (!Files.isDirectory(stagingDir)) {
			return;
		}
		List<Path> keep = pending.snapshot().stream().map(p -> Path.of(p.stagedFile).toAbsolutePath().normalize()).toList();
		try (Stream<Path> walk = Files.walk(stagingDir)) {
			walk.filter(Files::isRegularFile)
					.filter(f -> !keep.contains(f.toAbsolutePath().normalize()))
					.forEach(f -> deleteQuietly(f.toString()));
		} catch (IOException e) {
			LOGGER.debug("[Auto] Could not clean staging folder", e);
		}
	}

	// ---------------------------------------------------------------- background checks

	/**
	 * Quietly checks again every {@code minutes} while the game runs. New versions are downloaded
	 * and staged as usual, then installed the next time the game closes. Respects the same rules as
	 * the launch check: everything if automatic checks are on, otherwise only required mods.
	 */
	public synchronized void startBackgroundChecks(long minutes) {
		if (scheduler != null || minutes <= 0 || shutdownHandled.get()) {
			return;
		}
		scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "Auto Background Check");
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		});
		scheduler.scheduleWithFixedDelay(() -> {
			try {
				if (config.checkOnLaunch) {
					checkAll();
				} else if (mods.values().stream().anyMatch(ManagedMod::required)) {
					checkRequired();
				}
			} catch (RuntimeException e) {
				LOGGER.debug("[Auto] Background check failed", e);
			}
		}, minutes, minutes, TimeUnit.MINUTES);
	}

	// ---------------------------------------------------------------- checking

	/** True if updates are on for this mod. Mods that require updates are always on. */
	public boolean isEnabled(ManagedMod mod) {
		return mod.required() || config.isEnabled(mod.id());
	}

	/** Checks every enabled, updatable mod. Returns immediately; does nothing if a check is running. */
	public CompletableFuture<Void> checkAll() {
		return check(false);
	}

	/**
	 * Checks only mods whose authors require updates. Used at launch when the player turned off
	 * "check on launch", since required mods must stay current regardless.
	 */
	public CompletableFuture<Void> checkRequired() {
		return check(true);
	}

	private CompletableFuture<Void> check(boolean requiredOnly) {
		if (!checking.compareAndSet(false, true)) {
			return CompletableFuture.completedFuture(null);
		}
		bump();
		List<CompletableFuture<Void>> futures = new ArrayList<>();
		for (ManagedMod mod : mods.values()) {
			if (requiredOnly && !mod.required()) {
				continue;
			}
			futures.add(CompletableFuture.runAsync(() -> refreshIcon(mod), executor));
			if (!isEnabled(mod)) {
				update(mod.id(), s -> s.with(UpdateStatus.DISABLED, null));
				continue;
			}
			if (!mod.updatable()) {
				update(mod.id(), s -> s.with(UpdateStatus.NOT_UPDATABLE, notUpdatableReason(mod)));
				continue;
			}
			futures.add(CompletableFuture.runAsync(() -> checkOne(mod), executor));
		}
		return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).whenComplete((v, t) -> {
			lastCheck = System.currentTimeMillis();
			checking.set(false);
			bump();
		});
	}

	private void checkOne(ManagedMod mod) {
		ModState before = states.get(mod.id());
		boolean wasReady = before != null && before.status() == UpdateStatus.READY;
		update(mod.id(), s -> s.with(UpdateStatus.CHECKING, null));
		try {
			Optional<RemoteVersion> found = client.fetchLatest(mod.endpoint(), mod.slug(), minecraftVersion, LOADER);
			if (found.isEmpty()) {
				finishCheck(mod, wasReady, UpdateStatus.NO_BUILD, "The endpoint has no build of this mod for Minecraft " + minecraftVersion + ".");
				return;
			}
			RemoteVersion remote = found.get();
			update(mod.id(), s -> s.withRemote(remote));
			if (!Versions.matchesMinecraft(remote.minecraft(), minecraftVersion) || !Versions.matchesLoader(remote.loaders(), LOADER)) {
				finishCheck(mod, wasReady, UpdateStatus.NO_BUILD, "Latest version " + remote.version() + " doesn't support Minecraft " + minecraftVersion + " on Fabric.");
				return;
			}
			if (!Versions.isNewer(remote.version(), mod.version())) {
				update(mod.id(), s -> s.with(UpdateStatus.UP_TO_DATE, null).checked());
				return;
			}
			Optional<PendingUpdate> staged = pending.get(mod.id());
			if (staged.isPresent() && Versions.sameVersion(staged.get().toVersion, remote.version())
					&& Files.isRegularFile(Path.of(staged.get().stagedFile))) {
				update(mod.id(), s -> s.with(UpdateStatus.READY, null).checked());
				return;
			}
			update(mod.id(), s -> s.with(UpdateStatus.AVAILABLE, null).checked());
			if (config.autoDownload || mod.required()) {
				downloadNow(mod.id());
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (IOException | RuntimeException e) {
			LOGGER.warn("[Auto] Update check failed for {}: {}", mod.id(), e.toString());
			finishCheck(mod, wasReady, UpdateStatus.FAILED, describe(e));
		}
	}

	/** Keeps a staged update visible as READY even if this particular check didn't succeed. */
	private void finishCheck(ManagedMod mod, boolean wasReady, UpdateStatus status, String message) {
		if (wasReady && pending.get(mod.id()).isPresent()) {
			update(mod.id(), s -> s.with(UpdateStatus.READY, null).checked());
		} else {
			update(mod.id(), s -> s.with(status, message).checked());
		}
	}

	// ---------------------------------------------------------------- icons

	/**
	 * Downloads {@code <endpoint>/<slug>/icon.png} into {@code .auto/icons/<modId>.png}. A 404 removes
	 * the cached icon; network errors keep it. Never fails the update check.
	 */
	private void refreshIcon(ManagedMod mod) {
		Path file = iconsDir.resolve(FileNames.safeJarName(mod.id(), "mod").replace(".jar", "") + ".png");
		try {
			Optional<byte[]> icon = client.fetchIcon(mod.endpoint(), mod.slug());
			if (icon.isEmpty()) {
				if (Files.deleteIfExists(file)) {
					bump();
				}
				return;
			}
			byte[] bytes = icon.get();
			if (Files.isRegularFile(file) && java.util.Arrays.equals(Files.readAllBytes(file), bytes)) {
				return;
			}
			Files.createDirectories(iconsDir);
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.write(tmp, bytes);
			Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			bump();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (IOException | RuntimeException e) {
			LOGGER.debug("[Auto] No icon for {}: {}", mod.id(), e.toString());
		}
	}

	/** The cached remote icon for a mod, if its update server provides one. */
	public Optional<Path> iconFile(String modId) {
		Path file = iconsDir.resolve(FileNames.safeJarName(modId, "mod").replace(".jar", "") + ".png");
		return Files.isRegularFile(file) ? Optional.of(file) : Optional.empty();
	}

	// ---------------------------------------------------------------- downloading

	/** Downloads the known remote version of a mod in the background. */
	public CompletableFuture<Void> download(String modId) {
		return CompletableFuture.runAsync(() -> downloadNow(modId), executor);
	}

	private void downloadNow(String modId) {
		ManagedMod mod = mods.get(modId);
		ModState state = states.get(modId);
		if (mod == null || state == null || state.remote() == null || !mod.updatable()) {
			return;
		}
		RemoteVersion remote = state.remote();
		if (config.requireHash && !remote.hasHash()) {
			fail(mod, remote, "The endpoint didn't publish a SHA-256 or SHA-512 hash, so the download can't be verified.");
			return;
		}
		String fileName = FileNames.safeJarName(remote.fileName(), mod.slug() + "-" + remote.version());
		Path dest = stagingDir.resolve(FileNames.safeJarName(mod.id(), "mod").replace(".jar", "")).resolve(fileName);
		update(modId, s -> s.with(UpdateStatus.DOWNLOADING, null).withProgress(0));
		try {
			client.download(remote, dest, bytes -> {
				ModState cur = states.get(modId);
				// Throttle UI updates to ~every 64 KiB.
				if (cur != null && (bytes - cur.downloaded() >= 65536 || bytes == remote.size())) {
					update(modId, s -> s.withProgress(bytes));
				}
			});
			Optional<JarInspector.ModInfo> info = JarInspector.read(dest);
			if (info.isEmpty() || !info.get().id().equals(mod.id())) {
				Files.deleteIfExists(dest);
				fail(mod, remote, "The downloaded file is not a Fabric build of " + mod.id() + ".");
				return;
			}
			Optional<PendingUpdate> previous = pending.get(modId);
			pending.put(new PendingUpdate(mod.id(), mod.name(), mod.version(), remote.version(),
					dest.toAbsolutePath().toString(), fileName, remote.changelog()));
			previous.filter(p -> !Path.of(p.stagedFile).toAbsolutePath().equals(dest.toAbsolutePath()))
					.ifPresent(p -> deleteQuietly(p.stagedFile));
			history.add(new HistoryEntry(HistoryEntry.Kind.STAGED, mod.id(), mod.name(), mod.version(), remote.version(), remote.changelog()));
			update(modId, s -> s.with(UpdateStatus.READY, null));
			LOGGER.info("[Auto] Downloaded {} {} -> {}; it will be installed after a restart.", mod.id(), mod.version(), remote.version());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (IOException | RuntimeException e) {
			LOGGER.warn("[Auto] Download failed for {}: {}", mod.id(), e.toString());
			fail(mod, remote, describe(e));
		}
	}

	private void fail(ManagedMod mod, RemoteVersion remote, String message) {
		history.add(new HistoryEntry(HistoryEntry.Kind.FAILED, mod.id(), mod.name(), mod.version(), remote.version(), message));
		update(mod.id(), s -> s.with(UpdateStatus.FAILED, message));
	}

	/** Discards a staged update so it won't be installed. Not allowed for mods that require updates. */
	public void cancelPending(String modId) {
		ManagedMod required = mods.get(modId);
		if (required != null && required.required()) {
			return;
		}
		pending.get(modId).ifPresent(p -> deleteQuietly(p.stagedFile));
		pending.remove(modId);
		update(modId, s -> s.with(s.remote() != null && Versions.isNewer(s.remote().version(), s.mod().version())
				? UpdateStatus.AVAILABLE : UpdateStatus.IDLE, null));
	}

	public void setEnabled(String modId, boolean enabled) {
		ManagedMod mod = mods.get(modId);
		if (mod != null && mod.required()) {
			return; // the mod's author requires updates
		}
		config.setEnabled(modId, enabled);
		if (mod == null) {
			return;
		}
		if (!enabled) {
			update(modId, s -> s.with(UpdateStatus.DISABLED, null));
		} else if (!mod.updatable()) {
			update(modId, s -> s.with(UpdateStatus.NOT_UPDATABLE, notUpdatableReason(mod)));
		} else if (pending.get(modId).isPresent()) {
			update(modId, s -> s.with(UpdateStatus.READY, null));
		} else {
			update(modId, s -> s.with(UpdateStatus.IDLE, null));
			CompletableFuture.runAsync(() -> checkOne(mod), executor);
		}
	}

	// ---------------------------------------------------------------- shutdown

	/** Called from a JVM shutdown hook: writes the apply plan and starts the applier. */
	public void onShutdown() {
		if (!shutdownHandled.compareAndSet(false, true)) {
			return;
		}
		ScheduledExecutorService s = scheduler;
		if (s != null) {
			s.shutdownNow();
		}
		executor.shutdownNow();
		try {
			Optional<Path> plan = writePlan();
			if (plan.isPresent()) {
				ApplierLauncher.spawn(autoDir, plan.get());
			}
		} catch (IOException | RuntimeException e) {
			LOGGER.error("[Auto] Could not start the update applier; updates stay staged for next time.", e);
		}
	}

	/** Writes the apply plan for all staged updates. Returns the plan file, or empty if nothing is staged. */
	public Optional<Path> writePlan() throws IOException {
		List<ApplierLauncher.Step> steps = new ArrayList<>();
		for (PendingUpdate p : pending.snapshot()) {
			ManagedMod mod = mods.get(p.modId);
			if (mod == null || mod.jar() == null || !isEnabled(mod)) {
				continue;
			}
			Path staged = Path.of(p.stagedFile);
			if (!Files.isRegularFile(staged)) {
				continue;
			}
			Path target = mod.jar().resolveSibling(FileNames.safeJarName(p.targetFileName, mod.slug() + "-" + p.toVersion));
			steps.add(new ApplierLauncher.Step(p.modId, mod.jar(), staged, target));
		}
		if (steps.isEmpty()) {
			return Optional.empty();
		}
		Path plan = autoDir.resolve(Applier.PLAN_FILE);
		ApplierLauncher.writePlan(plan, steps);
		return Optional.of(plan);
	}

	// ---------------------------------------------------------------- state access

	public List<ModState> states() {
		List<ModState> out = new ArrayList<>(mods.size());
		for (String id : mods.keySet()) {
			out.add(states.get(id));
		}
		return out;
	}

	public Optional<ModState> state(String modId) {
		return Optional.ofNullable(states.get(modId));
	}

	public List<ManagedMod> mods() {
		return List.copyOf(mods.values());
	}

	public List<PendingUpdate> pending() {
		return pending.snapshot();
	}

	public History history() {
		return history;
	}

	public AutoConfig config() {
		return config;
	}

	public String minecraftVersion() {
		return minecraftVersion;
	}

	public boolean isChecking() {
		return checking.get();
	}

	public long lastCheck() {
		return lastCheck;
	}

	/** Increases whenever anything changes; cheap for UIs to poll. */
	public long revision() {
		return revision.get();
	}

	public void addListener(Runnable listener) {
		listeners.add(listener);
	}

	public void removeListener(Runnable listener) {
		listeners.remove(listener);
	}

	private void update(String modId, java.util.function.UnaryOperator<ModState> fn) {
		states.computeIfPresent(modId, (k, v) -> fn.apply(v));
		bump();
	}

	private void bump() {
		revision.incrementAndGet();
		for (Runnable l : listeners) {
			try {
				l.run();
			} catch (RuntimeException e) {
				LOGGER.warn("[Auto] Listener failed", e);
			}
		}
	}

	private static String describe(Throwable e) {
		Throwable t = e;
		while (t.getCause() != null && (t.getMessage() == null || t.getMessage().isBlank())) {
			t = t.getCause();
		}
		String msg = t.getMessage();
		if (t instanceof java.net.ConnectException || t instanceof java.nio.channels.UnresolvedAddressException
				|| t instanceof java.net.UnknownHostException) {
			return "Couldn't reach the update server.";
		}
		if (t instanceof java.net.http.HttpTimeoutException) {
			return "The update server took too long to respond.";
		}
		return msg == null || msg.isBlank() ? t.getClass().getSimpleName() : msg;
	}

	private static void deleteQuietly(String file) {
		if (file == null) {
			return;
		}
		try {
			Files.deleteIfExists(Path.of(file));
		} catch (IOException | RuntimeException ignored) {
			// best effort
		}
	}
}
