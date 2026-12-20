package dev.sbflipper.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;

import java.util.ArrayList;
import java.util.List;

/** The few calls that differ between Minecraft versions. This copy is for 26.2 (screens, chat and toasts moved under gui). */
final class Compat {
	private Compat() {}

	static void chat(Minecraft client, Component message) {
		client.gui.hud.getChat().addClientSystemMessage(message);
	}

	/** The open screen, or null. */
	static Screen screen(Minecraft client) {
		return client.gui.screen();
	}

	static void openScreen(Minecraft client, Screen screen) {
		client.gui.setScreen(screen);
	}

	static void toast(Minecraft client, SystemToast.SystemToastId id, Component title, Component message) {
		SystemToast.addOrUpdate(client.gui.toastManager(), id, title, message);
	}

	/** Text of each sidebar (scoreboard) line, e.g. "Purse: 12,345,678". */
	static List<String> sidebarLines(Minecraft client) {
		List<String> out = new ArrayList<>();
		if (client.level == null) return out;
		Scoreboard scoreboard = client.level.getScoreboard();
		Objective objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
		if (objective == null) return out;
		for (ScoreHolder holder : scoreboard.getTrackedPlayers()) {
			if (!scoreboard.listPlayerScores(holder).containsKey(objective)) continue;
			PlayerTeam team = scoreboard.getPlayersTeam(holder.getScoreboardName());
			if (team != null) out.add(team.getPlayerPrefix().getString() + team.getPlayerSuffix().getString());
		}
		return out;
	}
}
