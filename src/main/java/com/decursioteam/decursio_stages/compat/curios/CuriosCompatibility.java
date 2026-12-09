package com.decursioteam.decursio_stages.compat.curios;

import com.decursioteam.decursio_stages.DecursioStages;
import net.minecraftforge.fml.ModList;

public final class CuriosCompatibility {
    private static final String SUPPORTED_VERSION = "5.14.1+1.20.1";

    private CuriosCompatibility() {}

    public static void register() {
        ModList.get().getModContainerById("curios").ifPresent(mod -> {
            String version = mod.getModInfo().getVersion().toString();
            if (!SUPPORTED_VERSION.equals(version)) {
                DecursioStages.LOGGER.warn("Curios equipment restrictions disabled: installed {}, supported {}",
                        version, SUPPORTED_VERSION);
                return;
            }

            var compatibility = new CuriosCompatibility();
            compatibility.run(() -> {
                CuriosAdapter.register(compatibility);
                DecursioStages.LOGGER.info("Curios equipment restrictions enabled for Curios {}", version);
            });
        });
    }

    private volatile boolean disabled;

    void run(Runnable action) {
        if (disabled) return;
        try {
            action.run();
        } catch (LinkageError | RuntimeException exception) {
            disabled = true;
            DecursioStages.LOGGER.warn("Curios equipment restrictions disabled after an integration failure with Curios "
                    + SUPPORTED_VERSION, exception);
        }
    }
}
