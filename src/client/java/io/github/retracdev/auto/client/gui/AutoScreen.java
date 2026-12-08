package io.github.retracdev.auto.client.gui;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.function.Consumer;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;

import io.github.retracdev.auto.AutoPreLaunch;
import io.github.retracdev.auto.client.AutoKeys;
import io.github.retracdev.auto.client.compat.Screens;
import io.github.retracdev.auto.client.compat.Desktop;
import io.github.retracdev.auto.core.AutoConfig;
import io.github.retracdev.auto.core.HistoryEntry;
import io.github.retracdev.auto.core.ManagedMod;
import io.github.retracdev.auto.core.ModState;
import io.github.retracdev.auto.core.PendingUpdate;
import io.github.retracdev.auto.core.UpdateManager;
import io.github.retracdev.auto.core.UpdateStatus;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;

/**
 * Auto's main window. Everything is drawn by hand (immediate-mode): each frame lays out the page,
 * records clickable "hotspots", and clicks are matched against the previous frame's hotspots.
 */
public final class AutoScreen extends Screen {
	public enum Page {
		HOME("Home"),
		UPDATES("Updates"),
		SETTINGS("Settings");

		final String title;

		Page(String title) {
			this.title = title;
		}
	}

	private record Hotspot(int x, int y, int w, int h, Runnable action, List<String> tooltip) {
		boolean contains(double mx, double my) {
			return mx >= x && mx < x + w && my >= y && my < y + h;
		}
	}

	/** A modal message box drawn over the whole screen. */
	private record Popup(String title, List<String> paragraphs) {
	}

	private static final int SIDEBAR_W = 120;
	private static final int PAD = 16;
	private static final int HEADER_H = 54;

	private final Screen parent;
	private Page page;
	private final List<Hotspot> hotspots = new ArrayList<>();
	private final EnumMap<Page, Double> scroll = new EnumMap<>(Page.class);
	private int contentHeight;
	private int viewTop;
	private int viewBottom;
	private int mouseX;
	private int mouseY;
	private Popup popup;
	private int popupX;
	private int popupY;
	private int popupW;
	private int popupH;

	public AutoScreen(Screen parent) {
		this(parent, Page.HOME);
	}

	public AutoScreen(Screen parent, Page page) {
		super(Component.literal("Auto"));
		this.parent = parent;
		this.page = page;
		for (Page p : Page.values()) {
			scroll.put(p, 0d);
		}
	}

	@Override
	public void onClose() {
		Screens.open(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return true;
	}

	// ------------------------------------------------------------------ rendering

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		g.fill(0, 0, width, height, Ui.BG);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		// While a popup is open, nothing underneath reacts to the mouse.
		this.mouseX = popup == null ? mouseX : -10000;
		this.mouseY = popup == null ? mouseY : -10000;
		hotspots.clear();

		UpdateManager m = AutoPreLaunch.manager();
		drawSidebar(g, m);
		int cx = SIDEBAR_W + PAD;
		int cw = width - cx - PAD;

		if (m == null) {
			g.text(font, "Auto failed to start. Check the game log for details.", cx, 24, Ui.RED, false);
			return;
		}

		drawHeader(g, m, cx, cw);

		viewTop = HEADER_H;
		viewBottom = height - 8;
		double maxScroll = Math.max(0, contentHeight - (viewBottom - viewTop));
		double s = Math.clamp(scroll.get(page), 0, maxScroll);
		scroll.put(page, s);

		g.enableScissor(cx - 2, viewTop, cx + cw + 2, viewBottom);
		int start = viewTop + 2 - (int) s;
		int end = switch (page) {
			case HOME -> drawHome(g, m, cx, start, cw);
			case UPDATES -> drawUpdates(g, m, cx, start, cw);
			case SETTINGS -> drawSettings(g, m, cx, start, cw);
		};
		g.disableScissor();
		contentHeight = end - start + 8;

		if (contentHeight > viewBottom - viewTop) {
			int track = viewBottom - viewTop;
			int thumb = Math.max(20, track * track / contentHeight);
			int ty = viewTop + (int) ((track - thumb) * (s / Math.max(1, contentHeight - track)));
			g.fill(width - 6, ty, width - 4, ty + thumb, 0x55FFFFFF);
		}
		// Fade the top edge of scrolled content under the header.
		if (s > 0) {
			g.fillGradient(cx - 2, viewTop, cx + cw + 2, viewTop + 6, 0xFF0D0F13, 0x000D0F13);
		}

		if (popup != null) {
			hotspots.clear();
			this.mouseX = mouseX;
			this.mouseY = mouseY;
			drawPopup(g);
		}

		// Hover feedback: clickable hotspots win over tooltip-only ones (e.g. a toggle inside a card).
		Hotspot hit = null;
		Hotspot tip = null;
		for (int i = hotspots.size() - 1; i >= 0; i--) {
			Hotspot h = hotspots.get(i);
			if (!h.contains(mouseX, mouseY)) {
				continue;
			}
			if (h.action() != null && hit == null) {
				hit = h;
			}
			if (tip == null) {
				tip = h;
			}
		}
		Hotspot shown = hit != null && hit.tooltip() != null ? hit : tip;
		if (hit != null) {
			g.requestCursor(CursorTypes.POINTING_HAND);
		}
		if (shown != null && shown.tooltip() != null && !shown.tooltip().isEmpty()) {
			List<FormattedCharSequence> lines = new ArrayList<>();
			for (String line : shown.tooltip()) {
				lines.addAll(font.split(Component.literal(line), 240));
			}
			g.setTooltipForNextFrame(font, lines, mouseX, mouseY);
		}
	}

