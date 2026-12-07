package dev.multitool.pvsoundpad;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import su.plo.voice.api.addon.AddonInitializer;
import su.plo.voice.api.addon.InjectPlasmoVoice;
import su.plo.voice.api.addon.annotation.Addon;
import su.plo.voice.api.client.PlasmoVoiceClient;
import su.plo.voice.api.client.event.audio.capture.AudioCaptureEvent;
import su.plo.voice.api.client.event.connection.VoicePlayerDisconnectedEvent;
import su.plo.voice.api.event.EventSubscribe;

@Addon(
        id = "pv-soundpad",
        name = "PV Soundpad",
        version = SoundpadAddon.VERSION,
        authors = {"MultiTool"}
)
public final class SoundpadAddon implements ClientModInitializer, AddonInitializer {

    public static final String VERSION = "1.8.0";
    public static final Logger LOGGER = LoggerFactory.getLogger("pv-soundpad");

    private static final int SOUND_SLOTS = 9;

    /** Own section in Options → Controls, rendered from "key.category.pv-soundpad.soundpad". */
    private static final KeyMapping.Category CATEGORY = createCategory();

    @InjectPlasmoVoice
    private PlasmoVoiceClient client;

    private volatile SoundPad pad;

    @Override
    public void onInitializeClient() {
        PlasmoVoiceClient.getAddonsLoader().load(this);
        registerKeys();
    }

    /**
     * All soundpad bindings are ordinary Minecraft key bindings in their own
     * "Soundpad" section of Controls, so nothing is added to the Plasmo Voice hotkey list.
     */
    private static KeyMapping.Category createCategory() {
        try {
            return KeyMapping.Category.register(Identifier.fromNamespaceAndPath("pv-soundpad", "soundpad"));
        } catch (Throwable t) {
            LOGGER.warn("Failed to register the soundpad key category, using Misc", t);
            return KeyMapping.Category.MISC;
        }
    }

    private void registerKeys() {
        try {
            KeyMapping menuKey = KeyMappingHelper.registerKeyMapping(
                    new KeyMapping("key.pv-soundpad.menu", 296, CATEGORY)
            );
            KeyMapping stopKey = KeyMappingHelper.registerKeyMapping(
                    new KeyMapping("key.pv-soundpad.stop", 298, CATEGORY)
            );
            KeyMapping reloadKey = KeyMappingHelper.registerKeyMapping(
                    new KeyMapping("key.pv-soundpad.reload", 297, CATEGORY)
            );

            KeyMapping[] slotKeys = new KeyMapping[SOUND_SLOTS];
            for (int i = 0; i < SOUND_SLOTS; i++) {
                slotKeys[i] = KeyMappingHelper.registerKeyMapping(
                        new KeyMapping("key.pv-soundpad.slot." + (i + 1), 49 + i, CATEGORY)
                );
            }

            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                SoundPad p = pad;
                if (p == null) return;

                while (menuKey.consumeClick()) {
                    p.openMenu();
                }
                while (stopKey.consumeClick()) {
                    p.stopAll();
                }
                while (reloadKey.consumeClick()) {
                    if (!p.isLoading()) p.reloadAsync();
                }

                boolean shift = InputConstants.isKeyDown(340)
                        || InputConstants.isKeyDown(344);

                for (int i = 0; i < slotKeys.length; i++) {
                    while (slotKeys[i].consumeClick()) {
                        // Number keys 1–9 are shared with the hotbar, so they only fire with
                        // Shift held. A slot the player rebound themselves fires immediately.
                        if (!slotKeys[i].isDefault() || shift) {
                            p.play(i);
                        }
                    }
                }
            });
        } catch (Throwable t) {
            LOGGER.error("Failed to register soundpad key bindings", t);
        }
    }

    @Override
    public void onAddonInitialize() {
        try {
            pad = new SoundPad(client);
            pad.init();
        } catch (Throwable t) {
            LOGGER.error("Failed to initialize the soundpad", t);
        }
    }

    @Override
    public void onAddonShutdown() {
        SoundPad p = pad;
        if (p != null) p.shutdown();
    }

    @EventSubscribe
    public void onAudioCapture(AudioCaptureEvent event) {
        SoundPad p = pad;
        if (p != null) p.onCapture(event);
    }

    @EventSubscribe
    public void onDisconnected(VoicePlayerDisconnectedEvent event) {
        SoundPad p = pad;
        if (p != null) p.reset();
    }
}
