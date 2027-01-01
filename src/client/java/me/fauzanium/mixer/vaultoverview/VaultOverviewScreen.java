package me.fauzanium.mixer.vaultoverview;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Scrollable Vault Overview screen showing pages 1..X in a 1-3 column grid
 * with a fixed player inventory at the bottom.
 */
public final class VaultOverviewScreen extends Screen {
    private static final int BOX_WIDTH = 176;
    private static final int BOX_GAP = 8;
    private static final int HEADER_HEIGHT = 18;
    private static final int SLOT_SIZE = 18;
    private static final int BOX_HEIGHT = HEADER_HEIGHT + 6 * SLOT_SIZE + 7;
    private static final int SHOW_MORE_WIDTH = 120;
    private static final int SHOW_MORE_HEIGHT = 20;
    private static final int SCROLLBAR_WIDTH = 6;
    private static final int TOP_MARGIN = 26;

    private static final int INV_WIDTH = 176;
    private static final int INV_HEIGHT = 90;
    private static final int INV_BOTTOM_MARGIN = 6;
    private static final int BOTTOM_MARGIN = INV_HEIGHT + INV_BOTTOM_MARGIN + 22;

    private final Integer initialScrollPage;
    private boolean scrolledToInitial;
    private boolean draggingScrollbar;
    private EditBox searchBox;
    private final Map<ItemStack, String> searchTextCache = new IdentityHashMap<>();
    private ItemStack lastShiftStack = ItemStack.EMPTY;

    public VaultOverviewScreen(Integer initialScrollPage) {
        super(Component.translatable("mixer.vault_overview.title"));
        this.initialScrollPage = initialScrollPage;
    }

    @Override
    protected void init() {
        int invX = (this.width - INV_WIDTH) / 2;
        int invY = this.height - INV_BOTTOM_MARGIN - INV_HEIGHT;
        int searchW = 90;
        int searchH = 14;
        String prevQuery = searchBox != null ? searchBox.getValue() : "";
        searchBox = new EditBox(this.font, invX + INV_WIDTH - searchW, invY - searchH - 2, searchW, searchH,
                Component.literal("Search..."));
        searchBox.setHint(Component.literal("Search..."));
        searchBox.setValue(prevQuery);
        addRenderableWidget(searchBox);

        if (!scrolledToInitial && initialScrollPage != null) {
            scrolledToInitial = true;
            int cols = computeColumns();
            int row = (initialScrollPage - 1) / cols;
            VaultOverviewFeature.getInstance().getState().scrollOffset = row * (BOX_HEIGHT + BOX_GAP);
        }
    }

    private int computeColumns() {
        int available = Math.max(BOX_WIDTH, this.width - 32);
        return Math.clamp((available + BOX_GAP) / (BOX_WIDTH + BOX_GAP), 1, 3);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);

        graphics.centeredText(this.font, this.title, this.width / 2, 10, 0xFFFFFFFF);

        VaultOverviewFeature feature = VaultOverviewFeature.getInstance();
        OverviewState state = feature.getState();
        VaultOverviewConfig config = feature.getConfig();
        int availablePages = feature.getAvailablePageCount();
        state.visiblePageCount = Math.min(state.visiblePageCount, availablePages);
        int totalPages = state.visiblePageCount;
        boolean showMoreVisible = totalPages < availablePages;
        int cols = computeColumns();
        int totalRows = (totalPages + cols - 1) / cols;

        int gridWidth = cols * BOX_WIDTH + (cols - 1) * BOX_GAP;
        int gridLeft = (this.width - gridWidth) / 2;
        int viewportTop = TOP_MARGIN;
        int viewportBottom = this.height - BOTTOM_MARGIN;
        int viewportHeight = Math.max(1, viewportBottom - viewportTop);

        int rowStride = BOX_HEIGHT + BOX_GAP;
        int contentHeight = Math.max(0, totalRows * rowStride - BOX_GAP);
        if (showMoreVisible) {
            contentHeight += BOX_GAP + SHOW_MORE_HEIGHT;
        }
        double maxScroll = Math.max(0, contentHeight - viewportHeight);
        state.scrollOffset = Math.clamp(state.scrollOffset, 0.0, maxScroll);

