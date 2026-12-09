package io.github.retracdev.auto.client.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Screen render hooks (Minecraft 26.2), mouse + partial tick still get passed in. */
public abstract class ScreenBase extends Screen {
	protected ScreenBase(Component title) {
		super(title);
	}

	protected abstract void drawBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick);

	protected abstract void draw(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick);

	// vanilla widgets
	protected void drawWidgets(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		drawBackground(g, mouseX, mouseY, partialTick);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		draw(g, mouseX, mouseY, partialTick);
	}
}