	private void drawSidebar(GuiGraphicsExtractor g, UpdateManager m) {
		g.fill(0, 0, SIDEBAR_W, height, Ui.SIDEBAR);
		g.fill(SIDEBAR_W - 1, 0, SIDEBAR_W, height, Ui.BORDER);

		// Brand
		Ui.logo(g, 12, 12, 20);
		g.text(font, "Auto", 38, 13, Ui.TEXT, false);
		String version = FabricLoader.getInstance().getModContainer("auto")
				.map(c -> "v" + c.getMetadata().getVersion().getFriendlyString()).orElse("");
		g.text(font, version, 38, 23, Ui.FAINT, false);

		int y = 48;
		for (Page p : Page.values()) {
			boolean selected = p == page;
			boolean hovered = within(8, y, SIDEBAR_W - 16, 20);
			if (selected) {
				Ui.panel(g, 8, y, SIDEBAR_W - 16, 20, Ui.ACCENT_DIM);
				g.fill(8, y + 4, 10, y + 16, Ui.ACCENT);
			} else if (hovered) {
				Ui.panel(g, 8, y, SIDEBAR_W - 16, 20, Ui.SURFACE_HOVER);
			}
			g.text(font, p.title, 18, y + 6, selected ? Ui.TEXT : Ui.MUTED, false);
			int badge = m == null ? 0 : switch (p) {
				case UPDATES -> m.pending().size();
				case HOME -> (int) m.states().stream().filter(st -> st.status() == UpdateStatus.FAILED).count();
				default -> 0;
			};
			if (badge > 0) {
				String b = Integer.toString(badge);
				int bw = Math.max(12, font.width(b) + 6);
				int color = p == Page.HOME ? Ui.RED : Ui.GREEN;
				Ui.panel(g, SIDEBAR_W - 14 - bw, y + 5, bw, 11, color);
				g.text(font, b, SIDEBAR_W - 14 - bw + (bw - font.width(b)) / 2 + 1, y + 7, 0xFF0D0F13, false);
			}
			hotspots.add(new Hotspot(8, y, SIDEBAR_W - 16, 20, () -> page = p, null));
			y += 24;
		}

		int bottom = height - 12;
		g.text(font, "Minecraft " + (m == null ? "?" : m.minecraftVersion()), 12, bottom - 8, Ui.FAINT, false);
		bottom -= 20;

		int bw = SIDEBAR_W - 24;
		boolean doneHover = within(12, bottom - 16, bw, 16);
		Ui.panel(g, 12, bottom - 16, bw, 16, doneHover ? 0xFF2C3240 : 0xFF232833);
		g.centeredText(font, "Done", 12 + bw / 2, bottom - 12, Ui.TEXT);
		hotspots.add(new Hotspot(12, bottom - 16, bw, 16, this::onClose, null));
		bottom -= 22;

		if (m != null && !m.pending().isEmpty()) {
			boolean quitHover = within(12, bottom - 16, bw, 16);
			Ui.panel(g, 12, bottom - 16, bw, 16, quitHover ? 0xFF809DFF : Ui.ACCENT);
			g.centeredText(font, "Quit & apply", 12 + bw / 2, bottom - 12, 0xFFFFFFFF);
			hotspots.add(new Hotspot(12, bottom - 16, bw, 16, () -> minecraft.stop(), List.of(
					"Quit & apply updates",
					"Closes the game. Auto installs " + m.pending().size() + " downloaded update(s) right after it exits; then just start the game again.")));
		}
	}