        int firstVisibleRow = Math.max(0, (int) Math.floor(state.scrollOffset / rowStride));
        int lastVisibleRow = Math.min(totalRows - 1, (int) Math.floor((state.scrollOffset + viewportHeight) / rowStride));

        ItemStack hoveredStack = ItemStack.EMPTY;

        graphics.enableScissor(0, viewportTop, this.width, viewportBottom);
        for (int row = firstVisibleRow; row <= lastVisibleRow; row++) {
            int boxY = viewportTop + row * rowStride - (int) Math.round(state.scrollOffset);
            for (int col = 0; col < cols; col++) {
                int pageNum = row * cols + col + 1;
                if (pageNum > totalPages) {
                    break;
                }
                int boxX = gridLeft + col * (BOX_WIDTH + BOX_GAP);
                Page page = feature.getOrCreatePage(pageNum);
                ItemStack hovered = drawPageBox(graphics, page, boxX, boxY, viewportTop, viewportBottom, mouseX, mouseY);
                if (!hovered.isEmpty()) {
                    hoveredStack = hovered;
                }
            }
        }
        if (showMoreVisible) {
            int btnY = viewportTop + totalRows * rowStride - (int) Math.round(state.scrollOffset);
            int btnX = (this.width - SHOW_MORE_WIDTH) / 2;
            if (btnY + SHOW_MORE_HEIGHT >= viewportTop && btnY <= viewportBottom) {
                boolean hoveredBtn = mouseX >= btnX && mouseX < btnX + SHOW_MORE_WIDTH
                        && mouseY >= btnY && mouseY < btnY + SHOW_MORE_HEIGHT
                        && mouseY >= viewportTop && mouseY <= viewportBottom;
                int bg = hoveredBtn ? 0xFF707070 : 0xFF555555;
                graphics.fill(btnX, btnY, btnX + SHOW_MORE_WIDTH, btnY + SHOW_MORE_HEIGHT, bg);
                graphics.fill(btnX, btnY, btnX + SHOW_MORE_WIDTH, btnY + 1, 0xFFFFFFFF);
                graphics.fill(btnX, btnY + SHOW_MORE_HEIGHT - 1, btnX + SHOW_MORE_WIDTH, btnY + SHOW_MORE_HEIGHT, 0xFF222222);
                graphics.centeredText(this.font, "Show More", this.width / 2, btnY + 6, 0xFFFFFFFF);
            }
        }
        graphics.disableScissor();

        if (maxScroll > 0) {
            int trackX = gridLeft + gridWidth + 6;
            if (trackX + SCROLLBAR_WIDTH > this.width - 4) {
                trackX = this.width - SCROLLBAR_WIDTH - 4;
            }
            int trackHeight = viewportHeight;
            int thumbHeight = Math.max(20, (int) ((viewportHeight / (double) contentHeight) * trackHeight));
            int thumbY = viewportTop + (int) ((state.scrollOffset / maxScroll) * (trackHeight - thumbHeight));
            int thumbColor = draggingScrollbar ? 0xFFCCCCCC : 0xFF999999;

            graphics.fill(trackX, viewportTop, trackX + SCROLLBAR_WIDTH, viewportBottom, 0x80222222);
            graphics.fill(trackX, thumbY, trackX + SCROLLBAR_WIDTH, thumbY + thumbHeight, thumbColor);
        }

        ItemStack invHovered = drawPlayerInventory(graphics, mouseX, mouseY);
        if (!invHovered.isEmpty()) {
            hoveredStack = invHovered;
        }

