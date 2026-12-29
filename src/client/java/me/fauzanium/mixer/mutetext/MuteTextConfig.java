package me.fauzanium.mixer.mutetext;

/**
 * Settings for Mute Text, stored under {@code "mute_text"} in {@code config/mixer.json}.
 */
public final class MuteTextConfig {
    public boolean enabled = true;
    public DeathMuteMode deathMuteMode = DeathMuteMode.OFF;

    public MuteTextConfig() {
    }

    public void sanitize() {
        if (deathMuteMode == null) {
            deathMuteMode = DeathMuteMode.OFF;
        }
    }
}
