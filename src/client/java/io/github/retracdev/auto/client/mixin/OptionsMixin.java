package io.github.retracdev.auto.client.mixin;

import java.util.Arrays;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.github.retracdev.auto.client.AutoKeys;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;

/** Adds Auto's key binding to the options so it is saved and listed in the Controls screen. */
@Mixin(Options.class)
public abstract class OptionsMixin {
	@Shadow
	@Final
	@Mutable
	public KeyMapping[] keyMappings;

	@Inject(method = "load", at = @At("HEAD"))
	private void auto$registerKeys(CallbackInfo ci) {
		for (KeyMapping k : keyMappings) {
			if (k == AutoKeys.OPEN) {
				return;
			}
		}
		KeyMapping[] extended = Arrays.copyOf(keyMappings, keyMappings.length + 1);
		extended[keyMappings.length] = AutoKeys.OPEN;
		keyMappings = extended;
	}
}
