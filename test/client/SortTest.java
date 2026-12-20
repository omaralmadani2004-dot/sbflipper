package dev.sbflipper.client;

import dev.sbflipper.core.*;
import net.minecraft.client.gui.*;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

public class SortTest {
	static int fails;
	static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }
	static List<String> texts = new ArrayList<>();
	static int maxX;
	static class Rec extends GuiGraphicsExtractor {
		Font f; Rec(Font f) { this.f = f; }
		@Override public void text(Font font, String s, int x, int y, int c, boolean sh) { texts.add(y + "|" + x + "|" + s); maxX = Math.max(maxX, x + f.width(s)); }
		@Override public void text(Font font, String s, int x, int y, int c) { text(font, s, x, y, c, false); }
		@Override public void setComponentTooltipForNextFrame(Font font, List<Component> l, int x, int y) { texts.add("TIP " + l.get(0).getString() + " / " + l.get(l.size() - 1).getString()); }
	}
	static Object get(Object o, String n) throws Exception { Field f = FlipperScreen.class.getDeclaredField(n); f.setAccessible(true); return f.get(o); }
	static void set(Object o, Class<?> c, String n, Object v) throws Exception { Field f = c.getDeclaredField(n); f.setAccessible(true); f.set(o, v); }
	static List<String> names(FlipperScreen s) throws Exception {
		List<String> out = new ArrayList<>();
		for (Tables.Row r : ((Tables.Table) get(s, "table")).rows()) out.add(r.name());
		return out;
	}

	public static void main(String[] a) throws Exception {
		dev.sbflipper.core.Cofl.base = "";
		check(Tables.sortValue("+1.2M") == 1_200_000 && Tables.sortValue("-45k") == -45_000 && Tables.sortValue("12.5%") == 12.5
				&& Tables.sortValue("x1,024") == 1024 && Tables.sortValue("1.5h") == 5400 && Tables.sortValue("12/d") == 12
				&& Tables.sortValue("~3.4M") == 3_400_000 && Double.isNaN(Tables.sortValue("?")) && Double.isNaN(Tables.sortValue("-"))
				&& Double.isNaN(Tables.sortValue("BZ")) && Tables.sortValue("1,234,567") == 1234567, "cell text parses to sortable numbers");

		Path dir = Files.createTempDirectory("sort");
		SbFlipperClient.configFile = dir.resolve("config.json");
		SbFlipperClient.config = FlipConfig.load(SbFlipperClient.configFile);
		set(null, SbFlipperClient.class, "configDir", dir);
		SbFlipperClient.service = new FlipperService(SbFlipperClient.config, dir, new FlipperService.Listener() { public void onAhFlip(AuctionFlipper.Flip f) {} public void onNotice(String m, boolean e) {} });

		FlipperScreen s = new FlipperScreen(FlipperScreen.Tab.CRAFT);
		Font font = new Font();
		set(s, net.minecraft.client.gui.screens.Screen.class, "font", font);
		set(s, net.minecraft.client.gui.screens.Screen.class, "minecraft", net.minecraft.client.Minecraft.getInstance());
		s.width = 480; s.height = 300;
		Method init = FlipperScreen.class.getDeclaredMethod("init"); init.setAccessible(true); init.invoke(s);
		Method setTable = FlipperScreen.class.getDeclaredMethod("setTable", Tables.Table.class); setTable.setAccessible(true);
		List<Tables.Row> rows = List.of(
				row("Bravo", "1M", "+50k", "~2M", "5%"),
				row("alpha", "2M", "+300k", "?", "15%"),
				row("Charlie", "500k", "+10k", "9M", "2%"),
				row("Delta", "3M", "+300k", "1M", "10%"));
		setTable.invoke(s, new Tables.Table(List.of("Item", "Cost", "Profit", "Profit/hr", "Margin"), rows, "none"));
		check(names(s).equals(List.of("Bravo", "alpha", "Charlie", "Delta")), "default: the tab's own ranking");

		int listTop = (int) get(s, "listTop");
		int px = (int) get(s, "px"), pw = (int) get(s, "pw");
		Method headerAt = FlipperScreen.class.getDeclaredMethod("headerAt", double.class, double.class); headerAt.setAccessible(true);
		int cols = 4, colW = 54, x0 = px + 6 + pw - 12 - cols * colW;
		double hy = listTop - 8;
		double phrX = x0 + 2 * colW + colW / 2.0; // Profit/hr header (column 3)
		check((int) headerAt.invoke(s, phrX, hy) == 3 && (int) headerAt.invoke(s, px + 20.0, hy) == 0 && (int) headerAt.invoke(s, phrX, hy + 20) == -1,
				"header hit-test finds columns");

		s.mouseClicked(new MouseButtonEvent(phrX, hy, 0), false);
		check(names(s).equals(List.of("Charlie", "Bravo", "Delta", "alpha")), "click Profit/hr: high to low, unknown last " + names(s));
		texts.clear(); maxX = 0;
		s.extractRenderState(new Rec(font), (int) phrX, (int) hy, 0);
		check(texts.stream().anyMatch(t -> t.endsWith("|\u25BC")), "down arrow drawn on the sorted column");
		check(texts.stream().anyMatch(t -> t.startsWith("TIP Sort by Profit/hr / Click: low to high")), "header hover hint says what the next click does");
		check(maxX <= 480, "header with arrow stays inside the window (maxX " + maxX + ")");
		s.mouseClicked(new MouseButtonEvent(phrX, hy, 0), false);
		check(names(s).equals(List.of("Delta", "Bravo", "Charlie", "alpha")), "click again: low to high, unknown still last " + names(s));
		s.mouseClicked(new MouseButtonEvent(phrX, hy, 0), false);
		check(names(s).equals(List.of("Bravo", "alpha", "Charlie", "Delta")), "third click: back to default");

		double profitX = x0 + colW + colW / 2.0;
		s.mouseClicked(new MouseButtonEvent(profitX, hy, 0), false);
		check(names(s).equals(List.of("alpha", "Delta", "Bravo", "Charlie")), "Profit high to low, ties keep default order " + names(s));
		s.mouseClicked(new MouseButtonEvent(px + 20.0, hy, 0), false);
		check(names(s).equals(List.of("alpha", "Bravo", "Charlie", "Delta")), "name: A to Z, ignoring case " + names(s));
		setTable.invoke(s, new Tables.Table(List.of("Item", "Cost", "Profit", "Profit/hr", "Margin"), rows, "none"));
		check(names(s).equals(List.of("alpha", "Bravo", "Charlie", "Delta")), "sort survives a data refresh");
		FlipperScreen again = new FlipperScreen(FlipperScreen.Tab.CRAFT);
		set(again, net.minecraft.client.gui.screens.Screen.class, "font", font);
		set(again, net.minecraft.client.gui.screens.Screen.class, "minecraft", net.minecraft.client.Minecraft.getInstance());
		again.width = 480; again.height = 300; init.invoke(again);
		setTable.invoke(again, new Tables.Table(List.of("Item", "Cost", "Profit", "Profit/hr", "Margin"), rows, "none"));
		check(names(again).equals(List.of("alpha", "Bravo", "Charlie", "Delta")), "sort is remembered when the window reopens");

		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}

	static Tables.Row row(String name, String... cells) {
		List<Tables.Cell> c = new ArrayList<>();
		for (String t : cells) c.add(new Tables.Cell(t, 0));
		return new Tables.Row(name, null, 0, c, List.of(name), "x");
	}
}
