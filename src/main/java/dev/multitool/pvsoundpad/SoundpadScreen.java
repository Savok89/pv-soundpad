package dev.multitool.pvsoundpad;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Soundboard screen: a dark panel with one card per sound, a search field,
 * a volume slider and the folder / refresh / page controls.
 */
public final class SoundpadScreen extends Screen {

    private static final int CARD_HEIGHT = 20;
    private static final int CARD_GAP = 2;
    private static final int MIN_CARD_WIDTH = 160;
    private static final int MAX_PANEL = 640;
    private static final int PANEL_MARGIN = 6;
    private static final int WATCH_INTERVAL = 20;

    private static final int LINE_TITLE = 8;
    private static final int LINE_STATUS = 24;
    private static final int LINE_MESSAGE = 34;
    private static final int DIVIDER_Y = 43;
    private static final int GRID_TOP = 46;

    private final SoundPad pad;
    private int page;
    private int perPage = 1;
    private int soundCount;
    private int totalCount;
    private int pages = 1;
    private int watchTicks;
    private long seenRevision = -1;

    private String filter = "";
    private boolean focusSearch;
    private EditBox searchBox;

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int gridTop;
    private int gridBottom;
    private int hintY;

    SoundpadScreen(SoundPad pad) {
        super(Component.literal("Саундпад"));
        this.pad = pad;
        pad.reloadAsync();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        try {
            buildWidgets();
        } catch (Throwable t) {
            SoundpadAddon.LOGGER.error("Failed to build the soundpad menu", t);
        }
    }

