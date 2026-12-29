package org.mixer.autoattack;

import com.mojang.blaze3d.platform.InputConstants;
import me.fauzanium.mixer.Mixer;
import me.fauzanium.mixer.config.MixerConfigScreen;
import me.fauzanium.mixer.config.ModConfig;
import me.fauzanium.mixer.core.Feature;
import me.fauzanium.mixer.core.ServerJoinCommandGuard;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.mixer.autoattack.config.AutoAttackConfig;
import org.mixer.autoattack.guard.AntiAfkMacroGuard;
import org.mixer.autoattack.gui.HudPositionEditorScreen;
import org.mixer.autoattack.hud.AutoAttackHudOverlay;
import org.mixer.autoattack.hud.PlayerHpTracker;
import org.mixer.autoattack.mixin.MinecraftAccessor;
import org.mixer.autoattack.skill.WeaponSkillManager;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

/**
 * Auto-Attack feature module: automatic cursor-aimed melee attacks, weapon skill cooldown HUD,
 * custom HP bar, buff/debuff icons, auto /feed, and dungeon anti-AFK/macro guard.
 */
public final class AutoAttackFeature implements Feature {
    public static final String ID = "auto_attack";
    private static final AutoAttackFeature INSTANCE = new AutoAttackFeature();

    private AutoAttackConfig config;
    private WeaponSkillManager skillManager;
    private PlayerHpTracker hpTracker;
    private AutoAttackHudOverlay hudOverlay;
    private AntiAfkMacroGuard antiAfkMacroGuard;

    private KeyMapping toggleKey;
    private KeyMapping configKey;
    private KeyMapping hudEditorKey;

    private final Map<Integer, PendingHitCandidate> pendingHitCandidates = new HashMap<>();
    private int ticksSinceLastAttack = 0;
    private long lastAutoFeedTimeMs = 0L;
    private boolean wasAutoFeedEnabled = false;
    private boolean sendingAutomatedCommand = false;
    private boolean openConfigNextTick = false;
    private boolean openHudEditorNextTick = false;

    private AutoAttackFeature() {
    }

