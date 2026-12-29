package dev.rifts.mod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record VisualPayload(int gray, int purple) implements CustomPacketPayload {
    public static final Type<VisualPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("rifts", "visual"));
    public static final StreamCodec<FriendlyByteBuf, VisualPayload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> { buf.writeByte(p.gray()); buf.writeByte(p.purple()); },
            buf -> new VisualPayload(buf.readUnsignedByte(), buf.readUnsignedByte()));

    @Override
    public Type<VisualPayload> type() { return TYPE; }
}
