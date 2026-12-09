package io.github.retracdev.auto.client.compat;

import java.io.IOException;

import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

/** Small drawing/texture/sound bits that moved around between versions (Minecraft 26.3). */
public final class Gui {
	private Gui() {
	}

	/** draws a whole texture scaled to size x size */
	public static void blit(GuiGraphicsExtractor g, Identifier texture, int x, int y, int size, int texWidth, int texHeight) {
		g.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 0, 0, size, size, texWidth, texHeight, texWidth, texHeight);
	}

	public static void clickSound() {
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
	}

	public static void registerImage(Identifier id, byte[] png) throws IOException {
		Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(id::toString, NativeImage.read(png)));
	}
}
