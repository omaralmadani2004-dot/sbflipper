package net.minecraft.world.scores; import java.util.*;
public class Scoreboard { public Objective getDisplayObjective(DisplaySlot s) { return null; } public Collection<ScoreHolder> getTrackedPlayers() { return List.of(); } public Map<Objective, Integer> listPlayerScores(ScoreHolder h) { return Map.of(); } public PlayerTeam getPlayersTeam(String n) { return null; } }
