package io.github.retracdev.auto.client.gui;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Drawing primitives and the colour palette for Auto's custom interface. */
public final class Ui {
	// Palette (ARGB)
	public static final int BG = 0xFF0D0F13;
	public static final int SIDEBAR = 0xFF13161C;
	public static final int SURFACE = 0xFF191D25;
	public static final int SURFACE_HOVER = 0xFF20252F;
	public static final int BORDER = 0xFF252A35;
	public static final int TEXT = 0xFFE8EBF1;
	public static final int MUTED = 0xFF8B93A5;
	public static final int FAINT = 0xFF5A6273;
	public static final int ACCENT = 0xFF6C8CFF;
	public static final int ACCENT_DIM = 0xFF2A3560;
	public static final int GREEN = 0xFF3FD68E;
	public static final int AMBER = 0xFFF4B740;
	public static final int RED = 0xFFFF5D6C;
	public static final int BLUE = 0xFF58B4FF;

	/** Auto's logo (64x64), drawn scaled. */
	public static final Identifier LOGO = Identifier.fromNamespaceAndPath("auto", "textures/gui/icon.png");

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault());

	private Ui() {
	}

	/** Draws the Auto logo at {@code size}x{@code size}. */
	public static void logo(GuiGraphicsExtractor g, int x, int y, int size) {
		g.blit(RenderPipelines.GUI_TEXTURED, LOGO, x, y, 0, 0, size, size, 64, 64, 64, 64);
	}

	/** Rectangle with 1px-cut corners, which reads as slightly rounded at GUI scale. */
	public static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
		if (w <= 2 || h <= 2) {
			g.fill(x, y, x + w, y + h, color);
			return;
		}
		g.fill(x + 1, y, x + w - 1, y + h, color);
		g.fill(x, y + 1, x + 1, y + h - 1, color);
		g.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
	}

	/** Panel with a 1px border. */
	public static void card(GuiGraphicsExtractor g, int x, int y, int w, int h, int fill, int border) {
		panel(g, x, y, w, h, border);
		panel(g, x + 1, y + 1, w - 2, h - 2, fill);
	}

	/** Small filled "dot" (3x3 with cut corners). */
	public static void dot(GuiGraphicsExtractor g, int x, int y, int color) {
		g.fill(x + 1, y, x + 3, y + 4, color);
		g.fill(x, y + 1, x + 4, y + 3, color);
	}

	/** A pill-shaped status label; returns its width. Draws right-aligned to {@code right}. */
	public static int chip(GuiGraphicsExtractor g, Font font, int right, int y, String label, int color) {
		int w = font.width(label) + 16;
		int x = right - w;
		panel(g, x, y, w, 14, withAlpha(color, 0x26));
		dot(g, x + 5, y + 5, color);
		g.text(font, label, x + 12, y + 3, color, false);
		return w;
	}

	/** iOS-style toggle switch, 20x10. */
	public static void toggle(GuiGraphicsExtractor g, int x, int y, boolean on, boolean hovered) {
		int track = on ? ACCENT : (hovered ? 0xFF3A4150 : 0xFF2D333F);
		panel(g, x, y, 20, 10, track);
		int knobX = on ? x + 11 : x + 1;
		panel(g, knobX, y + 1, 8, 8, 0xFFFFFFFF);
	}

	/** Toggle that is permanently on and can't be changed (muted colours). */
	public static void toggleLocked(GuiGraphicsExtractor g, int x, int y) {
		panel(g, x, y, 20, 10, 0xFF3E4A70);
		panel(g, x + 11, y + 1, 8, 8, 0xFFB8C2DC);
	}

	private static final String[] LOCK = {
			"..###..",
			".#...#.",
			".#...#.",
			"#######",
			"###.###",
			"###.###",
			"#######",
	};

	/** 7x7 pixel-art padlock. */
	public static void lock(GuiGraphicsExtractor g, int x, int y, int color) {
		for (int row = 0; row < LOCK.length; row++) {
			String line = LOCK[row];
			int start = -1;
			for (int col = 0; col <= line.length(); col++) {
				boolean on = col < line.length() && line.charAt(col) == '#';
				if (on && start < 0) {
					start = col;
				} else if (!on && start >= 0) {
					g.fill(x + start, y + row, x + col, y + row + 1, color);
					start = -1;
				}
			}
		}
	}

	/** Horizontal progress bar; {@code progress < 0} draws an indeterminate animation. */
	public static void progress(GuiGraphicsExtractor g, int x, int y, int w, float progress, int color) {
		g.fill(x, y, x + w, y + 3, 0xFF2A303C);
		if (progress < 0) {
			int seg = Math.max(10, w / 4);
			int t = (int) ((System.currentTimeMillis() / 8) % (w + seg));
			int a = Math.max(x, x + t - seg);
			int b = Math.min(x + w, x + t);
			if (b > a) {
				g.fill(a, y, b, y + 3, color);
			}
		} else {
			g.fill(x, y, x + Math.round(w * Math.min(1f, progress)), y + 3, color);
		}
	}

	/** Text button; returns its width. {@code primary} uses the accent colour. */
	public static int button(GuiGraphicsExtractor g, Font font, int x, int y, String label, boolean primary, boolean hovered, boolean enabled) {
		int w = font.width(label) + 16;
		int fill;
		int text;
		if (!enabled) {
			fill = 0xFF1E222B;
			text = FAINT;
		} else if (primary) {
			fill = hovered ? 0xFF809DFF : ACCENT;
			text = 0xFFFFFFFF;
		} else {
			fill = hovered ? 0xFF2C3240 : 0xFF232833;
			text = TEXT;
		}
		panel(g, x, y, w, 16, fill);
		g.text(font, label, x + 8, y + 4, text, false);
		return w;
	}

	public static int buttonWidth(Font font, String label) {
		return font.width(label) + 16;
	}

	/** Square tile with the first letter of a name, coloured by a stable hash of the id. */
	public static void monogram(GuiGraphicsExtractor g, Font font, int x, int y, int size, String id, String name) {
		int hue = Math.floorMod(id.hashCode(), 360);
		int color = hsv(hue / 360f, 0.55f, 0.85f);
		panel(g, x, y, size, size, withAlpha(color, 0x33));
		String letter = name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase();
		g.text(font, letter, x + (size - font.width(letter)) / 2 + 1, y + (size - 8) / 2 + 1, color, false);
	}

	public static String ellipsize(Font font, String text, int maxWidth) {
		if (text == null) {
			return "";
		}
		if (font.width(text) <= maxWidth) {
			return text;
		}
		return font.plainSubstrByWidth(text, Math.max(0, maxWidth - font.width("…"))) + "…";
	}

	public static String timeAgo(long epochMillis) {
		if (epochMillis <= 0) {
			return "never";
		}
		long s = Math.max(0, (System.currentTimeMillis() - epochMillis) / 1000);
		if (s < 45) {
			return "just now";
		}
		if (s < 3600) {
			return (s / 60 == 0 ? 1 : s / 60) + "m ago";
		}
		if (s < 86400) {
			return (s / 3600) + "h ago";
		}
		if (s < 7 * 86400) {
			return (s / 86400) + "d ago";
		}
		return DATE.format(Instant.ofEpochMilli(epochMillis));
	}

	public static int withAlpha(int argb, int alpha) {
		return (alpha << 24) | (argb & 0x00FFFFFF);
	}

	static int hsv(float h, float s, float v) {
		// Avoid java.awt here: touching AWT next to GLFW is unsafe on macOS.
		float c = v * s;
		float hp = (h * 6f) % 6f;
		float x = c * (1 - Math.abs(hp % 2 - 1));
		float r = 0, gr = 0, b = 0;
		switch ((int) hp) {
			case 0 -> { r = c; gr = x; }
			case 1 -> { r = x; gr = c; }
			case 2 -> { gr = c; b = x; }
			case 3 -> { gr = x; b = c; }
			case 4 -> { r = x; b = c; }
			default -> { r = c; b = x; }
		}
		float m = v - c;
		return 0xFF000000 | (Math.round((r + m) * 255) << 16) | (Math.round((gr + m) * 255) << 8) | Math.round((b + m) * 255);
	}
}
