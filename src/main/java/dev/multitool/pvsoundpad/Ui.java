package dev.multitool.pvsoundpad;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Small drawing kit: a dark translucent panel, rounded-ish cards and the palette
 * used by every widget of the soundpad screen.
 */
final class Ui {

    static final int PANEL = 0xF0121219;
    static final int PANEL_BORDER = 0xFF2A2A38;

    static final int CARD = 0xFF1A1A24;
    static final int CARD_HOVER = 0xFF242433;
    static final int CARD_PLAYING = 0xFF223050;
    static final int CARD_BORDER = 0xFF2C2C3A;

    static final int ACCENT = 0xFF8B9DFF;
    static final int ACCENT_DIM = 0x558B9DFF;

    static final int TEXT = 0xFFE8E8F2;
    static final int MUTED = 0xFF9696AA;
    static final int FAINT = 0xFF6E6E85;
    static final int DANGER = 0xFFFF8080;
    static final int OK = 0xFF8FE08F;

    private Ui() {
    }

    static void panel(GuiGraphicsExtractor ctx, int x, int y, int w, int h) {
        ctx.fill(x, y, x + w, y + h, PANEL_BORDER);
        shape(ctx, x + 1, y + 1, w - 2, h - 2, PANEL);
        if (h > 6) {
            ctx.fillGradient(x + 2, y + 1, x + w - 2, y + 4, 0x14FFFFFF, 0x00FFFFFF);
        }
    }

    static void card(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int fill, int border) {
        ctx.fill(x, y, x + w, y + h, border);
        shape(ctx, x + 1, y + 1, w - 2, h - 2, fill);
    }

    /** Rect with the corner pixels cut out — reads as a soft rounded corner. */
    static void shape(GuiGraphicsExtractor ctx, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        if (w >= 4 && h >= 4) {
            ctx.fill(x + 2, y, x + w - 2, y + h, color);
            ctx.fill(x + 1, y + 1, x + w - 1, y + h - 1, color);
            ctx.fill(x, y + 2, x + w, y + h - 2, color);
        } else {
            ctx.fill(x, y, x + w, y + h, color);
        }
    }

    static void divider(GuiGraphicsExtractor ctx, int x1, int y, int x2) {
        if (x2 <= x1) return;
        ctx.fill(x1, y, x2, y + 1, 0x24FFFFFF);
    }
}