	private void drawHeader(GuiGraphicsExtractor g, UpdateManager m, int cx, int cw) {
		g.pose().pushMatrix();
		g.pose().translate(cx, 18);
		g.pose().scale(1.5f, 1.5f);
		g.text(font, page.title, 0, 0, Ui.TEXT, false);
		g.pose().popMatrix();

		if (page != Page.SETTINGS) {
			boolean busy = m.isChecking();
			String label = busy ? "Checking" + ".".repeat((int) (System.currentTimeMillis() / 400 % 4)) : "Check for updates";
			int bw = Math.max(Ui.buttonWidth(font, "Check for updates"), Ui.buttonWidth(font, label));
			int bx = cx + cw - bw;
			boolean hover = !busy && within(bx, 16, bw, 16);
			Ui.panel(g, bx, 16, bw, 16, busy ? 0xFF1E222B : (hover ? 0xFF809DFF : Ui.ACCENT));
			g.centeredText(font, label, bx + bw / 2, 20, busy ? Ui.MUTED : 0xFFFFFFFF);
			String last = "Last checked " + Ui.timeAgo(m.lastCheck());
			if (!busy && m.lastCheck() > 0) {
				g.text(font, last, cx + cw - font.width(last), 36, Ui.FAINT, false);
			}
			hotspots.add(new Hotspot(bx, 16, bw, 16, busy ? null : m::checkAll, null));
		}
		g.fill(cx, HEADER_H - 4, cx + cw, HEADER_H - 3, Ui.BORDER);
	}

	// ------------------------------------------------------------------ Home

	private int drawHome(GuiGraphicsExtractor g, UpdateManager m, int x, int y, int w) {
		List<ModState> states = m.states();
		long upToDate = states.stream().filter(s -> s.status() == UpdateStatus.UP_TO_DATE).count();
		long working = states.stream().filter(s -> s.status() == UpdateStatus.DOWNLOADING || s.status() == UpdateStatus.CHECKING).count();

		int gap = 8;
		int tw = (w - gap * 2) / 3;
		stat(g, x, y, tw, Integer.toString(states.size()), "mods use Auto", Ui.TEXT);
		stat(g, x + tw + gap, y, tw, Integer.toString(m.pending().size()), "ready after restart", m.pending().isEmpty() ? Ui.TEXT : Ui.GREEN);
		stat(g, x + (tw + gap) * 2, y, tw, working > 0 ? Long.toString(working) : Long.toString(upToDate),
				working > 0 ? "working…" : "up to date", Ui.TEXT);
		y += 44 + 8;

		section(g, x, y, "INSTALLED MODS");
		y += 14;

		if (states.isEmpty()) {
			Ui.card(g, x, y, w, 58, Ui.SURFACE, Ui.BORDER);
			g.text(font, "No installed mods use Auto yet.", x + 12, y + 12, Ui.TEXT, false);
			g.text(font, Ui.ellipsize(font, "Mod authors opt in by adding a \"custom\": { \"auto\": … } block", w - 24), x + 12, y + 26, Ui.MUTED, false);
			g.text(font, Ui.ellipsize(font, "to their fabric.mod.json. See the README on GitHub.", w - 24), x + 12, y + 37, Ui.MUTED, false);
			return y + 58;
		}

		for (ModState st : states) {
			y = modCard(g, m, st, x, y, w) + 6;
		}
		return y;
	}

	private void stat(GuiGraphicsExtractor g, int x, int y, int w, String value, String label, int color) {
		Ui.card(g, x, y, w, 44, Ui.SURFACE, Ui.BORDER);
		g.pose().pushMatrix();
		g.pose().translate(x + 10, y + 9);
		g.pose().scale(1.5f, 1.5f);
		g.text(font, value, 0, 0, color, false);
		g.pose().popMatrix();
		g.text(font, Ui.ellipsize(font, label, w - 20), x + 10, y + 28, Ui.MUTED, false);
	}

