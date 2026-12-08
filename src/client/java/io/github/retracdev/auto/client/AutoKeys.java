package io.github.retracdev.auto.client;

import com.mojang.blaze3d.platform.InputConstants;

import io.github.retracdev.auto.client.compat.Screens;
import io.github.retracdev.auto.client.gui.AutoScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;

/**
 * Auto's key binding ("Open Auto", default U). It shows up under its own "Auto" category in
 * Options → Controls → Key Binds and can be rebound there like any vanilla key.
 */
public final class AutoKeys {
	public static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("auto", "auto"));
	public static final KeyMapping OPEN = new KeyMapping("key.auto.open", InputConstants.KEY_U, CATEGORY);

	private AutoKeys() {
	}

	/** Opens Auto on top of {@code parent} (null = in-game). */
	public static void open(Screen parent) {
		Screens.open(new AutoScreen(parent));
	}
}
