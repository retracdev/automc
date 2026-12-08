package io.github.retracdev.auto.client.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Opens and reads the current screen (Minecraft 26.1). */
public final class Screens {
	private Screens() {
	}

	public static Screen current() {
		return Minecraft.getInstance().screen;
	}

	public static void open(Screen screen) {
		Minecraft.getInstance().setScreen(screen);
	}
}