        Minecraft client = Minecraft.getInstance();
        if (client.player != null) {
            ItemStack carried = client.player.containerMenu.getCarried();
            if (!carried.isEmpty()) {
                graphics.item(carried, mouseX - 8, mouseY - 8);
                graphics.itemDecorations(this.font, carried, mouseX - 8, mouseY - 8);
            } else if (!hoveredStack.isEmpty()) {
                graphics.setTooltipForNextFrame(this.font, hoveredStack, mouseX, mouseY);
            }
        }
    }

    private ItemStack drawPageBox(GuiGraphicsExtractor graphics, Page page, int boxX, int boxY,
                                  int viewportTop, int viewportBottom, int mouseX, int mouseY) {
        boolean isLive = page.state == PageState.LIVE;
        int panelBg = 0xFFC6C6C6;
        int lightEdge = isLive ? 0xFFFFFF55 : 0xFFFFFFFF;
        int darkEdge = isLive ? 0xFFCC9900 : 0xFF555555;

        graphics.fill(boxX, boxY, boxX + BOX_WIDTH, boxY + BOX_HEIGHT, panelBg);
        graphics.fill(boxX, boxY, boxX + BOX_WIDTH, boxY + 2, lightEdge);
        graphics.fill(boxX, boxY, boxX + 2, boxY + BOX_HEIGHT, lightEdge);
        graphics.fill(boxX, boxY + BOX_HEIGHT - 2, boxX + BOX_WIDTH, boxY + BOX_HEIGHT, darkEdge);
        graphics.fill(boxX + BOX_WIDTH - 2, boxY, boxX + BOX_WIDTH, boxY + BOX_HEIGHT, darkEdge);

        graphics.text(this.font, "Vault #" + page.number, boxX + 7, boxY + 6, 0xFF404040, false);

        if (page.state != PageState.LIVE && page.state != PageState.CACHED) {
            String statusText = switch (page.state) {
                case NOT_LOADED -> "Open Page";
                case LOADING -> "Loading...";
                case LOCKED -> "Locked";
                case FAILED -> "Failed, click to retry";
                default -> "";
            };
            int statusColor = switch (page.state) {
                case LOADING -> 0xFF996600;
                case LOCKED, FAILED -> 0xFFAA2222;
                default -> 0xFFFFFFFF;
            };
            int centerY = boxY + HEADER_HEIGHT + (6 * SLOT_SIZE) / 2 - 4;
            if (page.state == PageState.NOT_LOADED || page.state == PageState.FAILED) {
                int textW = this.font.width(statusText);
                int textX = boxX + (BOX_WIDTH - textW) / 2;
                boolean hoveredText = mouseX >= textX - 4 && mouseX <= textX + textW + 4
                        && mouseY >= centerY - 2 && mouseY <= centerY + 10;
                int color = page.state == PageState.FAILED
                        ? (hoveredText ? 0xFFFF8888 : 0xFFFF5555)
                        : (hoveredText ? 0xFFFFFF88 : 0xFFFFFFFF);
                graphics.centeredText(this.font, statusText, boxX + BOX_WIDTH / 2, centerY, color);
            } else {
                graphics.centeredText(this.font, statusText, boxX + BOX_WIDTH / 2, centerY, statusColor);
            }
            return ItemStack.EMPTY;
        }

        ItemStack hovered = ItemStack.EMPTY;
        int slotsLeft = boxX + 7;
        int slotsTop = boxY + HEADER_HEIGHT;

        Minecraft client = Minecraft.getInstance();
        boolean useLiveMenu = isLive && client.player != null
                && client.player.containerMenu.containerId == VaultOverviewFeature.getInstance().getState().liveContainerId;

        for (int r = 0; r < page.rows; r++) {
            int slotY = slotsTop + r * SLOT_SIZE;
            if (slotY + SLOT_SIZE < viewportTop || slotY > viewportBottom) {
                continue;
            }
            for (int c = 0; c < 9; c++) {
                int idx = r * 9 + c;
                int slotX = slotsLeft + c * SLOT_SIZE;
                drawSlotBevel(graphics, slotX, slotY);

                ItemStack stack = ItemStack.EMPTY;
                if (useLiveMenu && idx < client.player.containerMenu.slots.size()) {
                    stack = client.player.containerMenu.getSlot(idx).getItem();
                } else if (idx < page.items.size()) {
                    stack = page.items.get(idx);
                }

                if (!stack.isEmpty()) {
                    graphics.item(stack, slotX + 1, slotY + 1);
                    graphics.itemDecorations(this.font, stack, slotX + 1, slotY + 1);
                }
                if (isDimmedBySearch(stack)) {
                    graphics.fill(slotX + 1, slotY + 1, slotX + 17, slotY + 17, 0xAA000000);
                }
                if (mouseX >= slotX + 1 && mouseX < slotX + 17 && mouseY >= slotY + 1 && mouseY < slotY + 17
                        && mouseY >= viewportTop && mouseY <= viewportBottom) {
                    graphics.fill(slotX + 1, slotY + 1, slotX + 17, slotY + 17, 0x80FFFFFF);
                    if (!stack.isEmpty()) {
                        hovered = stack;
                    }
                }
            }
        }
        if (!isLive) {
        }
        return hovered;
    }

    private ItemStack drawPlayerInventory(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return ItemStack.EMPTY;
        }
        Inventory inv = client.player.getInventory();
        int invX = (this.width - INV_WIDTH) / 2;
        int invY = this.height - INV_BOTTOM_MARGIN - INV_HEIGHT;

        graphics.fill(invX, invY, invX + INV_WIDTH, invY + INV_HEIGHT, 0xFFC6C6C6);
        graphics.fill(invX, invY, invX + INV_WIDTH, invY + 2, 0xFFFFFFFF);
        graphics.fill(invX, invY, invX + 2, invY + INV_HEIGHT, 0xFFFFFFFF);
        graphics.fill(invX, invY + INV_HEIGHT - 2, invX + INV_WIDTH, invY + INV_HEIGHT, 0xFF555555);
        graphics.fill(invX + INV_WIDTH - 2, invY, invX + INV_WIDTH, invY + INV_HEIGHT, 0xFF555555);

        ItemStack hovered = ItemStack.EMPTY;
        int slotsLeft = invX + 7;
        int mainTop = invY + 7;
        int hotbarTop = mainTop + 3 * SLOT_SIZE + 4;

        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                int slotX = slotsLeft + c * SLOT_SIZE;
                int slotY = mainTop + r * SLOT_SIZE;
                drawSlotBevel(graphics, slotX, slotY);
                ItemStack stack = inv.getItem(9 + r * 9 + c);
                if (!stack.isEmpty()) {
                    graphics.item(stack, slotX + 1, slotY + 1);
                    graphics.itemDecorations(this.font, stack, slotX + 1, slotY + 1);
                }
                if (isDimmedBySearch(stack)) {
                    graphics.fill(slotX + 1, slotY + 1, slotX + 17, slotY + 17, 0xAA000000);
                }
                if (mouseX >= slotX + 1 && mouseX < slotX + 17 && mouseY >= slotY + 1 && mouseY < slotY + 17) {
                    graphics.fill(slotX + 1, slotY + 1, slotX + 17, slotY + 17, 0x80FFFFFF);
                    if (!stack.isEmpty()) {
                        hovered = stack;
                    }
                }
            }
        }

        for (int c = 0; c < 9; c++) {
            int slotX = slotsLeft + c * SLOT_SIZE;
            drawSlotBevel(graphics, slotX, hotbarTop);
            ItemStack stack = inv.getItem(c);
            if (!stack.isEmpty()) {
                graphics.item(stack, slotX + 1, hotbarTop + 1);
                graphics.itemDecorations(this.font, stack, slotX + 1, hotbarTop + 1);
            }
            if (isDimmedBySearch(stack)) {
                graphics.fill(slotX + 1, hotbarTop + 1, slotX + 17, hotbarTop + 17, 0xAA000000);
            }
            if (mouseX >= slotX + 1 && mouseX < slotX + 17 && mouseY >= hotbarTop + 1 && mouseY < hotbarTop + 17) {
                graphics.fill(slotX + 1, hotbarTop + 1, slotX + 17, hotbarTop + 17, 0x80FFFFFF);
                if (!stack.isEmpty()) {
                    hovered = stack;
                }
            }
        }
        return hovered;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if ((searchBox == null || !searchBox.isFocused())
                && Minecraft.getInstance().options.keyInventory.matches(event)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private boolean isDimmedBySearch(ItemStack stack) {
        if (searchBox == null) {
            return false;
        }
        String query = searchBox.getValue().trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) {
            return false;
        }
        if (stack.isEmpty()) {
            return true;
        }
        String text = searchTextCache.computeIfAbsent(stack, this::buildSearchText);
        return !text.contains(query);
    }

    private String buildSearchText(ItemStack stack) {
        StringBuilder sb = new StringBuilder();
        sb.append(stack.getHoverName().getString().toLowerCase(Locale.ROOT));
        Minecraft client = Minecraft.getInstance();
        Item.TooltipContext ctx = client.level != null ? Item.TooltipContext.of(client.level) : Item.TooltipContext.EMPTY;
        List<Component> lines = stack.getTooltipLines(ctx, client.player, TooltipFlag.NORMAL);
        for (Component line : lines) {
            sb.append('\n').append(line.getString().toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    private static void drawSlotBevel(GuiGraphicsExtractor graphics, int slotX, int slotY) {
        graphics.fill(slotX, slotY, slotX + 18, slotY + 18, 0xFF8B8B8B);
        graphics.fill(slotX, slotY, slotX + 18, slotY + 1, 0xFF373737);
        graphics.fill(slotX, slotY, slotX + 1, slotY + 18, 0xFF373737);
        graphics.fill(slotX + 1, slotY + 17, slotX + 18, slotY + 18, 0xFFFFFFFF);
        graphics.fill(slotX + 17, slotY + 1, slotX + 18, slotY + 18, 0xFFFFFFFF);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int input = event.button();
        boolean left = input == InputConstants.MOUSE_BUTTON_LEFT;
        boolean right = input == InputConstants.MOUSE_BUTTON_RIGHT;
        if (!left && !right) {
            return super.mouseClicked(event, doubleClick);
        }

        int button = left ? 0 : 1;
        double mouseX = event.x();
        double mouseY = event.y();
        boolean shift = event.hasShiftDown();

        VaultOverviewFeature feature = VaultOverviewFeature.getInstance();
        OverviewState state = feature.getState();

        // Check player inventory clicks when a live page is open
        int invX = (this.width - INV_WIDTH) / 2;
        int invY = this.height - INV_BOTTOM_MARGIN - INV_HEIGHT;
        if (mouseX >= invX && mouseX < invX + INV_WIDTH && mouseY >= invY && mouseY < invY + INV_HEIGHT) {
            if (state.livePage != null && state.liveContainerId != -1) {
                Page live = feature.getOrCreatePage(state.livePage);
                int containerSlots = live.rows * 9;
                int slotsLeft = invX + 7;
                int mainTop = invY + 7;
                int hotbarTop = mainTop + 3 * SLOT_SIZE + 4;

                for (int r = 0; r < 3; r++) {
                    for (int c = 0; c < 9; c++) {
                        int sx = slotsLeft + c * SLOT_SIZE;
                        int sy = mainTop + r * SLOT_SIZE;
                        if (mouseX >= sx && mouseX < sx + SLOT_SIZE && mouseY >= sy && mouseY < sy + SLOT_SIZE) {
                            handleSectionSlotClick(feature, containerSlots + r * 9 + c, containerSlots, containerSlots + 36, button, shift, doubleClick);
                            return true;
                        }
                    }
                }
                for (int c = 0; c < 9; c++) {
                    int sx = slotsLeft + c * SLOT_SIZE;
                    if (mouseX >= sx && mouseX < sx + SLOT_SIZE && mouseY >= hotbarTop && mouseY < hotbarTop + SLOT_SIZE) {
                        handleSectionSlotClick(feature, containerSlots + 27 + c, containerSlots, containerSlots + 36, button, shift, doubleClick);
                        return true;
                    }
                }
            }
            return true;
        }

        int viewportTop = TOP_MARGIN;
        int viewportBottom = this.height - BOTTOM_MARGIN;
        if (mouseY < viewportTop || mouseY > viewportBottom) {
            return super.mouseClicked(event, doubleClick);
        }

        int totalPages = Math.min(state.visiblePageCount, feature.getAvailablePageCount());
        int cols = computeColumns();
        int totalRows = (totalPages + cols - 1) / cols;
        int gridWidth = cols * BOX_WIDTH + (cols - 1) * BOX_GAP;
        int gridLeft = (this.width - gridWidth) / 2;
        int rowStride = BOX_HEIGHT + BOX_GAP;
        int viewportHeight = Math.max(1, viewportBottom - viewportTop);

        int contentHeight = Math.max(0, totalRows * rowStride - BOX_GAP);
        if (totalPages < feature.getAvailablePageCount()) {
            contentHeight += BOX_GAP + SHOW_MORE_HEIGHT;
        }
        double maxScroll = Math.max(0, contentHeight - viewportHeight);
        if (left && maxScroll > 0) {
            int trackX = Math.min(gridLeft + gridWidth + 6, this.width - SCROLLBAR_WIDTH - 4);
            if (mouseX >= trackX - 2 && mouseX <= trackX + SCROLLBAR_WIDTH + 2) {
                draggingScrollbar = true;
                updateScrollFromMouse(mouseY, viewportTop, viewportHeight, contentHeight, maxScroll);
                return true;
            }
        }

        int firstVisibleRow = Math.max(0, (int) Math.floor(state.scrollOffset / rowStride));
        int lastVisibleRow = Math.min(totalRows - 1, (int) Math.floor((state.scrollOffset + viewportHeight) / rowStride));

        for (int row = firstVisibleRow; row <= lastVisibleRow; row++) {
            int boxY = viewportTop + row * rowStride - (int) Math.round(state.scrollOffset);
            if (mouseY < boxY || mouseY >= boxY + BOX_HEIGHT) {
                continue;
            }
            for (int col = 0; col < cols; col++) {
                int pageNum = row * cols + col + 1;
                if (pageNum > totalPages) {
                    break;
                }
                int boxX = gridLeft + col * (BOX_WIDTH + BOX_GAP);
                if (mouseX >= boxX && mouseX < boxX + BOX_WIDTH) {
                    Page page = feature.getOrCreatePage(pageNum);
                    if (page.state == PageState.LIVE) {
                        int slotsLeft = boxX + 7;
                        int slotsTop = boxY + HEADER_HEIGHT;
                        for (int r = 0; r < page.rows; r++) {
                            int sy = slotsTop + r * SLOT_SIZE;
                            if (mouseY >= sy && mouseY < sy + SLOT_SIZE) {
                                for (int c = 0; c < 9; c++) {
                                    int sx = slotsLeft + c * SLOT_SIZE;
                                    if (mouseX >= sx && mouseX < sx + SLOT_SIZE) {
                                        handleSectionSlotClick(feature, r * 9 + c, 0, page.rows * 9, button, shift, doubleClick);
                                        return true;
                                    }
                                }
                            }
                        }
                        return true;
                    }
                    if (left && !feature.isHoldingItem()) {
                        feature.requestPage(pageNum);
                    }
                    return true;
                }
            }
        }

        if (left && totalPages < feature.getAvailablePageCount()) {
            int btnY = viewportTop + totalRows * rowStride - (int) Math.round(state.scrollOffset);
            int btnX = (this.width - SHOW_MORE_WIDTH) / 2;
            if (mouseX >= btnX && mouseX < btnX + SHOW_MORE_WIDTH
                    && mouseY >= btnY && mouseY < btnY + SHOW_MORE_HEIGHT) {
                VaultOverviewConfig cfg = feature.getConfig();
                state.visiblePageCount = Math.min(state.visiblePageCount + cfg.showMoreStep, feature.getAvailablePageCount());
                return true;
            }
        }

        return super.mouseClicked(event, doubleClick);
    }

    private void handleSectionSlotClick(VaultOverviewFeature feature, int slotIndex, int sectionStart, int sectionEnd,
                                        int button, boolean shift, boolean doubleClick) {
        Minecraft client = Minecraft.getInstance();
        if (button == 0 && doubleClick) {
            if (shift) {
                if (client.player == null || slotIndex >= client.player.containerMenu.slots.size()) {
                    return;
                }
                ItemStack target = client.player.containerMenu.getSlot(slotIndex).getItem().copy();
                if (target.isEmpty()) {
                    target = lastShiftStack.copy();
                }
                if (target.isEmpty()) {
                    target = client.player.containerMenu.getCarried().copy();
                }
                if (target.isEmpty()) {
                    return;
                }
                for (int i = sectionStart; i < sectionEnd && i < client.player.containerMenu.slots.size(); i++) {
                    ItemStack s = client.player.containerMenu.getSlot(i).getItem();
                    if (!s.isEmpty() && ItemStack.isSameItemSameComponents(s, target)) {
                        feature.clickSlot(i, 0, ContainerInput.QUICK_MOVE);
                    }
                }
            } else {
                feature.clickSlot(slotIndex, 0, ContainerInput.PICKUP_ALL);
            }
            return;
        }
        if (shift && client.player != null && slotIndex < client.player.containerMenu.slots.size()) {
            ItemStack clicked = client.player.containerMenu.getSlot(slotIndex).getItem();
            if (!clicked.isEmpty()) {
                lastShiftStack = clicked.copy();
            }
        }
        feature.clickSlot(slotIndex, button, shift);
    }

    private void updateScrollFromMouse(double mouseY, int viewportTop, int viewportHeight, int contentHeight, double maxScroll) {
        int thumbHeight = Math.max(20, (int) ((viewportHeight / (double) contentHeight) * viewportHeight));
        int scrollableTrack = Math.max(1, viewportHeight - thumbHeight);
        double ratio = Math.clamp((mouseY - viewportTop - thumbHeight / 2.0) / scrollableTrack, 0.0, 1.0);
        VaultOverviewFeature.getInstance().getState().scrollOffset = ratio * maxScroll;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (draggingScrollbar && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            VaultOverviewFeature feature = VaultOverviewFeature.getInstance();
            OverviewState state = feature.getState();
            int visiblePageCount = Math.min(state.visiblePageCount, feature.getAvailablePageCount());
            int cols = computeColumns();
            int totalRows = (visiblePageCount + cols - 1) / cols;
            int rowStride = BOX_HEIGHT + BOX_GAP;
            int viewportTop = TOP_MARGIN;
            int viewportHeight = Math.max(1, (this.height - BOTTOM_MARGIN) - TOP_MARGIN);
            int contentHeight = Math.max(0, totalRows * rowStride - BOX_GAP);
            if (visiblePageCount < feature.getAvailablePageCount()) {
                contentHeight += BOX_GAP + SHOW_MORE_HEIGHT;
            }
            double maxScroll = Math.max(0, contentHeight - viewportHeight);
            if (maxScroll > 0) {
                updateScrollFromMouse(event.y(), viewportTop, viewportHeight, contentHeight, maxScroll);
            }
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingScrollbar && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            draggingScrollbar = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        VaultOverviewFeature feature = VaultOverviewFeature.getInstance();
        OverviewState state = feature.getState();
        int visiblePageCount = Math.min(state.visiblePageCount, feature.getAvailablePageCount());
        int cols = computeColumns();
        int totalRows = (visiblePageCount + cols - 1) / cols;
        int rowStride = BOX_HEIGHT + BOX_GAP;
        int viewportHeight = Math.max(1, (this.height - BOTTOM_MARGIN) - TOP_MARGIN);
        int contentHeight = Math.max(0, totalRows * rowStride - BOX_GAP);
        if (visiblePageCount < feature.getAvailablePageCount()) {
            contentHeight += BOX_GAP + SHOW_MORE_HEIGHT;
        }
        double maxScroll = Math.max(0, contentHeight - viewportHeight);
        double step = Minecraft.getInstance().hasShiftDown() ? 16.0 : 48.0;
        state.scrollOffset = Math.clamp(state.scrollOffset - scrollY * step, 0.0, maxScroll);
        return true;
    }

    @Override
    public void removed() {
        searchTextCache.clear();
        lastShiftStack = ItemStack.EMPTY;
        VaultOverviewFeature.getInstance().closeOverview();
        super.removed();
    }
}