	private void section(GuiGraphicsExtractor g, int x, int y, String label) {
		g.text(font, label, x, y, Ui.FAINT, false);
	}

	private int modCard(GuiGraphicsExtractor g, UpdateManager m, ModState st, int x, int y, int w) {
		int h = 36;
		boolean hovered = visible(y, h) && within(x, y, w, h);
		Ui.card(g, x, y, w, h, hovered ? Ui.SURFACE_HOVER : Ui.SURFACE, Ui.BORDER);
		modIcon(g, m, st.mod().id(), st.mod().name(), x + 8, y + 8, 20);

		// Right side: toggle (locked if the mod requires updates), then status chip and optional action.
		boolean enabled = m.isEnabled(st.mod());
		int toggleX = x + w - 30;
		int right;
		if (st.mod().required()) {
			int lockX = toggleX - 12;
			int hotW = toggleX + 22 - lockX + 3;
			boolean lockHover = within(lockX - 3, y + 9, hotW, 16);
			Ui.lock(g, lockX, y + 14, lockHover ? 0xFFFFD27A : Ui.AMBER);
			Ui.toggleLocked(g, toggleX, y + 13);
			addHotspot(lockX - 3, y + 9, hotW, 16, () -> showRequired(st.mod()),
					List.of("Updates required", st.mod().name() + " requires automatic updates. Click for details."));
			right = lockX - 10;
		} else {
			boolean toggleHover = within(toggleX - 2, y + 9, 24, 16);
			Ui.toggle(g, toggleX, y + 13, enabled, toggleHover);
			addHotspot(toggleX - 2, y + 9, 24, 16, () -> m.setEnabled(st.mod().id(), !enabled),
					List.of(enabled ? "Automatic updates on" : "Automatic updates off", "Click to turn " + (enabled ? "off" : "on") + " updates for " + st.mod().name()));
			right = toggleX - 10;
		}
		StatusLook look = look(st);
		int chipW = Ui.chip(g, font, right, y + 11, look.label, look.color);
		right -= chipW + 6;

		String action = switch (st.status()) {
			case AVAILABLE -> "Download";
			case FAILED -> "Retry";
			default -> null;
		};
		if (action != null) {
			int aw = Ui.buttonWidth(font, action);
			int ax = right - aw;
			boolean ah = within(ax, y + 10, aw, 16);
			Ui.button(g, font, ax, y + 10, action, st.status() == UpdateStatus.AVAILABLE, ah, true);
			Runnable run = st.status() == UpdateStatus.AVAILABLE ? () -> m.download(st.mod().id()) : m::checkAll;
			addHotspot(ax, y + 10, aw, 16, run, null);
			right = ax - 6;
		}

		// Left side: name and version line.
		int textX = x + 36;
		int textW = right - textX - 4;
		g.text(font, Ui.ellipsize(font, st.mod().name(), textW), textX, y + 8, Ui.TEXT, false);
		String sub = st.mod().id() + " · v" + st.mod().version();
		g.text(font, Ui.ellipsize(font, sub, textW), textX, y + 20, Ui.MUTED, false);
		String target = targetVersion(m, st);
		if (target != null) {
			int sw = font.width(sub);
			String arrow = "  →  v" + target;
			if (sw + font.width(arrow) <= textW) {
				g.text(font, arrow, textX + sw, y + 20, st.status() == UpdateStatus.READY ? Ui.GREEN : Ui.ACCENT, false);
			}
		}

		if (st.status() == UpdateStatus.DOWNLOADING) {
			Ui.progress(g, x + 1, y + h - 4, w - 2, st.progress(), Ui.ACCENT);
		}

		List<String> tip = new ArrayList<>();
		tip.add(st.mod().name() + " " + st.mod().version());
		if (st.message() != null) {
			tip.add(st.message());
		}
		if (st.remote() != null) {
			tip.add("Latest for Minecraft " + m.minecraftVersion() + ": " + st.remote().version());
			if (st.remote().changelog() != null && !st.remote().changelog().isBlank()) {
				tip.add("Changes: " + Ui.ellipsize(font, st.remote().changelog().replace('\n', ' '), 600));
			}
		}
		addHotspot(x, y, w, h, null, tip);
		return y + h;
	}

