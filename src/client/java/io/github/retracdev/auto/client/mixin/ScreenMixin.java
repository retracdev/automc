package io.github.retracdev.auto.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import io.github.retracdev.auto.client.AutoKeys;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;

/** Lets the Auto key work on the title screen and the pause menu, where key bindings don't fire. */
@Mixin(Screen.class)
public abstract class ScreenMixin {
	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
	private void auto$openFromMenus(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		Screen self = (Screen) (Object) this;
		if ((self instanceof TitleScreen || self instanceof PauseScreen) && AutoKeys.OPEN.matches(event)) {
			AutoKeys.open(self);
			cir.setReturnValue(true);
		}
	}
}
