package org.mixer.autoattack.gui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.mixer.autoattack.config.AutoAttackConfig;
import org.mixer.autoattack.hud.AutoAttackHudOverlay;
import org.mixer.autoattack.hud.PlayerHpTracker;
import org.mixer.autoattack.skill.WeaponSkillManager;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

/**
 * Interactive drag-and-drop HUD position and Z-index editor for Auto-Attack HUD elements.
 */
public final class HudPositionEditorScreen extends Screen {
    private final Screen parent;
    private final AutoAttackConfig config;
    private final AutoAttackHudOverlay hudOverlay;
    private final Runnable onSaveConfig;
    private DragTarget activeDrag = DragTarget.NONE;
    private DragTarget selectedTarget = DragTarget.HP_BAR_HUD;
    private int grabOffsetX = 0;
    private int grabOffsetY = 0;

    public HudPositionEditorScreen(Screen parent, AutoAttackConfig config, AutoAttackHudOverlay hudOverlay, Runnable onSaveConfig) {
        super(Component.translatable("mixer.auto_attack.hud_editor.title"));
        this.parent = parent;
        this.config = config;
        this.hudOverlay = hudOverlay;
        this.onSaveConfig = onSaveConfig;
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;
        int topY = 7;
        this.addRenderableWidget(Button.builder(Component.literal("Size -"), button -> this.adjustTargetScale(this.selectedTarget, -5))
                .bounds(centerX - 196, topY, 44, 18)
                .tooltip(Tooltip.create(Component.literal("Decrease size of selected HUD element (-5%)")))
                .build());
        this.addRenderableWidget(Button.builder(Component.literal("Size +"), button -> this.adjustTargetScale(this.selectedTarget, 5))
                .bounds(centerX - 149, topY, 44, 18)
                .tooltip(Tooltip.create(Component.literal("Increase size of selected HUD element (+5%)")))
                .build());
        this.addRenderableWidget(Button.builder(Component.literal("Z -"), button -> this.adjustTargetZIndex(this.selectedTarget, -1))
                .bounds(centerX - 101, topY, 32, 18)
                .tooltip(Tooltip.create(Component.literal("Decrease Z-Index of selected element (-1 layer)")))
                .build());
        this.addRenderableWidget(Button.builder(Component.literal("Z +"), button -> this.adjustTargetZIndex(this.selectedTarget, 1))
                .bounds(centerX - 66, topY, 32, 18)
                .tooltip(Tooltip.create(Component.literal("Increase Z-Index of selected element (+1 layer)")))
                .build());
        this.addRenderableWidget(Button.builder(Component.literal("Reset All"), button -> {
            this.config.resetHudPositions();
            this.onSaveConfig.run();
        }).bounds(centerX - 30, topY, 96, 18).build());
        this.addRenderableWidget(Button.builder(Component.literal("Save & Done"), button -> this.onClose())
                .bounds(centerX + 70, topY, 122, 18)
                .build());
    }

    private void adjustTargetScale(DragTarget target, int deltaPercent) {
        if (target == DragTarget.NONE || deltaPercent == 0) {
            return;
        }
        int min = AutoAttackConfig.MIN_HUD_SCALE_PERCENT;
        int max = AutoAttackConfig.MAX_HUD_SCALE_PERCENT;
        switch (target) {
            case HP_BAR_HUD -> this.config.hpBarScalePercent = Math.clamp(this.config.hpBarScalePercent + deltaPercent, min, max);
            case BUFF_HUD -> this.config.buffHudScalePercent = Math.clamp(this.config.buffHudScalePercent + deltaPercent, min, max);
            case SKILL_HUD -> this.config.skillHudScalePercent = Math.clamp(this.config.skillHudScalePercent + deltaPercent, min, max);
            case NONE -> {
            }
        }
        this.onSaveConfig.run();
    }