	private static String targetVersion(UpdateManager m, ModState st) {
		if (st.status() == UpdateStatus.READY) {
			return m.pending().stream().filter(p -> p.modId.equals(st.mod().id())).map(p -> p.toVersion).findFirst().orElse(null);
		}
		if ((st.status() == UpdateStatus.AVAILABLE || st.status() == UpdateStatus.DOWNLOADING) && st.remote() != null) {
			return st.remote().version();
		}
		return null;
	}

	private record StatusLook(String label, int color) {
	}

	private static StatusLook look(ModState st) {
		return switch (st.status()) {
			case UP_TO_DATE -> new StatusLook("Up to date", Ui.GREEN);
			case READY -> new StatusLook("Restart to apply", Ui.GREEN);
			case AVAILABLE -> new StatusLook("Update available", Ui.ACCENT);
			case DOWNLOADING -> {
				float p = st.progress();
				yield new StatusLook(p >= 0 ? "Downloading " + Math.round(p * 100) + "%" : "Downloading", Ui.BLUE);
			}
			case CHECKING -> new StatusLook("Checking", Ui.MUTED);
			case FAILED -> new StatusLook("Failed", Ui.RED);
			case NO_BUILD -> new StatusLook("No build", Ui.AMBER);
			case DISABLED -> new StatusLook("Off", Ui.FAINT);
			case NOT_UPDATABLE -> new StatusLook("Bundled", Ui.FAINT);
			case IDLE -> new StatusLook("Waiting", Ui.FAINT);
		};
	}

	// ------------------------------------------------------------------ Updates

	private int drawUpdates(GuiGraphicsExtractor g, UpdateManager m, int x, int y, int w) {
		List<PendingUpdate> pending = m.pending();
		section(g, x, y, "WAITING FOR RESTART  " + pending.size());
		y += 14;
		if (pending.isEmpty()) {
			Ui.card(g, x, y, w, 30, Ui.SURFACE, Ui.BORDER);
			g.text(font, Ui.ellipsize(font, "Yay! You're all up to date!", w - 24), x + 12, y + 11, Ui.MUTED, false);
			y += 30;
		} else {
			for (PendingUpdate p : pending) {
				y = pendingCard(g, m, p, x, y, w) + 6;
			}
			g.text(font, Ui.ellipsize(font, "These install automatically right after you close the game.", w), x, y + 2, Ui.FAINT, false);
			y += 12;
		}
		y += 14;

		List<HistoryEntry> history = m.history().snapshot();
		section(g, x, y, "RECENT ACTIVITY");
		if (!history.isEmpty()) {
			String clear = "Clear";
			int cwid = font.width(clear);
			boolean ch = within(x + w - cwid, y - 2, cwid, 12);
			g.text(font, clear, x + w - cwid, y, ch ? Ui.TEXT : Ui.MUTED, false);
			addHotspot(x + w - cwid - 2, y - 3, cwid + 4, 14, () -> m.history().clear(), List.of("Clear the activity log"));
		}
		y += 14;
		if (history.isEmpty()) {
			Ui.card(g, x, y, w, 30, Ui.SURFACE, Ui.BORDER);
			g.text(font, "No activity yet.", x + 12, y + 11, Ui.MUTED, false);
			return y + 30;
		}

		int rowH = 28;
		int boxH = history.size() * rowH + 4;
		Ui.card(g, x, y, w, boxH, Ui.SURFACE, Ui.BORDER);
		int ry = y + 2;
		for (int i = 0; i < history.size(); i++) {
			HistoryEntry e = history.get(i);
			if (i > 0) {
				g.fill(x + 10, ry, x + w - 10, ry + 1, Ui.BORDER);
			}
			if (visible(ry, rowH)) {
				historyRow(g, e, x, ry, w);
			}
			ry += rowH;
		}
		return y + boxH;
	}

