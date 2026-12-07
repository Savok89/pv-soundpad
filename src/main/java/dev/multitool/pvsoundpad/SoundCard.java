package dev.multitool.pvsoundpad;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;

/**
 * One sound in the grid: name, hotkey number, duration and a highlight while it plays.
 */
final class SoundCard extends Button {

    private final SoundPad pad;
    private final Sound sound;
    private final int index;

    SoundCard(int x, int y, int width, int height, SoundPad pad, Sound sound, int index, OnPress onPress) {
        super(x, y, width, height, Component.literal(sound.name), onPress, DEFAULT_NARRATION);
        this.pad = pad;
        this.sound = sound;
        this.index = index;
    }

    @Override
    protected boolean isValidClickButton(MouseButtonInfo info) {
        return true;
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        // Primary button (1) plays; any other button stops this sound.
        if (event.button() != 1) {
            pad.stop(sound);
            return;
        }
        super.onClick(event, doubleClick);
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();

        boolean playing = false;
        float progress = pad.playProgress(sound);
        if (progress >= 0f) playing = true;
        boolean hover = active && isHoveredOrFocused();

        int fill = playing ? Ui.CARD_PLAYING : hover ? Ui.CARD_HOVER : Ui.CARD;
        int border = playing || hover ? Ui.ACCENT : Ui.CARD_BORDER;
        Ui.card(ctx, x, y, w, h, fill, border);

        if (playing) {
            int barWidth = Math.max(1, Math.round((w - 2) * Math.min(1f, progress)));
            ctx.fill(x + 1, y + h - 3, x + 1 + barWidth, y + h - 2, Ui.ACCENT);
        }

        ctx.fill(x + 1, y + 5, x + 4, y + h - 5, playing ? Ui.ACCENT : hover ? Ui.ACCENT_DIM : 0x33FFFFFF);

        var font = Minecraft.getInstance().font;
        int textY = y + (h - 8) / 2;
        int right = x + w - 8;

        String duration = sound.durationLabel();
        int durationWidth = font.width(duration);
        ctx.text(font, duration, right - durationWidth, textY, playing ? Ui.ACCENT : Ui.MUTED);

        int textX = x + 9;
        if (index >= 0 && index < 9) {
            String badge = (index + 1) + ".";
            ctx.text(font, badge, textX, textY, Ui.ACCENT);
            textX += font.width(badge) + 4;
        }

        int available = right - durationWidth - 8 - textX;
        String name = font.plainSubstrByWidth(sound.name, Math.max(8, available));
        ctx.text(font, name, textX, textY, playing ? 0xFFFFFFFF : Ui.TEXT);
    }
}
