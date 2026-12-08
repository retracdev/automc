package io.github.retracdev.auto.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.github.retracdev.auto.client.AutoKeys;
import io.github.retracdev.auto.client.compat.Screens;
import net.minecraft.client.Minecraft;

/** Opens Auto when its key is pressed in-game (no screen open). */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Inject(method = "handleKeybinds", at = @At("HEAD"))
	private void auto$handleKeys(CallbackInfo ci) {
		while (AutoKeys.OPEN.consumeClick()) {
			if (Screens.current() == null) {
				AutoKeys.open(null);
			}
		}
	}
}