	private int pendingCard(GuiGraphicsExtractor g, UpdateManager m, PendingUpdate p, int x, int y, int w) {
		int h = 42;
		boolean hovered = visible(y, h) && within(x, y, w, h);
		Ui.card(g, x, y, w, h, hovered ? Ui.SURFACE_HOVER : Ui.SURFACE, Ui.BORDER);
		modIcon(g, m, p.modId, p.modName == null ? p.modId : p.modName, x + 8, y + 11, 20);

		ManagedMod owner = m.mods().stream().filter(mod -> mod.id().equals(p.modId)).findFirst().orElse(null);
		boolean required = owner != null && owner.required();
		String cancel = required ? "Required" : "Cancel";
		int cwid = Ui.buttonWidth(font, cancel) + (required ? 11 : 0);
		int cx = x + w - 10 - cwid;
		boolean ch = within(cx, y + 13, cwid, 16);
		if (required) {
			Ui.panel(g, cx, y + 13, cwid, 16, ch ? 0xFF3A3222 : 0xFF2B2619);
			Ui.lock(g, cx + 7, y + 17, Ui.AMBER);
			g.text(font, cancel, cx + 18, y + 17, Ui.AMBER, false);
			addHotspot(cx, y + 13, cwid, 16, () -> showRequired(owner), List.of("This update can't be cancelled", "Click for details."));
		} else {
			Ui.button(g, font, cx, y + 13, cancel, false, ch, true);
			addHotspot(cx, y + 13, cwid, 16, () -> m.cancelPending(p.modId), List.of("Don't install this update", "The downloaded file is deleted. Auto may download it again on the next check."));
		}

		String when = "Downloaded " + Ui.timeAgo(p.stagedAt);
		int ww = font.width(when);
		int whenX = cx - 10 - ww;
		g.text(font, when, whenX, y + 17, Ui.FAINT, false);

		int tx = x + 36;
		int tw = whenX - tx - 8;
		g.text(font, Ui.ellipsize(font, p.modName == null ? p.modId : p.modName, tw), tx, y + 7, Ui.TEXT, false);
		String from = "v" + p.fromVersion;
		g.text(font, from, tx, y + 18, Ui.MUTED, false);
		g.text(font, "  →  v" + p.toVersion, tx + font.width(from), y + 18, Ui.GREEN, false);
		String notes = p.changelog == null || p.changelog.isBlank() ? "No changelog provided" : p.changelog.replace('\n', ' ');
		g.text(font, Ui.ellipsize(font, notes, tw), tx, y + 29, Ui.FAINT, false);
		if (p.changelog != null && !p.changelog.isBlank()) {
			addHotspot(x, y, w, h, null, List.of(p.modName + " " + p.toVersion, p.changelog));
		}
		return y + h;
	}

	private void historyRow(GuiGraphicsExtractor g, HistoryEntry e, int x, int y, int w) {
		StatusLook look = switch (e.kind) {
			case APPLIED -> new StatusLook("Applied", Ui.GREEN);
			case STAGED -> new StatusLook("Downloaded", Ui.BLUE);
			case FAILED -> new StatusLook("Failed", Ui.RED);
			case INSTALLED -> new StatusLook("Installed", Ui.ACCENT);
		};
		Ui.dot(g, x + 12, y + 8, look.color);
		g.text(font, look.label, x + 22, y + 6, look.color, false);
		int nx = x + 22 + 64;
		String time = Ui.timeAgo(e.time);
		int timeX = x + w - 12 - font.width(time);
		g.text(font, time, timeX, y + 6, Ui.FAINT, false);
		String name = e.modName == null ? e.modId : e.modName;
		String versions = e.toVersion == null ? "" : (e.fromVersion == null ? "v" + e.toVersion : "v" + e.fromVersion + " → v" + e.toVersion);
		String line = Ui.ellipsize(font, name, timeX - nx - 8 - font.width(versions) - 8);
		g.text(font, line, nx, y + 6, Ui.TEXT, false);
		g.text(font, versions, nx + font.width(line) + 8, y + 6, Ui.MUTED, false);
		String detail = e.kind == HistoryEntry.Kind.STAGED ? "Waiting for restart" + (e.message == null || e.message.isBlank() ? "" : " · " + e.message.replace('\n', ' '))
				: e.kind == HistoryEntry.Kind.APPLIED ? "Installed after restart" : e.message;
		if (detail != null) {
			g.text(font, Ui.ellipsize(font, detail, w - nx + x - 12), nx, y + 17, Ui.FAINT, false);
			if (e.message != null && font.width(detail) > w - nx + x - 12) {
				addHotspot(x, y, w, 28, null, List.of(name, e.message));
			}
		}
	}

