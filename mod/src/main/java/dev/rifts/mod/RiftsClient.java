package dev.rifts.mod;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Серая пелена и фиолетовое свечение по краям экрана. */
public class RiftsClient implements ClientModInitializer {
    private float gray, purple, grayTarget, purpleTarget;

    @Override
    public void onInitializeClient() {
        PayloadTypeRegistry.clientboundPlay().register(VisualPayload.TYPE, VisualPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(VisualPayload.TYPE, (payload, context) -> {
            grayTarget = payload.gray();
            purpleTarget = payload.purple();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> gray = purple = grayTarget = purpleTarget = 0);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            gray += (grayTarget - gray) * 0.1f;
            purple += (purpleTarget - purple) * 0.1f;
        });
        HudElementRegistry.addFirst(Identifier.fromNamespaceAndPath("rifts", "overlay"),
                (graphics, delta) -> draw(graphics));
    }

    private void draw(GuiGraphicsExtractor g) {
        int w = g.guiWidth(), h = g.guiHeight();
        if (gray > 1) g.fill(0, 0, w, h, ((int) gray << 24) | 0x808080);
        if (purple <= 1) return;
        int bands = 16, size = Math.max(2, h / 80);
        for (int i = 0; i < bands; i++) {
            int color = ((int) (purple * 0.6f * (bands - i) / bands) << 24) | 0xB070FF;
            int a = i * size, b = a + size;
            g.fill(a, a, w - a, b, color);
            g.fill(a, h - b, w - a, h - a, color);
            g.fill(a, b, b, h - b, color);
            g.fill(w - b, b, w - a, h - b, color);
        }
    }
}
