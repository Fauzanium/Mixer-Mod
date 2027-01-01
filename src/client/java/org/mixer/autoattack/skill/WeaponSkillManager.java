package org.mixer.autoattack.skill;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.phys.AABB;
import org.mixer.autoattack.config.AutoAttackConfig;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

/**
 * Parses weapon lore for skill triggers and cooldowns, and tracks active skill cooldown state.
 */
public final class WeaponSkillManager {
    private static final Pattern LEGACY_COLOR_PATTERN = Pattern.compile("(?i)\u00a7[0-9A-FK-ORX]");
    private static final Pattern PUA_GLYPH_PATTERN = Pattern.compile("[\\uE000-\\uF8FF]");
    private static final Pattern LEADING_DECORATION_PATTERN = Pattern.compile("^[^\\p{L}\\p{N}\\[]+");
    private static final Pattern STAT_EXCLUSION_PATTERN = Pattern.compile("(?i)^attack\\s+(?:speed|damage|range|power|bonus|rate|rating)\\s*[:=].*$");
    private static final Pattern SHIFT_RIGHT_CLICK_PATTERN = Pattern.compile("(?i)^(?:shift\\s*\\+?\\s*right[\\s-]*click|sneak\\s*\\+?\\s*right[\\s-]*click|shift\\s*\\+?\\s*klik\\s*kanan)\\s*[:\\-]\\s*(.+)$");
    private static final Pattern RIGHT_CLICK_PATTERN = Pattern.compile("(?i)^(?:\\[\\s*right[\\s-]*click\\s*\\]\\s*:?|right[\\s-]*click|klik\\s*kanan|active|skill|ability)\\s*[:\\-]\\s*(.+)$");
    private static final Pattern SHIFT_LEFT_CLICK_PATTERN = Pattern.compile("(?i)^(?:shift\\s*\\+?\\s*left[\\s-]*click|sneak\\s*\\+?\\s*left[\\s-]*click|shift\\s*\\+?\\s*klik\\s*kiri)\\s*[:\\-]\\s*(.+)$");
    private static final Pattern LEFT_CLICK_PATTERN = Pattern.compile("(?i)^(?:\\[\\s*left[\\s-]*click\\s*\\]\\s*:?|left[\\s-]*click|klik\\s*kiri)\\s*[:\\-]\\s*(.+)$");
    private static final Pattern ATTACK_PATTERN = Pattern.compile("(?i)^(?:\\[\\s*(?:attack|on[\\s-]*hit|on[\\s-]*attack|passive)\\s*\\]\\s*:?\\s*(.+)|(?:attack|on[\\s-]*attack|on[\\s-]*hit|hit|basic[\\s-]*attack|normal[\\s-]*attack|melee[\\s-]*attack|ranged[\\s-]*attack|magic[\\s-]*attack|physical[\\s-]*attack|attack[\\s-]*skill|attack[\\s-]*effect|hit[\\s-]*effect|when[\\s-]*attack|when[\\s-]*hit|passive|passive[\\s-]*attack|serangan|saat[\\s-]*menyerang)\\s*[:\\-]\\s*(.+))$");
    private static final Pattern SNEAK_PATTERN = Pattern.compile("(?i)^(?:shift|sneak|jongkok)\\s*[:\\-]\\s*(.+)$");
    private static final Pattern COOLDOWN_PATTERN = Pattern.compile("(?i)^.*?\\bcooldown\\s*[:=]\\s*([0-9]+(?:[.,][0-9]+)?).*$");
    private static final Pattern DURATION_PATTERN = Pattern.compile("(?i)^.*?\\bduration\\s*[:=]\\s*([0-9]+(?:[.,][0-9]+)?).*$");
    private static final Pattern WEAPON_RANGE_PATTERN = Pattern.compile("(?i)^.*?\\brange\\s*[:=]\\s*([0-9]+(?:[.,][0-9]+)?).*$");
    private static final Pattern DEBUFF_KEYWORD_PATTERN = Pattern.compile("(?i)\\b(weaken|weak|curse|cursed|poison|slow|bleed|burn|wither|stun|blind|vulnerable|hex|debuff|decay|corrupt|silence|fear|freeze)\\b");
    private static final Pattern LEAP_SKILL_PATTERN = Pattern.compile("(?i)\\bleap\\b");

