package dev.multitool.pvsoundpad;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * Flat button drawn by the addon itself: dark card, accent border on hover,
 * dimmed label when disabled.
 */
final class FlatButton extends Button {

    enum Kind {
        NEUTRAL,
        ACCENT,
        DANGER
    }

    private final Kind kind;

    FlatButton(int x, int y, int width, int height, Component label, Kind kind, OnPress onPress) {
        super(x, y, width, height, label, onPress, DEFAULT_NARRATION);
        this.kind = kind;
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean hover = active && isHoveredOrFocused();

        int fill;
        int border;
        int textColor;

        switch (kind) {
            case ACCENT -> {
                fill = hover ? 0xFF38477A : 0xFF283252;
                border = Ui.ACCENT;
                textColor = 0xFFFFFFFF;
            }
            case DANGER -> {
                fill = hover ? 0xFF5A2A2E : 0xFF3A2024;
                border = 0xFFE06060;
                textColor = 0xFFFFD0D0;
            }
            default -> {
                fill = hover ? Ui.CARD_HOVER : 0xFF191924;
                border = hover ? Ui.ACCENT_DIM : Ui.CARD_BORDER;
                textColor = Ui.TEXT;
            }
        }

        if (!active) {
            fill = 0xFF14141C;
            border = 0xFF232330;
            textColor = 0xFF62627A;
        }

        Ui.card(ctx, x, y, w, h, fill, border);

        var font = Minecraft.getInstance().font;
        String text = font.plainSubstrByWidth(getMessage().getString(), w - 8);
        ctx.centeredText(font, Component.literal(text), x + w / 2, y + (h - 8) / 2, textColor);
    }
}
