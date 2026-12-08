package io.github.retracdev.auto.client.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Opens and reads the current screen (Minecraft 26.2). */
public final class Screens {
	private Screens() {
	}

	public static Screen current() {
		return Minecraft.getInstance().gui.screen();
	}

	public static void open(Screen screen) {
		Minecraft.getInstance().gui.setScreen(screen);
	}
}
