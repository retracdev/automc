package io.github.retracdev.auto.apply;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Stand-alone program that swaps mod jars after the game process has exited.
 *
 * <p>Mod jars are held open by the running game (and on Windows they cannot be deleted or renamed
 * while open), so Auto stages downloads and hands this program a plan when the game shuts down.
 * The applier waits for the game to exit, then for each entry: moves the old jar into a backup
 * folder, moves the staged jar into place, and restores the backup if anything fails. Results are
 * written next to the plan so the next game launch can show them in the Updates log.
 *
 * <p>This class must only depend on the JDK: it is copied into its own tiny jar and run with
 * {@code java -cp auto-applier.jar io.github.retracdev.auto.apply.Applier <pid> <plan>}.
 *
 * <p>Plan format: UTF-8, one entry per line, tab separated:
 * {@code REPLACE <modId> <oldJar or -> <stagedJar> <targetJar>}.
 * Result format: {@code OK <modId>} or {@code FAIL <modId> <message>}.
 */
public final class Applier {
	public static final String PLAN_FILE = "apply-plan.tsv";
	public static final String RESULT_FILE = "apply-result.tsv";

	private static final long PARENT_EXIT_TIMEOUT_SECONDS = 180;
	private static final long FILE_RETRY_MILLIS = 30_000;

	private Applier() {
	}

	public static void main(String[] args) throws Exception {
		if (args.length < 2) {
			System.err.println("usage: Applier <parentPid|-> <planFile>");
			System.exit(2);
		}
		Path plan = Path.of(args[1]);
		if (!"-".equals(args[0])) {
			waitForExit(Long.parseLong(args[0]));
		}
		int failures = run(plan, FILE_RETRY_MILLIS);
		System.exit(failures == 0 ? 0 : 1);
	}

	private static void waitForExit(long pid) {
		Optional<ProcessHandle> handle = ProcessHandle.of(pid);
		if (handle.isEmpty()) {
			return;
		}
		try {
			handle.get().onExit().get(PARENT_EXIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
		} catch (Exception e) {
			log("parent " + pid + " did not exit in time: " + e);
		}
	}

	/**
	 * Executes a plan file. Returns the number of failed entries. The plan file is deleted after
	 * it has been processed and results are appended to {@link #RESULT_FILE} in the same folder.
	 */
	public static int run(Path plan, long retryMillis) throws IOException {
		if (!Files.isRegularFile(plan)) {
			log("no plan at " + plan);
			return 0;
		}
		Path dir = plan.toAbsolutePath().getParent();
		Path backups = dir.resolve("backup");
		Files.createDirectories(backups);

		List<String> results = new ArrayList<>();
		int failures = 0;
		for (String line : Files.readAllLines(plan, StandardCharsets.UTF_8)) {
			if (line.isBlank() || line.startsWith("#")) {
				continue;
			}
			String[] p = line.split("\t", -1);
			if (p.length < 5 || !"REPLACE".equals(p[0])) {
				log("skipping malformed plan line: " + line);
				continue;
			}
			String modId = p[1];
			Path oldJar = "-".equals(p[2]) ? null : Path.of(p[2]);
			Path staged = Path.of(p[3]);
			Path target = Path.of(p[4]);
			try {
				replace(modId, oldJar, staged, target, backups, retryMillis);
				results.add("OK\t" + modId);
				log("applied " + modId + " -> " + target);
			} catch (Exception e) {
				failures++;
				String msg = String.valueOf(e.getMessage()).replace('\t', ' ').replace('\n', ' ');
				results.add("FAIL\t" + modId + "\t" + msg);
				log("failed " + modId + ": " + stackTrace(e));
			}
		}
		Files.write(dir.resolve(RESULT_FILE), results, StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		Files.deleteIfExists(plan);
		return failures;
	}

	static void replace(String modId, Path oldJar, Path staged, Path target, Path backups, long retryMillis)
			throws IOException, InterruptedException {
		if (!Files.isRegularFile(staged)) {
			throw new IOException("staged file missing: " + staged);
		}
		Path backup = null;
		// 1. Move the old jar out of the mods folder (retrying while the game releases its lock).
		if (oldJar != null && Files.exists(oldJar)) {
			backup = backups.resolve(modId + "-" + System.currentTimeMillis() + "-" + oldJar.getFileName());
			moveWithRetry(oldJar, backup, retryMillis);
		}
		// 2. Move the new jar in. If anything is in the way at the target, back it up too.
		Path displaced = null;
		try {
			if (Files.exists(target)) {
				displaced = backups.resolve(modId + "-displaced-" + System.currentTimeMillis() + "-" + target.getFileName());
				moveWithRetry(target, displaced, retryMillis);
			}
			moveWithRetry(staged, target, retryMillis);
		} catch (IOException | InterruptedException e) {
			// 3. Roll back so the user is left with a working install.
			if (displaced != null && !Files.exists(target)) {
				safeMove(displaced, target);
			}
			if (backup != null && oldJar != null && !Files.exists(oldJar)) {
				safeMove(backup, oldJar);
			}
			throw e;
		}
	}

	private static void moveWithRetry(Path from, Path to, long retryMillis) throws IOException, InterruptedException {
		long deadline = System.currentTimeMillis() + retryMillis;
		while (true) {
			try {
				Files.createDirectories(to.toAbsolutePath().getParent());
				try {
					Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
				} catch (AtomicMoveNotSupportedException e) {
					Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
				}
				return;
			} catch (IOException e) {
				if (System.currentTimeMillis() >= deadline) {
					throw new IOException("could not move " + from + " -> " + to + ": " + e, e);
				}
				Thread.sleep(500);
			}
		}
	}

	private static void safeMove(Path from, Path to) {
		try {
			Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			log("rollback failed " + from + " -> " + to + ": " + e);
		}
	}

	private static void log(String message) {
		System.out.println("[" + Instant.now() + "] [Auto/Applier] " + message);
	}

	private static String stackTrace(Throwable t) {
		StringWriter sw = new StringWriter();
		t.printStackTrace(new PrintWriter(sw));
		return sw.toString();
	}
}
