package dev.multitool.pvsoundpad;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * Volume slider: 0–200 %, the value lives in {@link SoundPad} and is persisted
 * when the drag ends instead of on every pixel.
 */
final class VolumeSlider extends AbstractSliderButton {

    private final SoundPad pad;

    VolumeSlider(int x, int y, int width, int height, SoundPad pad) {
        super(x, y, width, height, Component.empty(), pad.volume() / SoundPad.MAX_VOLUME);
        this.pad = pad;
        updateMessage();
    }

    @Override
    protected void updateMessage() {
        setMessage(Component.literal(String.format(Locale.ROOT,
                "Громкость: %d%%", Math.round(value * SoundPad.MAX_VOLUME * 100))));
    }

    @Override
    protected void applyValue() {
        pad.setVolume((float) (value * SoundPad.MAX_VOLUME));
    }

    @Override
    public void onRelease(MouseButtonEvent event) {
        super.onRelease(event);
        pad.saveVolume();
    }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean hover = active && isHoveredOrFocused();

        Ui.card(ctx, x, y, w, h, hover ? 0xFF1D1D29 : 0xFF171721, hover ? Ui.ACCENT_DIM : Ui.CARD_BORDER);

        var font = Minecraft.getInstance().font;
        String label = "Громкость";
        String percent = Math.round(value * SoundPad.MAX_VOLUME * 100) + "%";

        ctx.text(font, label, x + 8, y + 4, Ui.MUTED);
        ctx.text(font, percent, x + w - 8 - font.width(percent), y + 4, Ui.ACCENT);

        int trackX = x + 8;
        int trackW = w - 16;
        if (trackW <= 0) return;
        int trackY = y + h - 7;

        ctx.fill(trackX, trackY, trackX + trackW, trackY + 3, 0xFF2A2A38);
        int filled = (int) Math.round(trackW * value);
        ctx.fill(trackX, trackY, trackX + filled, trackY + 3, Ui.ACCENT);

        int knobX = Math.max(trackX - 2, Math.min(trackX + trackW - 2, trackX + filled - 2));
        ctx.fill(knobX, trackY - 2, knobX + 4, trackY + 5, 0xFFFFFFFF);
    }
}