	// ------------------------------------------------------------------ Settings

	private int drawSettings(GuiGraphicsExtractor g, UpdateManager m, int x, int y, int w) {
		AutoConfig c = m.config();
		section(g, x, y, "UPDATES");
		y += 14;
		y = toggleRow(g, x, y, w, "Check for updates automatically", "Look for new versions in the background at launch and while you play.",
				c.checkOnLaunch, v -> c.checkOnLaunch = v, c) + 6;
		y = toggleRow(g, x, y, w, "Download automatically", "Download new versions as soon as they're found. Otherwise click Download.",
				c.autoDownload, v -> c.autoDownload = v, c) + 6;
		y = toggleRow(g, x, y, w, "Only install verified downloads", "Require the update server to publish a SHA-256/512 hash, and check it.",
				c.requireHash, v -> c.requireHash = v, c) + 6;
		y += 10;

		section(g, x, y, "CONTROLS");
		y += 14;
		y = infoRow(g, x, y, w, "Open Auto: " + AutoKeys.OPEN.getTranslatedKeyMessage().getString(),
				"Change it in Options → Controls → Key Binds → Auto.", null, null) + 16;

		section(g, x, y, "ABOUT");
		y += 14;
		Path dir = AutoPreLaunch.autoDir();
		y = infoRow(g, x, y, w, "Data folder", ".auto (logs, staged downloads, backups)", "Open",
				dir == null ? null : () -> Desktop.openPath(dir)) + 6;
		y = infoRow(g, x, y, w, "Source code", "github.com/retracdev/automc", "Open",
				() -> Desktop.openUri(URI.create("https://github.com/retracdev/automc"))) + 6;
		return y;
	}

	private int toggleRow(GuiGraphicsExtractor g, int x, int y, int w, String title, String desc, boolean value,
			Consumer<Boolean> setter, AutoConfig config) {
		int h = 34;
		boolean hovered = visible(y, h) && within(x, y, w, h);
		Ui.card(g, x, y, w, h, hovered ? Ui.SURFACE_HOVER : Ui.SURFACE, Ui.BORDER);
		g.text(font, Ui.ellipsize(font, title, w - 60), x + 12, y + 8, Ui.TEXT, false);
		g.text(font, Ui.ellipsize(font, desc, w - 60), x + 12, y + 20, Ui.MUTED, false);
		Ui.toggle(g, x + w - 32, y + 12, value, hovered);
		addHotspot(x, y, w, h, () -> {
			setter.accept(!value);
			config.save();
		}, null);
		return y + h;
	}

	private int infoRow(GuiGraphicsExtractor g, int x, int y, int w, String title, String value, String action, Runnable run) {
		int h = 34;
		Ui.card(g, x, y, w, h, Ui.SURFACE, Ui.BORDER);
		int right = x + w - 10;
		if (action != null && run != null) {
			int bw = Ui.buttonWidth(font, action);
			boolean bh = within(right - bw, y + 9, bw, 16);
			Ui.button(g, font, right - bw, y + 9, action, false, bh, true);
			addHotspot(right - bw, y + 9, bw, 16, run, null);
			right -= bw + 8;
		}
		g.text(font, Ui.ellipsize(font, title, right - x - 20), x + 12, y + 8, Ui.TEXT, false);
		g.text(font, Ui.ellipsize(font, value, right - x - 20), x + 12, y + 20, Ui.MUTED, false);
		return y + h;
	}

	// ------------------------------------------------------------------ popup

	private void showRequired(ManagedMod mod) {
		List<String> body = new ArrayList<>();
		body.add(mod.name() + " requires automatic updates, so they can't be turned off or cancelled.");
		if (mod.requiredReason() != null) {
			body.add("\u201C" + mod.requiredReason() + "\u201D");
		}
		body.add("This is set by the mod's author. To stop updating it, remove the mod.");
		popup = new Popup("Updates required", body);
	}

