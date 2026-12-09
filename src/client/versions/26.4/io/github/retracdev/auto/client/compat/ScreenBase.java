package io.github.retracdev.auto.client.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Screen render hooks (Minecraft 26.4). mouse + partial tick live on the extractor now */
public abstract class ScreenBase extends Screen {
	protected ScreenBase(Component title) {
		super(title);
	}

	protected abstract void drawBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick);

	protected abstract void draw(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick);

	// vanilla widgets
	protected void drawWidgets(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g) {
		drawBackground(g, g.mouseX(), g.mouseY(), g.partialTicks());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		draw(g, g.mouseX(), g.mouseY(), g.partialTicks());
	}
}