    private final Map<String, CooldownState> cooldownStates = new LinkedHashMap<>();
    private final Map<Integer, List<ParsedSkill>> parseCache = new HashMap<>();
    private boolean wasShiftDown = false;

    public void tick(Minecraft client, AutoAttackConfig config) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            this.wasShiftDown = false;
            return;
        }
        boolean shiftDown = player.isShiftKeyDown();
        if (shiftDown && !this.wasShiftDown && client.gameMode != null && !player.isSpectator()) {
            this.tryTriggerHandSkills(player, player.getMainHandItem(), HandSlot.MAIN_HAND, TriggerType.SNEAK);
            this.tryTriggerHandSkills(player, player.getOffhandItem(), HandSlot.OFF_HAND, TriggerType.SNEAK);
        }
        this.wasShiftDown = shiftDown;
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, CooldownState>> cdIter = this.cooldownStates.entrySet().iterator();
        while (cdIter.hasNext()) {
            CooldownState state = cdIter.next().getValue();
            if (!state.notifiedReady && now >= state.endMs) {
                state.notifiedReady = true;
                state.readyHighlightUntilMs = now + 3500L;
                if (config.skillNotifyMode.playSound()) {
                    client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.25f, 0.85f));
                }
            }
            if (state.notifiedReady && now > state.readyHighlightUntilMs + 60000L) {
                cdIter.remove();
            }
        }
        if (this.parseCache.size() > 128) {
            this.parseCache.clear();
        }
    }

    public void onRightClick(LocalPlayer player) {
        if (player == null || !player.isAlive() || player.isSpectator()) {
            return;
        }
        boolean sneaking = player.isShiftKeyDown();
        this.triggerRightClickForHand(player, player.getMainHandItem(), HandSlot.MAIN_HAND, sneaking);
        this.triggerRightClickForHand(player, player.getOffhandItem(), HandSlot.OFF_HAND, sneaking);
    }

    private void triggerRightClickForHand(LocalPlayer player, ItemStack stack, HandSlot hand, boolean sneaking) {
        List<ParsedSkill> skills = this.getSkills(stack);
        if (skills.isEmpty()) {
            return;
        }
        boolean hasShiftVariant = skills.stream().anyMatch(s -> s.trigger() == TriggerType.SHIFT_RIGHT_CLICK);
        if (sneaking && hasShiftVariant) {
            this.activateMatchingSkills(player, stack, skills, hand, TriggerType.SHIFT_RIGHT_CLICK);
        } else {
            this.activateMatchingSkills(player, stack, skills, hand, TriggerType.RIGHT_CLICK);
        }
    }

    public void onLeftClickSwing(LocalPlayer player) {
        if (player == null || !player.isAlive() || player.isSpectator()) {
            return;
        }
        boolean sneaking = player.isShiftKeyDown();
        this.triggerLeftClickSwingForHand(player, player.getMainHandItem(), HandSlot.MAIN_HAND, sneaking);
        this.triggerLeftClickSwingForHand(player, player.getOffhandItem(), HandSlot.OFF_HAND, sneaking);
    }

    private void triggerLeftClickSwingForHand(LocalPlayer player, ItemStack stack, HandSlot hand, boolean sneaking) {
        List<ParsedSkill> skills = this.getSkills(stack);
        if (skills.isEmpty()) {
            return;
        }
        boolean hasShiftVariant = skills.stream().anyMatch(s -> s.trigger() == TriggerType.SHIFT_LEFT_CLICK);
        if (sneaking && hasShiftVariant) {
            this.activateMatchingSkills(player, stack, skills, hand, TriggerType.SHIFT_LEFT_CLICK);
        } else {
            this.activateMatchingSkills(player, stack, skills, hand, TriggerType.LEFT_CLICK);
        }
    }

    public void onConfirmedMobHit(LocalPlayer player) {
        if (player == null || !player.isAlive() || player.isSpectator()) {
            return;
        }
        this.tryTriggerHandSkills(player, player.getMainHandItem(), HandSlot.MAIN_HAND, TriggerType.ATTACK);
        this.tryTriggerHandSkills(player, player.getOffhandItem(), HandSlot.OFF_HAND, TriggerType.ATTACK);
    }

    public boolean hasAnyAttackSkillEquipped(LocalPlayer player) {
        if (player == null) {
            return false;
        }
        return this.hasAttackSkill(player.getMainHandItem()) || this.hasAttackSkill(player.getOffhandItem());
    }

    private boolean hasAttackSkill(ItemStack stack) {
        for (ParsedSkill s : this.getSkills(stack)) {
            if (s.trigger() == TriggerType.ATTACK) {
                return true;
            }
        }
        return false;
    }

    private void tryTriggerHandSkills(LocalPlayer player, ItemStack stack, HandSlot hand, TriggerType trigger) {
        List<ParsedSkill> skills = this.getSkills(stack);
        if (!skills.isEmpty()) {
            this.activateMatchingSkills(player, stack, skills, hand, trigger);
        }
    }

    private void activateMatchingSkills(LocalPlayer player, ItemStack stack, List<ParsedSkill> skills, HandSlot hand, TriggerType trigger) {
        long now = System.currentTimeMillis();
        for (ParsedSkill skill : skills) {
            if (skill.trigger() != trigger || skill.cooldownSeconds() <= 0.0) {
                continue;
            }
            if (!canActivateSkill(player, skill)) {
                continue;
            }
            String stateKey = hand.name() + "|" + skill.key();
            CooldownState existing = this.cooldownStates.get(stateKey);
            if (existing != null && now < existing.endMs) {
                continue;
            }
            CooldownState state = existing != null ? existing : new CooldownState();
            state.lastHandSlot = hand;
            state.iconSnapshot = stack.copyWithCount(1);
            state.weaponName = skill.weaponName();
            state.skillName = skill.skillName();
            state.trigger = skill.trigger();
            state.totalCooldownSeconds = skill.cooldownSeconds();
            state.startMs = now;
            state.endMs = now + Math.round(skill.cooldownSeconds() * 1000.0);
            state.notifiedReady = false;
            state.readyHighlightUntilMs = 0L;
            this.cooldownStates.put(stateKey, state);
        }
    }

    private static boolean canActivateSkill(LocalPlayer player, ParsedSkill skill) {
        if (requiresGroundSupport(skill)) {
            return isPlayerGroundedOnBlock(player);
        }
        return true;
    }

    private static boolean requiresGroundSupport(ParsedSkill skill) {
        if (skill.trigger() != TriggerType.RIGHT_CLICK && skill.trigger() != TriggerType.SHIFT_RIGHT_CLICK) {
            return false;
        }
        return LEAP_SKILL_PATTERN.matcher(skill.skillName()).find();
    }

    private static boolean isPlayerGroundedOnBlock(LocalPlayer player) {
        if (player == null || player.level() == null) {
            return false;
        }
        if (!player.onGround() || player.isPassenger() || player.getAbilities().flying || player.isFallFlying()) {
            return false;
        }
        AABB box = player.getBoundingBox();
        AABB supportProbe = new AABB(box.minX, box.minY - 0.0625, box.minZ, box.maxX, box.minY, box.maxZ);
        return !player.level().noBlockCollision(player, supportProbe);
    }

    public List<HudSkillEntry> collectRightHudEntries(LocalPlayer player) {
        List<HudSkillEntry> entries = new ArrayList<>();
        if (player == null) {
            return entries;
        }
        long now = System.currentTimeMillis();
        Map<String, Boolean> shownKeys = new HashMap<>();
        this.appendHandEntries(player, player.getMainHandItem(), HandSlot.MAIN_HAND, now, entries, shownKeys);
        this.appendHandEntries(player, player.getOffhandItem(), HandSlot.OFF_HAND, now, entries, shownKeys);
        for (Map.Entry<String, CooldownState> entry : this.cooldownStates.entrySet()) {
            if (shownKeys.containsKey(entry.getKey())) {
                continue;
            }
            CooldownState state = entry.getValue();
            boolean onCooldown = now < state.endMs;
            boolean flashingReady = now < state.readyHighlightUntilMs;
            if (!onCooldown && !flashingReady) {
                continue;
            }
            double remaining = onCooldown ? (double) (state.endMs - now) / 1000.0 : 0.0;
            entries.add(new HudSkillEntry(state.lastHandSlot, state.iconSnapshot, state.weaponName, state.skillName, state.trigger, state.totalCooldownSeconds, remaining, !onCooldown, flashingReady));
        }
        return entries;
    }

    private void appendHandEntries(LocalPlayer player, ItemStack stack, HandSlot handSlot, long now, List<HudSkillEntry> out, Map<String, Boolean> shownKeys) {
        List<ParsedSkill> skills = this.getSkills(stack);
        if (skills.isEmpty()) {
            return;
        }
        float vanillaCooldownPct = player.getCooldowns().getCooldownPercent(stack, 0.0f);
        for (ParsedSkill skill : skills) {
            String stateKey = handSlot.name() + "|" + skill.key();
            shownKeys.put(stateKey, Boolean.TRUE);
            CooldownState state = this.cooldownStates.get(stateKey);
            double remaining = 0.0;
            boolean justReady = false;
            if (state != null) {
                if (now < state.endMs) {
                    remaining = (double) (state.endMs - now) / 1000.0;
                } else if (now < state.readyHighlightUntilMs) {
                    justReady = true;
                }
            }
            if (remaining <= 0.0 && vanillaCooldownPct > 0.01f && skill.cooldownSeconds() > 0.0) {
                remaining = (double) vanillaCooldownPct * skill.cooldownSeconds();
            }
            boolean ready = remaining <= 0.001;
            out.add(new HudSkillEntry(handSlot, stack, skill.weaponName(), skill.skillName(), skill.trigger(), skill.cooldownSeconds(), Math.max(0.0, remaining), ready, justReady));
        }
    }

    public double getEffectiveWeaponRange(ItemStack stack, double fallbackRange) {
        if (stack == null || stack.isEmpty()) {
            return fallbackRange;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) {
            return fallbackRange;
        }
        for (Component lineComp : lore.lines()) {
            String clean = stripLeadingDecorations(cleanText(lineComp.getString()));
            Matcher matcher = WEAPON_RANGE_PATTERN.matcher(clean);
            if (matcher.matches()) {
                double parsed = safeParseDouble(matcher.group(1), -1.0);
                if (parsed > 0.0 && parsed <= AutoAttackConfig.MAX_DETECTION_RANGE) {
                    return Math.max(fallbackRange, parsed);
                }
            }
        }
        return fallbackRange;
    }

    public List<ParsedSkill> getSkills(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return List.of();
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null || lore.lines().isEmpty()) {
            return List.of();
        }
        String itemTypeId = stack.getItem().toString();
        String weaponName = cleanText(stack.getHoverName().getString());
        int cacheKey = 31 * itemTypeId.hashCode() + lore.hashCode();
        List<ParsedSkill> cached = this.parseCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        List<String> cleanLines = new ArrayList<>(lore.lines().size());
        for (Component line : lore.lines()) {
            cleanLines.add(stripLeadingDecorations(cleanText(line.getString())));
        }
        List<ParsedSkill> parsed = parseLoreLines(itemTypeId, weaponName, cleanLines);
        this.parseCache.put(cacheKey, parsed);
        return parsed;
    }

    private static List<ParsedSkill> parseLoreLines(String itemTypeId, String weaponName, List<String> lines) {
        List<ParsedSkill> skills = new ArrayList<>();
        boolean isOffhandTypeItem = lines.stream().anyMatch(l -> l.toLowerCase(Locale.ROOT).contains("offhand"));
        TriggerType currentTrigger = null;
        String currentSkillName = null;
        double currentCooldown = -1.0;
        double currentDuration = 0.0;
        for (int i = 0; i < lines.size(); ++i) {
            String line = lines.get(i);
            if (line.isEmpty()) {
                if (currentTrigger != null && currentCooldown > 0.0) {
                    skills.add(buildParsedSkill(itemTypeId, weaponName, currentSkillName, currentTrigger, currentCooldown, currentDuration));
                    currentTrigger = null;
                    currentSkillName = null;
                    currentCooldown = -1.0;
                    currentDuration = 0.0;
                }
                continue;
            }
            TriggerMatch match = matchTriggerLine(line);
            if (match != null) {
                if (currentTrigger != null && currentCooldown > 0.0) {
                    skills.add(buildParsedSkill(itemTypeId, weaponName, currentSkillName, currentTrigger, currentCooldown, currentDuration));
                }
                currentTrigger = match.trigger();
                currentSkillName = match.skillName();
                currentCooldown = -1.0;
                currentDuration = 0.0;
                continue;
            }
            Matcher durMatcher = DURATION_PATTERN.matcher(line);
            if (durMatcher.matches()) {
                currentDuration = safeParseDouble(durMatcher.group(1), 0.0);
                continue;
            }
            Matcher cdMatcher = COOLDOWN_PATTERN.matcher(line);
            if (cdMatcher.matches()) {
                double cdValue = safeParseDouble(cdMatcher.group(1), -1.0);
                if (cdValue > 0.0) {
                    if (currentTrigger != null) {
                        currentCooldown = cdValue;
                    } else {
                        String inferredName = inferSkillNameAbove(lines, i, weaponName);
                        TriggerType fallbackTrigger = isOffhandTypeItem ? TriggerType.ATTACK : TriggerType.RIGHT_CLICK;
                        skills.add(buildParsedSkill(itemTypeId, weaponName, inferredName, fallbackTrigger, cdValue, currentDuration));
                        currentDuration = 0.0;
                    }
                }
            }
        }
        if (currentTrigger != null && currentCooldown > 0.0) {
            skills.add(buildParsedSkill(itemTypeId, weaponName, currentSkillName, currentTrigger, currentCooldown, currentDuration));
        }
        return List.copyOf(skills);
    }

    private static TriggerMatch matchTriggerLine(String line) {
        if (STAT_EXCLUSION_PATTERN.matcher(line).matches()) {
            return null;
        }
        Matcher m = SHIFT_RIGHT_CLICK_PATTERN.matcher(line);
        if (m.matches()) {
            return new TriggerMatch(TriggerType.SHIFT_RIGHT_CLICK, m.group(1).trim());
        }
        m = RIGHT_CLICK_PATTERN.matcher(line);
        if (m.matches()) {
            return new TriggerMatch(TriggerType.RIGHT_CLICK, m.group(1).trim());
        }
        m = SHIFT_LEFT_CLICK_PATTERN.matcher(line);
        if (m.matches()) {
            return new TriggerMatch(TriggerType.SHIFT_LEFT_CLICK, m.group(1).trim());
        }
        m = LEFT_CLICK_PATTERN.matcher(line);
        if (m.matches()) {
            return new TriggerMatch(TriggerType.LEFT_CLICK, m.group(1).trim());
        }
        m = ATTACK_PATTERN.matcher(line);
        if (m.matches()) {
            String name = m.group(1) != null ? m.group(1) : m.group(2);
            if (name != null && !name.isBlank()) {
                return new TriggerMatch(TriggerType.ATTACK, name.trim());
            }
        }
        m = SNEAK_PATTERN.matcher(line);
        if (m.matches()) {
            return new TriggerMatch(TriggerType.SNEAK, m.group(1).trim());
        }
        return null;
    }

    private static String inferSkillNameAbove(List<String> lines, int cooldownIndex, String fallbackName) {
        for (int j = cooldownIndex - 1; j >= Math.max(0, cooldownIndex - 4); --j) {
            String prev = lines.get(j);
            if (prev.isEmpty()) {
                break;
            }
            String lower = prev.toLowerCase(Locale.ROOT);
            if (lower.startsWith("duration:") || lower.startsWith("damage:") || lower.startsWith("extra damage:") || lower.startsWith("mana:") || lower.startsWith("cost:")) {
                continue;
            }
            return prev;
        }
        return fallbackName.isEmpty() ? "Weapon Skill" : fallbackName;
    }

    private static ParsedSkill buildParsedSkill(String itemTypeId, String weaponName, String skillName, TriggerType trigger, double cooldownSeconds, double durationSeconds) {
        String cleanSkill = skillName == null || skillName.isBlank() ? "Weapon Skill" : skillName.trim();
        String key = itemTypeId + "|" + trigger.name() + "|" + cleanSkill;
        boolean isDebuff = trigger == TriggerType.ATTACK || DEBUFF_KEYWORD_PATTERN.matcher(cleanSkill).find();
        return new ParsedSkill(key, weaponName, cleanSkill, trigger, cooldownSeconds, durationSeconds, isDebuff);
    }

    private static double safeParseDouble(String text, double fallback) {
        if (text == null || text.isEmpty()) {
            return fallback;
        }
        try {
            return Double.parseDouble(text.replace(',', '.'));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String stripLeadingDecorations(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return LEADING_DECORATION_PATTERN.matcher(text).replaceFirst("").trim();
    }

    public static String cleanText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String stripped = ChatFormatting.stripFormatting(raw);
        if (stripped == null) {
            stripped = raw;
        }
        String noLegacy = LEGACY_COLOR_PATTERN.matcher(stripped).replaceAll("");
        return PUA_GLYPH_PATTERN.matcher(noLegacy).replaceAll("").trim();
    }

    public enum HandSlot {
        MAIN_HAND("Main Hand"),
        OFF_HAND("Offhand");

        private final String label;

        HandSlot(String label) {
            this.label = label;
        }

        public String label() {
            return this.label;
        }
    }

    public enum TriggerType {
        RIGHT_CLICK("Right Click"),
        SHIFT_RIGHT_CLICK("Shift + Right Click"),
        LEFT_CLICK("Left Click"),
        SHIFT_LEFT_CLICK("Shift + Left Click"),
        ATTACK("Attack"),
        SNEAK("Shift");

        private final String label;

        TriggerType(String label) {
            this.label = label;
        }

        public String label() {
            return this.label;
        }
    }

    private static final class CooldownState {
        HandSlot lastHandSlot;
        ItemStack iconSnapshot;
        String weaponName;
        String skillName;
        TriggerType trigger;
        double totalCooldownSeconds;
        long startMs;
        long endMs;
        boolean notifiedReady;
        long readyHighlightUntilMs;
    }

    public record ParsedSkill(String key, String weaponName, String skillName, TriggerType trigger, double cooldownSeconds, double durationSeconds, boolean debuffEffect) {
    }

    public record HudSkillEntry(HandSlot handSlot, ItemStack iconStack, String weaponName, String skillName, TriggerType trigger, double totalCooldownSeconds, double remainingSeconds, boolean ready, boolean justBecameReady) {
    }

    private record TriggerMatch(TriggerType trigger, String skillName) {
    }
}
