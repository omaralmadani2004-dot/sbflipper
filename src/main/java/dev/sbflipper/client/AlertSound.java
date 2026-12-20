package dev.sbflipper.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/** The snipe alert sound: which one, how loud, how many times. Repeats are spaced a few ticks apart. */
final class AlertSound {
	private AlertSound() {}

	static final String[] NAMES = {"pling", "bell", "chime", "levelup", "orb", "amethyst", "anvil", "off"};
	private static final String[] LABELS = {"Pling", "Bell", "Chime", "Level up", "XP orb", "Amethyst", "Anvil", "Off"};
	private static final int GAP_TICKS = 4;

	private static int repeatsLeft;
	private static int ticksUntilNext;
	private static String pending;

	static String label(String name) {
		for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return LABELS[i];
		return LABELS[0];
	}

	static String next(String name) {
		for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return NAMES[(i + 1) % NAMES.length];
		return NAMES[0];
	}

	/** Plays the configured snipe sound, then repeats it {@code snipeRepeats - 1} more times. */
	static void snipe(Minecraft client) {
		String name = SbFlipperClient.config.snipeSound;
		if (name == null || name.equals("off")) return;
		play(client, name);
		repeatsLeft = Math.max(0, Math.min(5, SbFlipperClient.config.snipeRepeats) - 1);
		ticksUntilNext = GAP_TICKS;
		pending = name;
	}

	/** One play, for the settings preview. */
	static void preview(Minecraft client, String name) {
		if (name != null && !name.equals("off")) play(client, name);
	}

	static void tick(Minecraft client) {
		if (repeatsLeft <= 0 || pending == null) return;
		if (--ticksUntilNext > 0) return;
		play(client, pending);
		repeatsLeft--;
		ticksUntilNext = GAP_TICKS;
	}

	private static void play(Minecraft client, String name) {
		float volume = (float) Math.max(0.05, Math.min(1.0, SbFlipperClient.config.snipeVolume));
		SoundEvent sound;
		float pitch;
		switch (name) {
			case "bell" -> { sound = SoundEvents.NOTE_BLOCK_BELL.value(); pitch = 1.0f; }
			case "chime" -> { sound = SoundEvents.NOTE_BLOCK_CHIME.value(); pitch = 1.2f; }
			case "levelup" -> { sound = SoundEvents.PLAYER_LEVELUP; pitch = 1.0f; }
			case "orb" -> { sound = SoundEvents.EXPERIENCE_ORB_PICKUP; pitch = 1.0f; }
			case "amethyst" -> { sound = SoundEvents.AMETHYST_BLOCK_CHIME; pitch = 1.0f; }
			case "anvil" -> { sound = SoundEvents.ANVIL_LAND; pitch = 1.2f; }
			default -> { sound = SoundEvents.NOTE_BLOCK_PLING.value(); pitch = 1.6f; }
		}
		client.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
	}
}