    /**
     * Rebuilds the screen after a background reload finished. The reload itself never
     * touches the widget tree, so a click handler cannot clear widgets it is iterating.
     */
    @Override
    public void tick() {
        if (focusSearch && searchBox != null) {
            focusSearch = false;
            setInitialFocus(searchBox);
            searchBox.setCursorPosition(filter.length());
        }

        long current = pad.revision();
        if (current != seenRevision) {
            seenRevision = current;
            rebuildWidgets();
            return;
        }

        if (++watchTicks >= WATCH_INTERVAL) {
            watchTicks = 0;
            if (pad.folderChanged()) {
                pad.reloadAsync();
            }
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == 256 && !filter.isEmpty()) {
            filter = "";
            page = 0;
            focusSearch = false;
            rebuildLater();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onFilesDrop(List<Path> paths) {
        try {
            pad.importFiles(paths);
        } catch (Throwable t) {
            SoundpadAddon.LOGGER.error("Failed to import dropped files", t);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY < 0.0 && page < pages - 1) {
            page++;
            rebuildLater();
            return true;
        }
        if (scrollY > 0.0 && page > 0) {
            page--;
            rebuildLater();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void removed() {
        pad.saveVolume();
        super.removed();
    }

    private void buildWidgets() {
        List<Sound> all = pad.sounds();
        List<Sound> sounds = filter(all);
        totalCount = all.size();

        panelW = Math.min(MAX_PANEL, Math.max(280, width - PANEL_MARGIN * 2));
        panelX = (width - panelW) / 2;
        panelY = PANEL_MARGIN;
        panelH = height - PANEL_MARGIN * 2;

        int innerLeft = panelX + 10;
        int innerRight = panelX + panelW - 10;
        int innerWidth = innerRight - innerLeft;

        int actionsY = panelY + panelH - 8 - 20;
        int togglesY = actionsY - 25;
        hintY = togglesY - 12;
        gridTop = panelY + GRID_TOP;
        gridBottom = togglesY - 18;

        int columns = Math.max(1, Math.min(3, innerWidth / (MIN_CARD_WIDTH + CARD_GAP)));
        int rows = Math.max(1, (gridBottom - gridTop) / (CARD_HEIGHT + CARD_GAP));
        perPage = rows * columns;

        soundCount = sounds.size();
        pages = Math.max(1, (soundCount + perPage - 1) / perPage);
        page = Math.max(0, Math.min(page, pages - 1));

        int cardWidth = (innerWidth - (columns - 1) * CARD_GAP) / columns;

        for (int slot = 0; slot < perPage; slot++) {
            int index = page * perPage + slot;
            if (index >= soundCount) break;

            int x = innerLeft + (slot % columns) * (cardWidth + CARD_GAP);
            int y = gridTop + (slot / columns) * (CARD_HEIGHT + CARD_GAP);
            if (y + CARD_HEIGHT > gridBottom) break;

            Sound sound = sounds.get(index);
            // Slot number always reflects the keyboard shortcut, not the filtered position.
            int slotNumber = all.indexOf(sound);
            SoundCard card = new SoundCard(x, y, cardWidth, CARD_HEIGHT, pad, sound, slotNumber, button -> pad.play(sound));
            card.setTooltip(Tooltip.create(Component.literal(sound.tooltip() + "\nЛКМ — играть · ПКМ — стоп")));
            addRenderableWidget(card);
        }

        int searchWidth = Math.max(90, Math.min(170, innerWidth / 3));
        searchBox = new EditBox(font, panelX + panelW - 10 - searchWidth, panelY + 4, searchWidth, 16,
                Component.literal("поиск"));
        searchBox.setHint(Component.literal("поиск по названию"));
        searchBox.setMaxLength(48);
        searchBox.setValue(filter);
        searchBox.setResponder(value -> {
            if (!value.equals(filter)) {
                filter = value;
                page = 0;
                focusSearch = true;
                rebuildLater();
            }
        });
        addRenderableWidget(searchBox);

        int gap = 6;
        int toggleWidth = Math.max(84, Math.min(118, (innerWidth - 12) / 4));
        int sliderWidth = Math.max(90, innerWidth - 2 * (toggleWidth + gap));
        int controlsWidth = sliderWidth + 2 * (toggleWidth + gap);
        int controlsX = innerLeft + Math.max(0, (innerWidth - controlsWidth) / 2);

        addRenderableWidget(new VolumeSlider(controlsX, togglesY, sliderWidth, 20, pad));

        int overlapX = controlsX + sliderWidth + gap;
        FlatButton overlap = new FlatButton(overlapX, togglesY, toggleWidth, 20,
                Component.literal(overlapLabel()), FlatButton.Kind.NEUTRAL, button -> {
            pad.setOverlapping(!pad.isOverlapping());
            button.setMessage(Component.literal(overlapLabel()));
        });
        overlap.setTooltip(Tooltip.create(Component.literal(
                "вкл: новый звук играет поверх текущих\nвыкл: предыдущий обрывается")));
        addRenderableWidget(overlap);

        FlatButton monitor = new FlatButton(overlapX + toggleWidth + gap, togglesY, toggleWidth, 20,
                Component.literal(monitorLabel()), FlatButton.Kind.NEUTRAL, button -> {
            pad.setMonitoring(!pad.isMonitoring());
            button.setMessage(Component.literal(monitorLabel()));
        });
        monitor.setTooltip(Tooltip.create(Component.literal(
                "слышать звуки самому\n(в микрофон они уходят в любом случае)")));
        addRenderableWidget(monitor);

        int actionWidth = Math.max(44, Math.min(84, (innerWidth - 5 * gap) / 6));
        int actionsWidth = actionWidth * 6 + gap * 5;
        int actionsX = innerLeft + Math.max(0, (innerWidth - actionsWidth) / 2);

        FlatButton previous = new FlatButton(actionsX, actionsY, actionWidth, 20,
                Component.literal("◀"), FlatButton.Kind.NEUTRAL, button -> {
            page--;
            rebuildLater();
        });
        previous.active = page > 0;
        previous.setTooltip(Tooltip.create(Component.literal("предыдущая страница (колесо мыши)")));
        addRenderableWidget(previous);

        FlatButton stop = new FlatButton(actionsX + (actionWidth + gap), actionsY, actionWidth, 20,
                Component.literal("Стоп"), FlatButton.Kind.DANGER, button -> pad.stopAll());
        stop.setTooltip(Tooltip.create(Component.literal("оборвать все звуки (F9)")));
        addRenderableWidget(stop);

        FlatButton add = new FlatButton(actionsX + (actionWidth + gap) * 2, actionsY, actionWidth, 20,
                Component.literal("+ звук"), FlatButton.Kind.ACCENT, button -> pad.openFolder());
        add.setTooltip(Tooltip.create(Component.literal(
                "открыть папку config/pv-soundpad\nновые файлы подхватятся сами")));
        addRenderableWidget(add);

        boolean loading = pad.isLoading();
        FlatButton refresh = new FlatButton(actionsX + (actionWidth + gap) * 3, actionsY, actionWidth, 20,
                Component.literal(loading ? "Обновление…" : "Обновить"), FlatButton.Kind.NEUTRAL, button -> {
            pad.reloadAsync();
            button.active = false;
            button.setMessage(Component.literal("Обновление…"));
        });
        refresh.active = !loading;
        refresh.setTooltip(Tooltip.create(Component.literal("перечитать папку config/pv-soundpad (F8)")));
        addRenderableWidget(refresh);

        FlatButton close = new FlatButton(actionsX + (actionWidth + gap) * 4, actionsY, actionWidth, 20,
                Component.literal("Закрыть"), FlatButton.Kind.NEUTRAL, button -> onClose());
        addRenderableWidget(close);

        FlatButton next = new FlatButton(actionsX + (actionWidth + gap) * 5, actionsY, actionWidth, 20,
                Component.literal("▶"), FlatButton.Kind.NEUTRAL, button -> {
            page++;
            rebuildLater();
        });
        next.active = page < pages - 1;
        next.setTooltip(Tooltip.create(Component.literal("следующая страница (колесо мыши)")));
        addRenderableWidget(next);

        seenRevision = pad.revision();
    }

    private List<Sound> filter(List<Sound> sounds) {
        if (filter.isEmpty()) return sounds;

        String needle = filter.toLowerCase(Locale.ROOT);
        List<Sound> result = new ArrayList<>();
        for (Sound sound : sounds) {
            if (sound.name.toLowerCase(Locale.ROOT).contains(needle)
                    || sound.format.toLowerCase(Locale.ROOT).contains(needle)) {
                result.add(sound);
            }
        }
        return result;
    }

    private void rebuildLater() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> {
            if (minecraft.gui.screen() == this) {
                rebuildWidgets();
            }
        });
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        context.fillGradient(0, 0, width, height, 0xE00A0A10, 0xE0161622);
        Ui.panel(context, panelX, panelY, panelW, panelH);

        super.extractRenderState(context, mouseX, mouseY, delta);

        try {
            drawHeader(context);
            drawFooter(context);
            drawEmptyState(context);
        } catch (Throwable ignored) {
        }
    }

    private void drawHeader(GuiGraphicsExtractor context) {
        int left = panelX + 12;
        int right = panelX + panelW - 12;

        context.text(font, Component.literal("PV SOUNDPAD").withStyle(ChatFormatting.BOLD),
                left, panelY + LINE_TITLE, Ui.ACCENT);

        String pageText = (page + 1) + " / " + pages;
        int pageWidth = font.width(pageText);
        context.text(font, Component.literal(pageText), right - pageWidth, panelY + LINE_STATUS, Ui.MUTED);

        String counts = filter.isEmpty() ? sounds(soundCount) : soundCount + " из " + sounds(totalCount);
        String status = counts + "  ·  " + Math.round(pad.volume() * 100) + "%"
                + "  ·  играет: " + pad.activeCount();
        int statusWidth = right - pageWidth - 12 - left;
        if (statusWidth > 0 && font.width(status) > statusWidth) {
            status = font.plainSubstrByWidth(status, statusWidth);
        }
        context.text(font, Component.literal(status), left, panelY + LINE_STATUS, Ui.MUTED);

        String message;
        int color;
        if (pad.isLoading()) {
            message = pad.lastStatus();
            color = 0xFFE8C07A;
        } else if (pad.errorCount() > 0) {
            message = "ошибок: " + pad.errorCount() + " — подробности в latest.log";
            color = Ui.DANGER;
        } else if (!filter.isEmpty()) {
            message = "фильтр: " + filter;
            color = Ui.ACCENT;
        } else {
            message = pad.lastStatus();
            color = Ui.OK;
        }
        if (!message.isEmpty()) {
            context.text(font, Component.literal(message), left, panelY + LINE_MESSAGE, color);
        }

        Ui.divider(context, panelX + 12, panelY + DIVIDER_Y, panelX + panelW - 12);
    }

    private void drawFooter(GuiGraphicsExtractor context) {
        String hint = "F7 — меню  ·  F8 — перечитать  ·  F9 — стоп  ·  Shift+1…9 — слоты";
        context.centeredText(font, Component.literal(hint), panelX + panelW / 2, hintY, Ui.FAINT);
    }

    private void drawEmptyState(GuiGraphicsExtractor context) {
        if (soundCount > 0 || pad.isLoading()) return;

        int center = panelX + panelW / 2;
        int middle = (gridTop + gridBottom) / 2;

        if (!filter.isEmpty()) {
            context.centeredText(font, Component.literal("ничего не найдено"), center, middle - 10, Ui.MUTED);
            context.centeredText(font, Component.literal("измените запрос или очистите поиск"),
                    center, middle + 2, Ui.FAINT);
            return;
        }

        context.centeredText(font, Component.literal("папка пуста"), center, middle - 10, Ui.DANGER);
        context.centeredText(font, Component.literal("нажмите «+ звук» и положите .wav или .mp3"),
                center, middle + 2, Ui.MUTED);
    }

    private static String sounds(int count) {
        int mod10 = count % 10;
        int mod100 = count % 100;
        if (mod10 == 1 && mod100 != 11) return count + " звук";
        if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return count + " звука";
        return count + " звуков";
    }

    private String overlapLabel() {
        return "Наложение: " + onOff(pad.isOverlapping());
    }

    private String monitorLabel() {
        return "Монитор: " + onOff(pad.isMonitoring());
    }

    private static String onOff(boolean value) {
        return value ? "вкл" : "выкл";
    }
}
