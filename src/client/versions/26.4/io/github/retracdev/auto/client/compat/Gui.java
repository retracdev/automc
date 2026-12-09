package io.github.retracdev.auto.client.compat;

import java.io.IOException;

import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureProvider2d;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.sounds.SoundEvents;

/** Small drawing/texture/sound bits that moved around between versions (Minecraft 26.4). */
public final class Gui {
	private Gui() {
	}

	/** draws a whole texture scaled to size x size */
	public static void blit(GuiGraphicsExtractor g, Identifier texture, int x, int y, int size, int texWidth, int texHeight) {
		g.blit(GuiPipeline.TEXTURED, texture, x, y, 0, 0, size, size, texWidth, texHeight, texWidth, texHeight);
	}

	public static void clickSound() {
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK));
	}

	public static void registerImage(Identifier id, byte[] png) throws IOException {
		NativeImage.read(png).close(); // fail here on a bad png instead of later in the texture manager
		Minecraft.getInstance().getTextureManager().registerProvider(id, new PngProvider(png));
	}

	// no DynamicTexture in 26.4. keep the bytes so the image can be decoded again on a resource reload
	private static final class PngProvider extends TextureProvider2d {
		private final byte[] png;

		PngProvider(byte[] png) {
			this.png = png;
		}

		@Override
		public TextureContents prepareState(ResourceManager resources, Identifier id) throws IOException {
			return new TextureContents(NativeImage.read(png), null);
		}
	}
}
