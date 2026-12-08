package io.github.retracdev.auto.client.compat;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import com.terraformersmc.modmenu.api.UpdateChannel;
import com.terraformersmc.modmenu.api.UpdateChecker;
import com.terraformersmc.modmenu.api.UpdateInfo;

import io.github.retracdev.auto.AutoPreLaunch;
import io.github.retracdev.auto.client.gui.AutoScreen;
import io.github.retracdev.auto.core.ManagedMod;
import io.github.retracdev.auto.core.ModState;
import io.github.retracdev.auto.core.UpdateManager;
import io.github.retracdev.auto.core.UpdateStatus;
import net.minecraft.network.chat.Component;

/**
 * Optional Mod Menu integration: Auto's config button opens the Auto screen, and every mod managed
 * by Auto gets Mod Menu's "update available" badge driven by Auto's checks.
 */
public final class ModMenuIntegration implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return AutoScreen::new;
	}

	@Override
	public Map<String, UpdateChecker> getProvidedUpdateCheckers() {
		UpdateManager m = AutoPreLaunch.manager();
		Map<String, UpdateChecker> out = new LinkedHashMap<>();
		if (m == null) {
			return out;
		}
		for (ManagedMod mod : m.mods()) {
			out.put(mod.id(), () -> {
				waitForCheck(m);
				Optional<ModState> st = m.state(mod.id());
				if (st.isEmpty()) {
					return null;
				}
				UpdateStatus s = st.get().status();
				boolean available = s == UpdateStatus.AVAILABLE || s == UpdateStatus.DOWNLOADING || s == UpdateStatus.READY;
				String version = st.get().remote() == null ? "" : st.get().remote().version();
				return new UpdateInfo() {
					@Override
					public boolean isUpdateAvailable() {
						return available;
					}

					@Override
					public Component getUpdateMessage() {
						return Component.literal(s == UpdateStatus.READY
								? "Auto downloaded " + version + "; restart to apply"
								: "Auto is updating to " + version);
					}

					@Override
					public String getDownloadLink() {
						return null;
					}

					@Override
					public UpdateChannel getUpdateChannel() {
						return UpdateChannel.RELEASE;
					}
				};
			});
		}
		return out;
	}

	/** Mod Menu calls checkers on its own worker threads; wait (bounded) for Auto's check. */
	private static void waitForCheck(UpdateManager m) {
		long deadline = System.currentTimeMillis() + 30_000;
		while (m.isChecking() && System.currentTimeMillis() < deadline) {
			try {
				Thread.sleep(250);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}
}
