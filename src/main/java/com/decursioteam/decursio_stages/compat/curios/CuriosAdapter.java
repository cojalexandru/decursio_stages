package com.decursioteam.decursio_stages.compat.curios;

import com.decursioteam.decursio_stages.events.ContainerEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.event.TickEvent;
import top.theillusivec4.curios.api.CuriosApi;
import top.theillusivec4.curios.api.event.CurioEquipEvent;
import net.minecraftforge.eventbus.api.Event;

import static com.decursioteam.decursio_stages.utils.Utils.dropItemStack;

final class CuriosAdapter {
    private CuriosAdapter() {}

    static void register(CuriosCompatibility compatibility) {
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, (CurioEquipEvent event) -> compatibility.run(() -> {
            if (event.getEntity() instanceof ServerPlayer player && !event.getSlotContext().cosmetic()
                    && ContainerEvents.isEquipmentRestricted(player, event.getStack())) {
                event.setResult(Event.Result.DENY);
            }
        }));
        MinecraftForge.EVENT_BUS.addListener((TickEvent.PlayerTickEvent event) -> compatibility.run(() -> {
            if (event.phase == TickEvent.Phase.END && event.player instanceof ServerPlayer player && player.tickCount % 20 == 0) {
                checkEquippedItems(player);
            }
        }));
    }

    private static void checkEquippedItems(ServerPlayer player) {
        CuriosApi.getCuriosInventory(player).ifPresent(inventory -> {
            for (var entry : inventory.getCurios().entrySet()) {
                var stacks = entry.getValue().getStacks();
                for (int slot = 0; slot < stacks.getSlots(); slot++) {
                    ItemStack stack = stacks.getStackInSlot(slot);
                    if (!ContainerEvents.isEquipmentRestricted(player, stack)) continue;

                    if (stacks.getStackInSlot(slot) != stack) continue;

                    ItemStack removed = stack.copy();
                    try {
                        stacks.setStackInSlot(slot, ItemStack.EMPTY);
                        if (!stacks.getStackInSlot(slot).isEmpty()) {
                            throw new IllegalStateException("Curios slot remained occupied after removal");
                        }
                    } catch (RuntimeException | LinkageError exception) {
                        throw new IllegalStateException("Could not clear Curios slot " + entry.getKey() + "[" + slot
                                + "] for player " + player.getUUID(), exception);
                    }
                    dropItemStack(player, removed);
                }
            }
        });
    }
}
