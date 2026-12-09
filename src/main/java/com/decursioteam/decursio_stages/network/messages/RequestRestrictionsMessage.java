package com.decursioteam.decursio_stages.network.messages;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record RequestRestrictionsMessage() implements CustomPacketPayload {
    public static final Type<RequestRestrictionsMessage> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("decursio_stages", "requestrestrictions"));
    @Override
    public Type<RequestRestrictionsMessage> type() { return TYPE; }
}