    public static AutoAttackFeature getInstance() {
        return INSTANCE;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean isEnabled() {
        return this.config != null && this.config.enabled;
    }

    public AutoAttackConfig getConfig() {
        return this.config;
    }

    @Override
    public void register() {
        boolean migrated = false;
        if (!ModConfig.hasSection(ID)) {
            AutoAttackConfig legacy = AutoAttackConfig.tryLoadLegacyConfig();
            if (legacy != null) {
                this.config = legacy;
                migrated = true;
            }
        }
        if (this.config == null) {
            this.config = ModConfig.getSection(ID, AutoAttackConfig.class, AutoAttackConfig::new);
        }
        this.config.sanitize();
        ModConfig.setSection(ID, this.config);
        if (migrated) {
            ModConfig.save();
        }

        this.skillManager = new WeaponSkillManager();
        this.hpTracker = new PlayerHpTracker();
        this.hudOverlay = new AutoAttackHudOverlay(this.config, this.skillManager, this.hpTracker);
        this.antiAfkMacroGuard = new AntiAfkMacroGuard(this.config, this::disableFromGuard);

        KeyMapping.Category category = KeyMapping.Category.register(Mixer.id("mixer"));
        this.toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.mixer.autoattack.toggle", InputConstants.KEY_R, category));
        this.configKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.mixer.autoattack.config", InputConstants.KEY_O, category));
        this.hudEditorKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.mixer.autoattack.hud_editor", InputConstants.KEY_K, category));

        HudElementRegistry.replaceElement(VanillaHudElements.HEALTH_BAR, vanillaHealth -> (graphics, deltaTracker) -> {
            if (!this.config.customHpBarEnabled) {
                vanillaHealth.extractRenderState(graphics, deltaTracker);
            }
        });
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
            if (!overlay) {
                return true;
            }
            PlayerHpTracker.FilterOutcome outcome = this.hpTracker.inspectOverlayMessage(message, this.config.customHpBarEnabled);
            return !outcome.suppressCompletely();
        });
        ClientReceiveMessageEvents.MODIFY_GAME.register((message, overlay) -> {
            if (!overlay) {
                return message;
            }
            PlayerHpTracker.FilterOutcome outcome = this.hpTracker.inspectOverlayMessage(message, this.config.customHpBarEnabled);
            if (outcome.matchedHp() && outcome.cleanedComponent() != null) {
                return outcome.cleanedComponent();
            }
            return message;
        });
        HudElementRegistry.addFirst(Mixer.id("auto_attack_hud_back_layer"), this.hudOverlay::renderBackgroundHud);
        HudElementRegistry.addLast(Mixer.id("auto_attack_hud_front_layer"), this.hudOverlay::renderForegroundHud);
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) ->
                ScreenEvents.afterExtract(screen).register((scr, graphics, mouseX, mouseY, tickDelta) ->
                        this.hudOverlay.renderScreenHoverOverlay(scr, graphics, mouseX, mouseY)));
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndClientTick);
    }

    @Override
    public void buildConfig(ConfigBuilder builder) {
        ConfigCategory category = builder.getOrCreateCategory(Component.translatable("mixer.config.category.auto_attack"));
        ConfigEntryBuilder entryBuilder = builder.entryBuilder();

        category.addEntry(entryBuilder.startTextDescription(
                        Component.translatable("mixer.config.auto_attack.description"))
                .build());

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.auto_attack.enabled"),
                        this.config.enabled)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    this.config.enabled = val;
                    this.saveConfigSection();
                })
                .build());

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.auto_attack.show_hud_indicator"),
                        this.config.showHudIndicator)
                .setDefaultValue(false)
                .setSaveConsumer(val -> {
                    this.config.showHudIndicator = val;
                    this.saveConfigSection();
                })
                .build());

        SubCategoryBuilder combatSub = entryBuilder.startSubCategory(
                        Component.translatable("mixer.config.auto_attack.sub.combat"))
                .setExpanded(true);

        combatSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.auto_attack.use_weapon_cooldown"),
                        this.config.useWeaponCooldown)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    this.config.useWeaponCooldown = val;
                    this.saveConfigSection();
                })
                .build());

        combatSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.auto_attack.interval_ticks"),
                        this.config.intervalTicks, 0, 40)
                .setDefaultValue(4)
                .setSaveConsumer(val -> {
                    this.config.intervalTicks = val;
                    this.saveConfigSection();
                })
                .build());

        combatSub.add(entryBuilder.startDoubleField(
                        Component.translatable("mixer.config.auto_attack.max_range"),
                        this.config.maxRange)
                .setDefaultValue(17.0)
                .setMin(1.0)
                .setMax(25.0)
                .setSaveConsumer(val -> {
                    this.config.maxRange = val;
                    this.saveConfigSection();
                })
                .build());

        combatSub.add(entryBuilder.startEnumSelector(
                        Component.translatable("mixer.config.auto_attack.target_mode"),
                        AutoAttackConfig.TargetMode.class,
                        this.config.targetMode)
                .setDefaultValue(AutoAttackConfig.TargetMode.ALL_MOBS)
                .setEnumNameProvider(mode -> Component.translatable("mixer.config.auto_attack.target_mode." + mode.name().toLowerCase(Locale.ROOT)))
                .setSaveConsumer(val -> {
                    this.config.targetMode = val;
                    this.saveConfigSection();
                })
                .build());

        combatSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.auto_attack.pause_using_item"),
                        this.config.pauseWhileUsingItem)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    this.config.pauseWhileUsingItem = val;
                    this.saveConfigSection();
                })
                .build());

        category.addEntry(combatSub.build());

        SubCategoryBuilder hudSub = entryBuilder.startSubCategory(
                        Component.translatable("mixer.config.auto_attack.sub.hud"))
                .setExpanded(true);

        hudSub.add(entryBuilder.startEnumSelector(
                        Component.translatable("mixer.config.auto_attack.skill_notify_mode"),
                        AutoAttackConfig.SkillNotifyMode.class,
                        this.config.skillNotifyMode)
                .setDefaultValue(AutoAttackConfig.SkillNotifyMode.HUD_AND_SOUND)
                .setEnumNameProvider(mode -> Component.translatable("mixer.config.auto_attack.skill_notify_mode." + mode.name().toLowerCase(Locale.ROOT)))
                .setSaveConsumer(val -> {
                    this.config.skillNotifyMode = val;
                    this.saveConfigSection();
                })
                .build());

        hudSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.auto_attack.show_buff_icons"),
                        this.config.showBuffIconsAboveFood)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    this.config.showBuffIconsAboveFood = val;
                    this.saveConfigSection();
                })
                .build());

        hudSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.auto_attack.custom_hp_bar"),
                        this.config.customHpBarEnabled)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    this.config.customHpBarEnabled = val;
                    this.saveConfigSection();
                })
                .build());

        hudSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.auto_attack.hp_scale"),
                        this.config.hpBarScalePercent,
                        AutoAttackConfig.MIN_HUD_SCALE_PERCENT,
                        AutoAttackConfig.MAX_HUD_SCALE_PERCENT)
                .setDefaultValue(100)
                .setSaveConsumer(val -> {
                    this.config.hpBarScalePercent = val;
                    this.saveConfigSection();
                })
                .build());

        hudSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.auto_attack.buff_scale"),
                        this.config.buffHudScalePercent,
                        AutoAttackConfig.MIN_HUD_SCALE_PERCENT,
                        AutoAttackConfig.MAX_HUD_SCALE_PERCENT)
                .setDefaultValue(100)
                .setSaveConsumer(val -> {
                    this.config.buffHudScalePercent = val;
                    this.saveConfigSection();
                })
                .build());

        hudSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.auto_attack.skill_scale"),
                        this.config.skillHudScalePercent,
                        AutoAttackConfig.MIN_HUD_SCALE_PERCENT,
                        AutoAttackConfig.MAX_HUD_SCALE_PERCENT)
                .setDefaultValue(100)
                .setSaveConsumer(val -> {
                    this.config.skillHudScalePercent = val;
                    this.saveConfigSection();
                })
                .build());

        hudSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.auto_attack.hp_z_index"),
                        this.config.hpBarZIndex, -50, 50)
                .setDefaultValue(1)
                .setSaveConsumer(val -> {
                    this.config.hpBarZIndex = val;
                    this.saveConfigSection();
                })
                .build());

        hudSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.auto_attack.buff_z_index"),
                        this.config.buffHudZIndex, -50, 50)
                .setDefaultValue(2)
                .setSaveConsumer(val -> {
                    this.config.buffHudZIndex = val;
                    this.saveConfigSection();
                })
                .build());

        hudSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.auto_attack.skill_z_index"),
                        this.config.skillHudZIndex, -50, 50)
                .setDefaultValue(3)
                .setSaveConsumer(val -> {
                    this.config.skillHudZIndex = val;
                    this.saveConfigSection();
                })
                .build());

        hudSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.auto_attack.open_hud_editor"),
                        false)
                .setDefaultValue(false)
                .setYesNoTextSupplier(v -> Component.translatable(v ? "mixer.config.action.queued" : "mixer.config.action.open"))
                .setSaveConsumer(val -> {
                    if (val) {
                        this.openHudEditorNextTick = true;
                    }
                })
                .build());

        hudSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.auto_attack.reset_hud_positions"),
                        false)
                .setDefaultValue(false)
                .setYesNoTextSupplier(v -> Component.translatable(v ? "mixer.config.action.queued" : "mixer.config.action.open"))
                .setSaveConsumer(val -> {
                    if (val) {
                        this.config.resetHudPositions();
                        this.saveConfigSection();
                    }
                })
                .build());

        category.addEntry(hudSub.build());

        SubCategoryBuilder feedSub = entryBuilder.startSubCategory(
                        Component.translatable("mixer.config.auto_attack.sub.feed"))
                .setExpanded(false);

        feedSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.auto_attack.auto_feed_enabled"),
                        this.config.autoFeedEnabled)
                .setDefaultValue(false)
                .setSaveConsumer(val -> {
                    this.config.autoFeedEnabled = val;
                    this.saveConfigSection();
                })
                .build());

        feedSub.add(entryBuilder.startIntField(
                        Component.translatable("mixer.config.auto_attack.auto_feed_interval"),
                        this.config.autoFeedIntervalSeconds)
                .setDefaultValue(60)
                .setMin(5)
                .setMax(3600)
                .setSaveConsumer(val -> {
                    this.config.autoFeedIntervalSeconds = val;
                    this.saveConfigSection();
                })
                .build());

        feedSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.auto_attack.post_join_command_delay"),
                        this.config.postJoinCommandDelaySeconds, 0, 30)
                .setDefaultValue(5)
                .setSaveConsumer(val -> {
                    this.config.postJoinCommandDelaySeconds = val;
                    this.saveConfigSection();
                })
                .build());

        category.addEntry(feedSub.build());
    }

    public void saveConfigSection() {
        this.config.sanitize();
        ModConfig.setSection(ID, this.config);
    }

    public void saveConfigAndFlush() {
        this.saveConfigSection();
        ModConfig.save();
    }

    private void disableFromGuard() {
        this.config.enabled = false;
        this.saveConfigAndFlush();
    }

    public void requestOpenConfig() {
        this.openConfigNextTick = true;
    }

    public void requestOpenHudEditor() {
        this.openHudEditorNextTick = true;
    }

    public void setEnabled(Minecraft client, boolean enabled) {
        this.config.enabled = enabled;
        this.saveConfigAndFlush();
        this.sendToggleOverlay(client);
    }

    public void toggleEnabled(Minecraft client) {
        this.config.enabled = !this.config.enabled;
        this.saveConfigAndFlush();
        this.sendToggleOverlay(client);
    }

    private void sendToggleOverlay(Minecraft client) {
        if (client != null && client.player != null) {
            MutableComponent status = this.config.enabled
                    ? Component.literal("ON").withStyle(ChatFormatting.GREEN)
                    : Component.literal("OFF").withStyle(ChatFormatting.RED);
            MutableComponent detail = Component.literal(String.format(Locale.ROOT, " (Range: 0-%.1fm | Interval: %dt)", this.config.maxRange, this.config.intervalTicks))
                    .withStyle(ChatFormatting.GRAY);
            client.player.sendOverlayMessage(Component.literal("[Auto-Attack] ").withStyle(ChatFormatting.GOLD)
                    .append(status)
                    .append(this.config.enabled ? detail : Component.empty()));
        }
    }

    public static ActionBarFilterResult processIncomingActionBar(Component original) {
        if (INSTANCE.hpTracker == null || original == null) {
            return new ActionBarFilterResult(false, null);
        }
        PlayerHpTracker.FilterOutcome outcome = INSTANCE.hpTracker.inspectOverlayMessage(original, INSTANCE.config.customHpBarEnabled);
        if (outcome.suppressCompletely()) {
            return new ActionBarFilterResult(true, null);
        }
        if (outcome.matchedHp() && outcome.cleanedComponent() != null) {
            return new ActionBarFilterResult(true, outcome.cleanedComponent());
        }
        return new ActionBarFilterResult(false, null);
    }

    public static boolean isSendingAutomatedCommand() {
        return INSTANCE.sendingAutomatedCommand;
    }

    public static void onPlayerManualChatOrCommand() {
        if (INSTANCE.antiAfkMacroGuard != null) {
            INSTANCE.antiAfkMacroGuard.onManualChatOrCommand();
        }
    }

    public static void onClientRightClick(Minecraft client) {
        if (INSTANCE.skillManager == null || client.player == null || client.gui.screen() != null) {
            return;
        }
        if (client.gameMode == null || client.gameMode.isDestroying() || client.player.isHandsBusy()) {
            return;
        }
        INSTANCE.skillManager.onRightClick(client.player);
        if (client.level != null && INSTANCE.skillManager.hasAnyAttackSkillEquipped(client.player)) {
            INSTANCE.registerAimRayCandidates(client, client.player, 32.0, 0.8, 1500L);
        }
    }

    public static void onClientLeftClick(Minecraft client) {
        if (INSTANCE.skillManager == null || client.player == null || client.level == null || client.gui.screen() != null) {
            return;
        }
        LocalPlayer player = client.player;
        INSTANCE.skillManager.onLeftClickSwing(player);
        if (INSTANCE.skillManager.hasAnyAttackSkillEquipped(player)) {
            double weaponRange = INSTANCE.skillManager.getEffectiveWeaponRange(player.getMainHandItem(), Math.max(INSTANCE.config.maxRange, 22.0));
            HitResult hitResult = client.hitResult;
            if (hitResult instanceof EntityHitResult ehr) {
                INSTANCE.addPendingCandidateEntity(player, ehr.getEntity(), 900L);
            }
            INSTANCE.registerAimRayCandidates(client, player, weaponRange, 0.65, 1200L);
        }
    }

    public static void onDirectMeleeAttackPacket(Entity target) {
        if (INSTANCE.skillManager == null || target == null) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            return;
        }
        INSTANCE.addPendingCandidateEntity(player, target, 900L);
        AABB nearBox = target.getBoundingBox().inflate(1.25);
        for (Entity nearby : client.level.getEntities(player, nearBox, e -> INSTANCE.isHitTargetMob(player, e))) {
            INSTANCE.addPendingCandidateEntity(player, nearby, 900L);
        }
    }

    public static void onPlayerReleaseUsingItem() {
        if (INSTANCE.skillManager == null) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null || !INSTANCE.skillManager.hasAnyAttackSkillEquipped(player)) {
            return;
        }
        INSTANCE.registerAimRayCandidates(client, player, 48.0, 1.25, 2400L);
    }

    public static void onServerDamageEvent(ClientboundDamageEventPacket packet) {
        if (INSTANCE.skillManager == null) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            return;
        }
        Entity damaged = client.level.getEntity(packet.entityId());
        if (!INSTANCE.isHitTargetMob(player, damaged)) {
            return;
        }
        DamageSource source = packet.getSource(client.level);
        boolean directlyCausedByPlayer = source != null && (source.getEntity() == player || source.getDirectEntity() == player);
        if (directlyCausedByPlayer) {
            INSTANCE.pendingHitCandidates.remove(packet.entityId());
            INSTANCE.skillManager.onConfirmedMobHit(player);
            INSTANCE.antiAfkMacroGuard.recordAutoAttackMobStrike(damaged);
            return;
        }
        if ((source == null || source.getEntity() == null) && INSTANCE.consumeValidCandidate(packet.entityId())) {
            INSTANCE.skillManager.onConfirmedMobHit(player);
            INSTANCE.antiAfkMacroGuard.recordAutoAttackMobStrike(damaged);
        }
    }

    public static void onServerHurtAnimation(int entityId) {
        if (INSTANCE.skillManager == null) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            return;
        }
        Entity entity = client.level.getEntity(entityId);
        if (INSTANCE.isHitTargetMob(player, entity) && INSTANCE.consumeValidCandidate(entityId)) {
            INSTANCE.skillManager.onConfirmedMobHit(player);
            INSTANCE.antiAfkMacroGuard.recordAutoAttackMobStrike(entity);
        }
    }

    public static void onServerCritAnimation(int entityId) {
        onServerHurtAnimation(entityId);
    }

    private boolean consumeValidCandidate(int entityId) {
        PendingHitCandidate candidate = this.pendingHitCandidates.remove(entityId);
        return candidate != null && System.currentTimeMillis() <= candidate.expiresAtMs;
    }

    private void addPendingCandidateEntity(LocalPlayer player, Entity entity, long windowMs) {
        if (entity == null) {
            return;
        }
        Entity actual = entity;
        if (entity instanceof EnderDragonPart part && part.parentMob != null) {
            actual = part.parentMob;
        }
        if (!this.isHitTargetMob(player, actual)) {
            return;
        }
        float health = actual instanceof LivingEntity living ? living.getHealth() : -1.0f;
        int hurtTime = actual instanceof LivingEntity living ? living.hurtTime : 0;
        String customName = actual.getCustomName() != null ? actual.getCustomName().getString() : "";
        long expiresAt = System.currentTimeMillis() + windowMs;
        PendingHitCandidate existing = this.pendingHitCandidates.get(actual.getId());
        if (existing != null) {
            existing.expiresAtMs = Math.max(existing.expiresAtMs, expiresAt);
        } else {
            this.pendingHitCandidates.put(actual.getId(), new PendingHitCandidate(actual.getId(), health, hurtTime, customName, expiresAt));
        }
    }

    private void registerAimRayCandidates(Minecraft client, LocalPlayer player, double maxRange, double inflateRadius, long windowMs) {
        Vec3 eyePos = player.getEyePosition(1.0f);
        Vec3 viewVec = player.getViewVector(1.0f);
        Vec3 reachEnd = eyePos.add(viewVec.scale(maxRange));
        BlockHitResult blockHit = client.level.clip(new ClipContext(eyePos, reachEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 effectiveEnd = blockHit.getType() != HitResult.Type.MISS ? blockHit.getLocation() : reachEnd;
        AABB searchBox = player.getBoundingBox().expandTowards(viewVec.scale(maxRange)).inflate(inflateRadius + 1.0);
        List<Entity> candidates = client.level.getEntities(player, searchBox, e -> this.isHitTargetMob(player, e));
        for (Entity candidate : candidates) {
            AABB targetBox = candidate.getBoundingBox().inflate((double) candidate.getPickRadius() + inflateRadius);
            if (targetBox.contains(eyePos) || targetBox.clip(eyePos, effectiveEnd).isPresent()) {
                this.addPendingCandidateEntity(player, candidate, windowMs);
            }
        }
    }

    private void pollPendingHitCandidates(Minecraft client, LocalPlayer player) {
        if (this.pendingHitCandidates.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        boolean hitConfirmed = false;
        Iterator<Map.Entry<Integer, PendingHitCandidate>> it = this.pendingHitCandidates.entrySet().iterator();
        while (it.hasNext()) {
            PendingHitCandidate cand = it.next().getValue();
            if (now > cand.expiresAtMs) {
                it.remove();
                continue;
            }
            Entity entity = client.level.getEntity(cand.entityId);
            if (entity == null) {
                it.remove();
                hitConfirmed = true;
                continue;
            }
            if (!(entity instanceof LivingEntity living)) {
                continue;
            }
            boolean died = !living.isAlive();
            boolean healthDropped = cand.initialHealth > 0.0f && living.getHealth() < cand.initialHealth - 0.001f;
            boolean hurtSpiked = living.hurtTime > cand.initialHurtTime && living.hurtTime >= 7;
            String curName = entity.getCustomName() != null ? entity.getCustomName().getString() : "";
            boolean customHpNameChanged = !cand.initialCustomName.isEmpty() && !curName.isEmpty() && !curName.equals(cand.initialCustomName);
            if (died || healthDropped || hurtSpiked || customHpNameChanged) {
                it.remove();
                hitConfirmed = true;
            }
        }
        if (hitConfirmed) {
            this.skillManager.onConfirmedMobHit(player);
            this.antiAfkMacroGuard.recordAutoAttackMobStrike(null);
        }
    }

    private boolean isHitTargetMob(LocalPlayer player, Entity entity) {
        if (entity == null || entity == player || entity == player.getVehicle()) {
            return false;
        }
        if (entity instanceof ItemEntity || entity instanceof ExperienceOrb || entity instanceof ArmorStand) {
            return false;
        }
        if (entity instanceof EnderDragonPart dragonPart) {
            return dragonPart.parentMob != null;
        }
        return entity instanceof Mob || entity instanceof LivingEntity;
    }

    private void onEndClientTick(Minecraft client) {
        if (client.player == null || client.getConnection() == null || client.level == null) {
            this.pendingHitCandidates.clear();
            this.wasAutoFeedEnabled = false;
            this.antiAfkMacroGuard.tick(client, null);
            return;
        }

        Entity aimedMobForGuard = null;
        this.pollPendingHitCandidates(client, client.player);
        if (this.config.enabled && this.antiAfkMacroGuard.isInDungeonWorld(client)) {
            EntityHitResult previewHit = this.findTargetInFrontOfCursor(client, client.player, this.config.maxRange);
            if (previewHit != null) {
                aimedMobForGuard = previewHit.getEntity();
            }
        }
        this.antiAfkMacroGuard.tick(client, aimedMobForGuard);

        this.skillManager.tick(client, this.config);
        this.tickAutoFeed(client);

        if (this.openHudEditorNextTick && client.gui.screen() == null) {
            this.openHudEditorNextTick = false;
            client.setScreenAndShow(new HudPositionEditorScreen(null, this.config, this.hudOverlay, this::saveConfigAndFlush));
            return;
        }
        if (this.openConfigNextTick && client.gui.screen() == null) {
            this.openConfigNextTick = false;
            client.setScreenAndShow(MixerConfigScreen.create(null));
            return;
        }

        while (this.toggleKey.consumeClick()) {
            this.toggleEnabled(client);
        }
        while (this.configKey.consumeClick()) {
            if (client.gui.screen() == null) {
                client.setScreenAndShow(MixerConfigScreen.create(null));
            }
        }
        while (this.hudEditorKey.consumeClick()) {
            if (client.gui.screen() == null) {
                client.setScreenAndShow(new HudPositionEditorScreen(null, this.config, this.hudOverlay, this::saveConfigAndFlush));
            }
        }

        ++this.ticksSinceLastAttack;
        if (!this.config.enabled) {
            return;
        }
        LocalPlayer player = client.player;
        if (client.gameMode == null || client.gui.screen() != null) {
            return;
        }
        if (!player.isAlive() || player.isSpectator()) {
            return;
        }
        if (this.config.pauseWhileUsingItem && player.isUsingItem()) {
            return;
        }
        if (client.options.keyAttack.isDown() && client.gameMode.isDestroying()) {
            return;
        }
        if (this.ticksSinceLastAttack < this.config.intervalTicks) {
            return;
        }
        if (this.config.useWeaponCooldown && player.getAttackStrengthScale(0.5f) < 1.0f) {
            return;
        }
        EntityHitResult targetHit = this.findTargetInFrontOfCursor(client, player, this.config.maxRange);
        if (targetHit == null) {
            return;
        }
        this.triggerLeftClickBasicAttack(client, player, targetHit);
    }

    private void tickAutoFeed(Minecraft client) {
        if (!this.config.autoFeedEnabled) {
            this.wasAutoFeedEnabled = false;
            return;
        }
        LocalPlayer player = client.player;
        if (player == null || client.level == null || client.getConnection() == null || !player.isAlive()) {
            return;
        }
        if (!ServerJoinCommandGuard.canSendAutomatedCommands(client)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!this.wasAutoFeedEnabled) {
            this.wasAutoFeedEnabled = true;
            this.lastAutoFeedTimeMs = now;
            this.sendAutomatedCommand(client, "feed");
            return;
        }
        long intervalMs = Math.max(5L, this.config.autoFeedIntervalSeconds) * 1000L;
        if (now - this.lastAutoFeedTimeMs >= intervalMs) {
            this.lastAutoFeedTimeMs = now;
            this.sendAutomatedCommand(client, "feed");
        }
    }

    private void sendAutomatedCommand(Minecraft client, String command) {
        if (client.getConnection() == null) {
            return;
        }
        this.sendingAutomatedCommand = true;
        try {
            client.getConnection().sendCommand(command);
        } finally {
            this.sendingAutomatedCommand = false;
        }
    }

    private EntityHitResult findTargetInFrontOfCursor(Minecraft client, LocalPlayer player, double maxRange) {
        Vec3 eyePos = player.getEyePosition(1.0f);
        Vec3 viewVec = player.getViewVector(1.0f);
        Vec3 reachEnd = eyePos.add(viewVec.scale(maxRange));
        BlockHitResult blockHit = client.level.clip(new ClipContext(eyePos, reachEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 effectiveEnd = blockHit.getType() != HitResult.Type.MISS ? blockHit.getLocation() : reachEnd;
        double maxDistanceSq = eyePos.distanceToSqr(effectiveEnd);
        AABB searchBox = player.getBoundingBox().expandTowards(viewVec.scale(maxRange)).inflate(1.0);
        EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(player, eyePos, effectiveEnd, searchBox, entity -> this.isValidTarget(player, entity), maxDistanceSq);
        if (entityHit == null) {
            return null;
        }
        if (eyePos.distanceToSqr(entityHit.getLocation()) > maxRange * maxRange + 1.0E-6) {
            return null;
        }
        return entityHit;
    }

    private boolean isValidTarget(LocalPlayer player, Entity entity) {
        if (entity == null || entity == player || entity == player.getVehicle()) {
            return false;
        }
        if (!entity.isAlive() || entity.isSpectator() || !entity.isPickable()) {
            return false;
        }
        if (entity instanceof ItemEntity || entity instanceof ExperienceOrb || entity instanceof ArmorStand) {
            return false;
        }
        if (entity instanceof EnderDragonPart dragonPart) {
            return dragonPart.parentMob != null && dragonPart.parentMob.isAlive();
        }
        return switch (this.config.targetMode) {
            case ALL_MOBS -> entity instanceof Mob;
            case HOSTILE_ONLY -> entity instanceof Enemy && entity instanceof LivingEntity;
            case ALL_LIVING -> entity instanceof LivingEntity;
        };
    }

    private void triggerLeftClickBasicAttack(Minecraft client, LocalPlayer player, EntityHitResult targetHit) {
        MinecraftAccessor accessor = (MinecraftAccessor) client;
        accessor.mixer$autoattack$setMissTime(0);
        HitResult previousHitResult = client.hitResult;
        Entity targetEntity = targetHit.getEntity();
        try {
            if (player.isWithinEntityInteractionRange(targetEntity, 0.0)) {
                if (!(previousHitResult instanceof EntityHitResult)) {
                    client.hitResult = targetHit;
                }
            } else if (previousHitResult != null && previousHitResult.getType() == HitResult.Type.BLOCK) {
                Vec3 eyePos = player.getEyePosition(1.0f);
                client.hitResult = BlockHitResult.miss(eyePos, Direction.UP, BlockPos.containing(eyePos));
            }
            accessor.mixer$autoattack$invokeStartAttack();
            this.ticksSinceLastAttack = 0;
            this.antiAfkMacroGuard.recordAutoAttackMobStrike(targetEntity);
        } finally {
            client.hitResult = previousHitResult;
        }
    }

    public record ActionBarFilterResult(boolean cancelOriginal, Component replacement) {
    }

    private static final class PendingHitCandidate {
        final int entityId;
        final float initialHealth;
        final int initialHurtTime;
        final String initialCustomName;
        long expiresAtMs;

        PendingHitCandidate(int entityId, float initialHealth, int initialHurtTime, String initialCustomName, long expiresAtMs) {
            this.entityId = entityId;
            this.initialHealth = initialHealth;
            this.initialHurtTime = initialHurtTime;
            this.initialCustomName = initialCustomName;
            this.expiresAtMs = expiresAtMs;
        }
    }
}