    private void adjustTargetZIndex(DragTarget target, int delta) {
        if (target == DragTarget.NONE || delta == 0) {
            return;
        }
        switch (target) {
            case HP_BAR_HUD -> this.config.hpBarZIndex = Math.clamp(this.config.hpBarZIndex + delta, -50, 50);
            case BUFF_HUD -> this.config.buffHudZIndex = Math.clamp(this.config.buffHudZIndex + delta, -50, 50);
            case SKILL_HUD -> this.config.skillHudZIndex = Math.clamp(this.config.skillHudZIndex + delta, -50, 50);
            case NONE -> {
            }
        }
        this.onSaveConfig.run();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0x38000000);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        if (this.activeDrag != DragTarget.NONE) {
            graphics.fill(this.width / 2, 0, this.width / 2 + 1, this.height, 0x33FFFFFF);
            graphics.fill(0, this.height / 2, this.width, this.height / 2 + 1, 0x33FFFFFF);
        }
        graphics.centeredText(this.font, Component.literal("Drag: Move | Scroll / [Size-][Size+]: Resize | [Z-][Z+]: Layer | Right Click: Reset"), this.width / 2, 29, -2039584);
        LocalPlayer player = this.minecraft != null ? this.minecraft.player : null;
        AutoAttackHudOverlay.IconHitBox[] hoveredBuffHolder = new AutoAttackHudOverlay.IconHitBox[1];
        List<EditorElementLayout> layouts = this.buildEditorLayouts(graphics, player, mouseX, mouseY, hoveredBuffHolder);
        List<EditorElementLayout> renderOrder = new ArrayList<>(layouts);
        renderOrder.sort(Comparator.comparingInt(EditorElementLayout::zIndex));
        for (EditorElementLayout elem : renderOrder) {
            graphics.nextStratum();
            boolean hovered = elem.grabArea().contains(mouseX, mouseY);
            boolean active = this.activeDrag == elem.target() || this.selectedTarget == elem.target();
            this.drawDragFrame(graphics, elem.contentBounds(), elem.title(), elem.scalePercent(), elem.zIndex(), hovered || active, elem.accentColor());
            elem.renderContent().run();
        }
        if (hoveredBuffHolder[0] != null && this.activeDrag == DragTarget.NONE) {
            graphics.nextStratum();
            graphics.setComponentTooltipForNextFrame(this.font, AutoAttackHudOverlay.buildTooltipLines(hoveredBuffHolder[0].entry()), mouseX, mouseY);
        }
    }

    private List<EditorElementLayout> buildEditorLayouts(GuiGraphicsExtractor graphics, LocalPlayer player, int mouseX, int mouseY, AutoAttackHudOverlay.IconHitBox[] hoveredBuffOut) {
        List<EditorElementLayout> list = new ArrayList<>(3);
        AutoAttackHudOverlay.HudBounds hpBounds = this.hudOverlay.computeHpHudBounds(this.width, this.height);
        String hpTitle = "Healthbar";
        AutoAttackHudOverlay.HudBounds hpGrab = this.computeInteractiveGrabBounds(hpBounds, hpTitle, this.config.hpBarScalePercent, this.config.hpBarZIndex);
        list.add(new EditorElementLayout(DragTarget.HP_BAR_HUD, this.config.hpBarScalePercent, this.config.hpBarZIndex, hpBounds, hpGrab, hpTitle, -41346, () -> {
            if (graphics != null) {
                PlayerHpTracker.HpSnapshot hpSnap = this.hudOverlay.getEditorHpSnapshot(player);
                this.hudOverlay.drawHpBarAt(graphics, this.font, hpSnap, hpBounds.x(), hpBounds.y());
            }
        }));

        List<AutoAttackHudOverlay.BuffIconEntry> buffEntries = this.hudOverlay.getEditorBuffEntries(player);
        List<AutoAttackHudOverlay.IconHitBox> buffBoxes = this.hudOverlay.layoutBuffIcons(player, buffEntries, this.width, this.height);
        AutoAttackHudOverlay.HudBounds buffBounds = this.computeCombinedBuffBounds(player, buffBoxes);
        String buffTitle = "Buff/Debuff";
        AutoAttackHudOverlay.HudBounds buffGrab = this.computeInteractiveGrabBounds(buffBounds, buffTitle, this.config.buffHudScalePercent, this.config.buffHudZIndex);
        list.add(new EditorElementLayout(DragTarget.BUFF_HUD, this.config.buffHudScalePercent, this.config.buffHudZIndex, buffBounds, buffGrab, buffTitle, -11141240, () -> {
            if (graphics != null) {
                for (AutoAttackHudOverlay.IconHitBox box : buffBoxes) {
                    boolean iconHover = this.activeDrag == DragTarget.NONE && box.contains(mouseX, mouseY);
                    if (iconHover && hoveredBuffOut != null) {
                        hoveredBuffOut[0] = box;
                    }
                    this.hudOverlay.drawBuffIconBox(graphics, box, iconHover);
                }
            }
        }));

        List<WeaponSkillManager.HudSkillEntry> skillEntries = this.hudOverlay.getEditorSkillEntries(player);
        AutoAttackHudOverlay.HudBounds skillBounds = this.hudOverlay.computeSkillHudBounds(this.font, skillEntries, this.width, this.height);
        String skillTitle = "Cooldown Weapon";
        AutoAttackHudOverlay.HudBounds skillGrab = this.computeInteractiveGrabBounds(skillBounds, skillTitle, this.config.skillHudScalePercent, this.config.skillHudZIndex);
        list.add(new EditorElementLayout(DragTarget.SKILL_HUD, this.config.skillHudScalePercent, this.config.skillHudZIndex, skillBounds, skillGrab, skillTitle, -16718337, () -> {
            if (graphics != null) {
                this.hudOverlay.drawSkillCardsAt(graphics, this.font, skillEntries, skillBounds.x(), skillBounds.y(), skillBounds.width());
            }
        }));
        return list;
    }

    private static String formatDragTag(String label, AutoAttackHudOverlay.HudBounds bounds, int scalePercent, int zIndex) {
        return label + " [" + scalePercent + "% | Z:" + zIndex + " | " + bounds.x() + "," + bounds.y() + "]";
    }

    private AutoAttackHudOverlay.HudBounds computeInteractiveGrabBounds(AutoAttackHudOverlay.HudBounds bounds, String label, int scalePercent, int zIndex) {
        int pad = 4;
        int fx = bounds.x() - pad;
        int fy = bounds.y() - pad;
        int fw = bounds.width() + pad * 2;
        int fh = bounds.height() + pad * 2;
        String tag = formatDragTag(label, bounds, scalePercent, zIndex);
        int labelWidth = this.font.width(tag) + 6;
        int labelX = Math.clamp(fx, 2, Math.max(2, this.width - labelWidth - 2));
        int labelY = fy >= 14 ? fy - 11 : fy + fh + 2;
        int minX = Math.min(fx, labelX);
        int minY = Math.min(fy, labelY);
        int maxX = Math.max(fx + fw, labelX + labelWidth);
        int maxY = Math.max(fy + fh, labelY + 10);
        return new AutoAttackHudOverlay.HudBounds(minX, minY, maxX - minX, maxY - minY);
    }

    private void drawDragFrame(GuiGraphicsExtractor graphics, AutoAttackHudOverlay.HudBounds bounds, String label, int scalePercent, int zIndex, boolean highlighted, int accentColor) {
        int pad = 3;
        int fx = bounds.x() - pad;
        int fy = bounds.y() - pad;
        int fw = bounds.width() + pad * 2;
        int fh = bounds.height() + pad * 2;
        graphics.fill(fx, fy, fx + fw, fy + fh, highlighted ? 0x44FFFFFF : 0x22000000);
        graphics.outline(fx, fy, fw, fh, highlighted ? accentColor : -1426063361);
        String tag = formatDragTag(label, bounds, scalePercent, zIndex);
        int labelWidth = this.font.width(tag) + 6;
        int labelX = Math.clamp(fx, 2, Math.max(2, this.width - labelWidth - 2));
        int labelY = fy >= 14 ? fy - 11 : fy + fh + 2;
        graphics.fill(labelX, labelY, labelX + labelWidth, labelY + 10, -871690473);
        graphics.text(this.font, Component.literal(tag), labelX + 3, labelY + 1, highlighted ? accentColor : -2236963, false);
    }

    private AutoAttackHudOverlay.HudBounds computeCombinedBuffBounds(LocalPlayer player, List<AutoAttackHudOverlay.IconHitBox> boxes) {
        AutoAttackHudOverlay.HudBounds anchor = this.hudOverlay.computeBuffAnchorBounds(player, this.width, this.height);
        if (boxes.isEmpty()) {
            return anchor;
        }
        int minX = anchor.x();
        int minY = anchor.y();
        int maxX = anchor.x() + anchor.width();
        int maxY = anchor.y() + anchor.height();
        for (AutoAttackHudOverlay.IconHitBox b : boxes) {
            minX = Math.min(minX, b.x());
            minY = Math.min(minY, b.y());
            maxX = Math.max(maxX, b.x() + b.size());
            maxY = Math.max(maxY, b.y() + b.size());
        }
        return new AutoAttackHudOverlay.HudBounds(minX, minY, maxX - minX, maxY - minY);
    }

    private EditorElementLayout pickTopmostElementAt(double mx, double my) {
        LocalPlayer player = this.minecraft != null ? this.minecraft.player : null;
        List<EditorElementLayout> layouts = this.buildEditorLayouts(null, player, (int) mx, (int) my, null);
        layouts.sort(Comparator.comparingInt(EditorElementLayout::zIndex).reversed());
        for (EditorElementLayout elem : layouts) {
            if (elem.grabArea().contains(mx, my)) {
                return elem;
            }
        }
        return null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        double mx = event.x();
        double my = event.y();
        int btn = event.button();
        EditorElementLayout picked = this.pickTopmostElementAt(mx, my);
        LocalPlayer player = this.minecraft != null ? this.minecraft.player : null;
        if (btn == InputConstants.MOUSE_BUTTON_LEFT) {
            if (picked != null) {
                this.activeDrag = picked.target();
                this.selectedTarget = picked.target();
                if (picked.target() == DragTarget.BUFF_HUD) {
                    AutoAttackHudOverlay.HudBounds buffAnchor = this.hudOverlay.computeBuffAnchorBounds(player, this.width, this.height);
                    this.grabOffsetX = (int) Math.round(mx) - buffAnchor.x();
                    this.grabOffsetY = (int) Math.round(my) - buffAnchor.y();
                } else {
                    this.grabOffsetX = (int) Math.round(mx) - picked.contentBounds().x();
                    this.grabOffsetY = (int) Math.round(my) - picked.contentBounds().y();
                }
                this.setDragging(true);
                return true;
            }
            this.selectedTarget = DragTarget.NONE;
        } else if (btn == InputConstants.MOUSE_BUTTON_RIGHT && picked != null) {
            switch (picked.target()) {
                case HP_BAR_HUD -> {
                    this.config.customHpHudPos = false;
                    this.config.hpBarZIndex = 1;
                    this.config.hpBarScalePercent = 100;
                }
                case BUFF_HUD -> {
                    this.config.customBuffHudPos = false;
                    this.config.buffHudZIndex = 2;
                    this.config.buffHudScalePercent = 100;
                }
                case SKILL_HUD -> {
                    this.config.customSkillHudPos = false;
                    this.config.skillHudZIndex = 3;
                    this.config.skillHudScalePercent = 100;
                }
                case NONE -> {
                }
            }
            this.onSaveConfig.run();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0.0) {
            EditorElementLayout hovered = this.pickTopmostElementAt(mouseX, mouseY);
            DragTarget target = hovered != null ? hovered.target() : this.selectedTarget;
            if (target != DragTarget.NONE) {
                this.selectedTarget = target;
                this.adjustTargetScale(target, scrollY > 0.0 ? 5 : -5);
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (this.activeDrag != DragTarget.NONE && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            this.updateDraggedPosition(event.x(), event.y());
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        if (this.activeDrag != DragTarget.NONE) {
            this.updateDraggedPosition(mouseX, mouseY);
        }
        super.mouseMoved(mouseX, mouseY);
    }

    private void updateDraggedPosition(double mouseX, double mouseY) {
        int targetX = (int) Math.round(mouseX) - this.grabOffsetX;
        int targetY = (int) Math.round(mouseY) - this.grabOffsetY;
        LocalPlayer player = this.minecraft != null ? this.minecraft.player : null;
        if (this.activeDrag == DragTarget.HP_BAR_HUD) {
            this.hudOverlay.applyCustomHpHudTopLeft(targetX, targetY, this.width, this.height);
        } else if (this.activeDrag == DragTarget.SKILL_HUD) {
            List<WeaponSkillManager.HudSkillEntry> skillEntries = this.hudOverlay.getEditorSkillEntries(player);
            AutoAttackHudOverlay.HudBounds skillBounds = this.hudOverlay.computeSkillHudBounds(this.font, skillEntries, this.width, this.height);
            this.hudOverlay.applyCustomSkillHudTopLeft(targetX, targetY, skillBounds.width(), skillBounds.height(), this.width, this.height);
        } else if (this.activeDrag == DragTarget.BUFF_HUD) {
            this.hudOverlay.applyCustomBuffAnchorTopLeft(targetX, targetY, this.width, this.height);
        }
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (this.activeDrag != DragTarget.NONE && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            this.activeDrag = DragTarget.NONE;
            this.setDragging(false);
            this.onSaveConfig.run();
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (this.selectedTarget != DragTarget.NONE) {
            int key = event.key();
            if (key == InputConstants.KEY_EQUALS) {
                this.adjustTargetScale(this.selectedTarget, 5);
                return true;
            }
            if (key == InputConstants.KEY_MINUS) {
                this.adjustTargetScale(this.selectedTarget, -5);
                return true;
            }
            if (key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_RBRACKET) {
                this.adjustTargetZIndex(this.selectedTarget, 1);
                return true;
            }
            if (key == InputConstants.KEY_PAGEDOWN || key == InputConstants.KEY_LBRACKET) {
                this.adjustTargetZIndex(this.selectedTarget, -1);
                return true;
            }
            int step = event.hasShiftDown() ? 5 : 1;
            int dx = 0;
            int dy = 0;
            if (key == InputConstants.KEY_LEFT) {
                dx = -step;
            } else if (key == InputConstants.KEY_RIGHT) {
                dx = step;
            } else if (key == InputConstants.KEY_UP) {
                dy = -step;
            } else if (key == InputConstants.KEY_DOWN) {
                dy = step;
            }
            if (dx != 0 || dy != 0) {
                LocalPlayer player = this.minecraft != null ? this.minecraft.player : null;
                if (this.selectedTarget == DragTarget.HP_BAR_HUD) {
                    AutoAttackHudOverlay.HudBounds b = this.hudOverlay.computeHpHudBounds(this.width, this.height);
                    this.hudOverlay.applyCustomHpHudTopLeft(b.x() + dx, b.y() + dy, this.width, this.height);
                } else if (this.selectedTarget == DragTarget.SKILL_HUD) {
                    List<WeaponSkillManager.HudSkillEntry> skillEntries = this.hudOverlay.getEditorSkillEntries(player);
                    AutoAttackHudOverlay.HudBounds b = this.hudOverlay.computeSkillHudBounds(this.font, skillEntries, this.width, this.height);
                    this.hudOverlay.applyCustomSkillHudTopLeft(b.x() + dx, b.y() + dy, b.width(), b.height(), this.width, this.height);
                } else if (this.selectedTarget == DragTarget.BUFF_HUD) {
                    AutoAttackHudOverlay.HudBounds b = this.hudOverlay.computeBuffAnchorBounds(player, this.width, this.height);
                    this.hudOverlay.applyCustomBuffAnchorTopLeft(b.x() + dx, b.y() + dy, this.width, this.height);
                }
                this.onSaveConfig.run();
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        this.activeDrag = DragTarget.NONE;
        this.onSaveConfig.run();
        if (this.minecraft != null) {
            this.minecraft.setScreenAndShow(this.parent);
        }
    }

    private enum DragTarget {
        NONE,
        HP_BAR_HUD,
        BUFF_HUD,
        SKILL_HUD
    }

    private record EditorElementLayout(DragTarget target, int scalePercent, int zIndex, AutoAttackHudOverlay.HudBounds contentBounds, AutoAttackHudOverlay.HudBounds grabArea, String title, int accentColor, Runnable renderContent) {
    }
}
