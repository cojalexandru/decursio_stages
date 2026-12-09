package com.decursioteam.decursio_stages.client;

import com.decursioteam.decursio_stages.datagen.RestrictionsData;
import com.decursioteam.decursio_stages.events.RestrictionsChangedEvent;
import com.decursioteam.decursio_stages.events.SyncStagesEvent;
import com.decursioteam.decursio_stages.utils.StageUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RecipesUpdatedEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.TickEvent;

import java.util.*;
import java.util.function.*;

public final class RecipeViewerUpdates<T> {
    private final Supplier<? extends Collection<T>> catalog;
    private final Function<T, ItemStack> item;
    private final Function<T, Fluid> fluid;
    private final Consumer<List<T>> show;
    private final Consumer<List<T>> hide;
    private final BooleanSupplier ready;
    private final Set<String> changed = new HashSet<>();
    private IngredientVisibility<T> visibility;
    private IntSupplier catalogSize;
    private int previousSize = -1;
    private boolean pending = true;
    private boolean rebuild = true;
    private boolean invalidateAll;
    private boolean stageDirty = true;

    public RecipeViewerUpdates(Supplier<? extends Collection<T>> catalog, Function<T, ItemStack> item, Function<T, Fluid> fluid,
                               Consumer<List<T>> show, Consumer<List<T>> hide, BooleanSupplier ready) {
        this.catalog = catalog;
        this.item = item;
        this.fluid = fluid;
        this.show = show;
        this.hide = hide;
        this.ready = ready;
        MinecraftForge.EVENT_BUS.addListener((SyncStagesEvent event) -> onClient(() -> {
            pending = true;
            stageDirty = true;
        }));
        MinecraftForge.EVENT_BUS.addListener((RestrictionsChangedEvent event) -> onClient(() -> {
            changed.addAll(event.changed());
            pending = true;
            stageDirty |= event.full();
        }));
        MinecraftForge.EVENT_BUS.addListener((RecipesUpdatedEvent event) -> onClient(() -> {
            rebuild = true;
            pending = true;
        }));
        MinecraftForge.EVENT_BUS.addListener((TagsUpdatedEvent event) -> onClient(() -> {
            invalidateAll = true;
            pending = true;
        }));
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) tick();
        });
        MinecraftForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> onClient(() -> {
            if (visibility != null && ready.getAsBoolean()) visibility.restore();
            visibility = null;
            changed.clear();
            pending = true;
            rebuild = true;
        }));
    }

    public void trackCatalogSize(IntSupplier size) { catalogSize = size; }
    private static void onClient(Runnable work) { Minecraft.getInstance().execute(work); }
    public void catalogChanged() {
        onClient(() -> {
            pending = true;
            rebuild = true;
        });
    }

    public void runtimeChanged() {
        onClient(() -> {
            visibility = null;
            previousSize = -1;
            pending = true;
            rebuild = true;
        });
    }

    private void tick() {
        var player = Minecraft.getInstance().player;
        if (player == null || !ready.getAsBoolean()) return;
        if (catalogSize != null) {
            int size = catalogSize.getAsInt();
            if (size != previousSize) {
                previousSize = size;
                pending = true;
                rebuild = true;
            }
        }
        if (!pending) return;
        var data = StageUtil.getPlayerData(player);
        if (data == null) return;
        if (visibility == null || rebuild) {
            if (visibility != null) visibility.restore();
            visibility = new IngredientVisibility<>(catalog.get(), item, fluid, show, hide);
            stageDirty = true;
        }
        visibility.update(RestrictionsData.getRegistry(), data::hasStage, Set.copyOf(changed), invalidateAll, stageDirty);
        changed.clear();
        pending = false;
        rebuild = false;
        invalidateAll = false;
        stageDirty = false;
    }
}
