package com.phonemod;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;

public class PhoneClient implements ClientModInitializer {
    private static KeyMapping open;

    @Override public void onInitializeClient() {
        Phone.load();
        // Key category API changed in 1.21.9+. If this line fails, check KeyMapping.Category in your version.
        open = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phonemod.open", InputConstants.Type.KEYBOARD, InputConstants.KEY_P, KeyMapping.Category.MISC));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            Phone.tick(mc);
            while (open.consumeClick()) if (mc.gui.screen() == null && mc.level != null) mc.gui.setScreen(new PhoneScreen());
        });
    }
}