	private void drawPopup(GuiGraphicsExtractor g) {
		g.nextStratum();
		g.fill(0, 0, width, height, 0xB0000000);

		popupW = Math.min(250, width - 32);
		int textW = popupW - 28;
		List<List<FormattedCharSequence>> paragraphs = new ArrayList<>();
		int lines = 0;
		for (String para : popup.paragraphs()) {
			List<FormattedCharSequence> split = font.split(Component.literal(para), textW);
			paragraphs.add(split);
			lines += split.size();
		}
		popupH = 14 + 12 + 10 + lines * 10 + (paragraphs.size() - 1) * 5 + 12 + 16 + 12;
		popupX = (width - popupW) / 2;
		popupY = (height - popupH) / 2;

		Ui.card(g, popupX, popupY, popupW, popupH, Ui.SURFACE, Ui.BORDER);
		g.fill(popupX + 1, popupY + 1, popupX + popupW - 1, popupY + 3, Ui.AMBER);
		Ui.lock(g, popupX + 14, popupY + 15, Ui.AMBER);
		g.text(font, popup.title(), popupX + 27, popupY + 15, Ui.TEXT, false);

		int ty = popupY + 14 + 12 + 10;
		for (int i = 0; i < paragraphs.size(); i++) {
			int color = i == 0 ? Ui.TEXT : Ui.MUTED;
			for (FormattedCharSequence line : paragraphs.get(i)) {
				g.text(font, line, popupX + 14, ty, color, false);
				ty += 10;
			}
			ty += 5;
		}

		String ok = "Got it";
		int bw = Math.max(60, Ui.buttonWidth(font, ok));
		int bx = popupX + popupW - 14 - bw;
		int by = popupY + popupH - 12 - 16;
		boolean hover = within(bx, by, bw, 16);
		Ui.panel(g, bx, by, bw, 16, hover ? 0xFF809DFF : Ui.ACCENT);
		g.centeredText(font, ok, bx + bw / 2, by + 4, 0xFFFFFFFF);
		hotspots.add(new Hotspot(bx, by, bw, 16, () -> popup = null, null));
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (popup != null) {
			boolean inside = event.x() >= popupX && event.x() < popupX + popupW && event.y() >= popupY && event.y() < popupY + popupH;
			if (!inside) {
				popup = null; // clicking outside dismisses it
				return true;
			}
		}
		// 26.x numbers mouse buttons from 1 (SDL), so compare with the named constant.
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			for (int i = hotspots.size() - 1; i >= 0; i--) {
				Hotspot h = hotspots.get(i);
				if (h.contains(event.x(), event.y()) && h.action() != null) {
					minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
					h.action().run();
					return true;
				}
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		if (popup != null) {
			return true;
		}
		if (mouseX > SIDEBAR_W) {
			scroll.put(page, scroll.get(page) - vertical * 18);
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (popup != null) {
			if (event.isEscape() || event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
				popup = null;
			}
			return true;
		}
		// The Auto key closes the screen again. Ctrl/Cmd+R: check now. 1/2/3: switch pages.
		if (AutoKeys.OPEN.matches(event)) {
			onClose();
			return true;
		}
		int key = event.key();
		if (key == InputConstants.KEY_R && event.hasControlDownWithQuirk() && AutoPreLaunch.manager() != null) {
			AutoPreLaunch.manager().checkAll();
			return true;
		}
		if (key >= InputConstants.KEY_1 && key <= InputConstants.KEY_3) {
			page = Page.values()[key - InputConstants.KEY_1];
			return true;
		}
		return super.keyPressed(event);
	}

	// ------------------------------------------------------------------ helpers

	/** Draws a mod's icon (remote icon.png, else its bundled icon), or a letter tile if it has none. */
	private void modIcon(GuiGraphicsExtractor g, UpdateManager m, String id, String name, int x, int y, int size) {
		ModIcons.Icon icon = ModIcons.get(m, id);
		if (icon == null) {
			Ui.monogram(g, font, x, y, size, id, name);
			return;
		}
		g.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, icon.texture(), x, y, 0, 0, size, size,
				icon.width(), icon.height(), icon.width(), icon.height());
	}

	private void addHotspot(int x, int y, int w, int h, Runnable action, List<String> tooltip) {
		// Clip to the scrolled viewport so off-screen content can't be clicked.
		int top = Math.max(y, viewTop);
		int bottom = Math.min(y + h, viewBottom);
		if (bottom <= top) {
			return;
		}
		hotspots.add(new Hotspot(x, top, w, bottom - top, action, tooltip));
	}

	private boolean visible(int y, int h) {
		return y + h > viewTop && y < viewBottom;
	}

	private boolean within(int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
