package dev.sbflipper.client;

import dev.sbflipper.core.*;
import net.minecraft.client.gui.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;

/** The main menu: tiles don't overlap or leave the window at any size, everything opens something, text fits. */
public class MenuTest {
	static int fails;
	static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }
	static Object get(Object o, String n) throws Exception { Field f = o.getClass().getDeclaredField(n); f.setAccessible(true); return f.get(o); }
	static void set(Object o, Class<?> c, String n, Object v) throws Exception { Field f = c.getDeclaredField(n); f.setAccessible(true); f.set(o, v); }
	static int call(Object rec, String n) throws Exception { var m = rec.getClass().getDeclaredMethod(n); m.setAccessible(true); return (int) m.invoke(rec); }
	record Txt(String s, int x, int y, int w) {}
	static class Rec extends GuiGraphicsExtractor {
		final List<Txt> texts = new ArrayList<>(); int tips;
		@Override public void text(Font f, String s, int x, int y, int c, boolean sh) { texts.add(new Txt(s, x, y, f.width(s))); }
		@Override public void text(Font f, String s, int x, int y, int c) { text(f, s, x, y, c, false); }
		@Override public void setComponentTooltipForNextFrame(Font f, List<Component> l, int x, int y) { tips++; }
	}

	public static void main(String[] a) throws Exception {
		dev.sbflipper.core.Cofl.base = "";
		Path dir = Files.createTempDirectory("menu");
		SbFlipperClient.configFile = dir.resolve("config.json");
		SbFlipperClient.config = FlipConfig.load(SbFlipperClient.configFile);
		set(null, SbFlipperClient.class, "configDir", dir);
		SbFlipperClient.service = new FlipperService(SbFlipperClient.config, dir, new FlipperService.Listener() { public void onAhFlip(AuctionFlipper.Flip f) {} public void onNotice(String m, boolean e) {} });
		List<AuctionFlipper.Flip> flips = new ArrayList<>();
		for (int i = 0; i < 8; i++) flips.add(new AuctionFlipper.Flip(new AuctionIndex.Listing("u" + i, "K", "K", "Withered Ancient Hyperion " + i, "LEGENDARY", 1e6, 0, 0, 1, List.of()),
				2e6, 2e6, 0, Double.NaN, 5, 123_400_000, 100, List.of(), 3, Double.NaN, Double.NaN, false, 5, "sales", false));
		for (int[] size : new int[][]{{960, 540}, {640, 360}, {480, 270}, {427, 240}, {320, 240}}) {
			MenuScreen s = new MenuScreen();
			Font font = new Font();
			set(s, Screen.class, "font", font);
			set(s, Screen.class, "minecraft", net.minecraft.client.Minecraft.getInstance());
			s.width = size[0]; s.height = size[1];
			s.init();
			set(s, MenuScreen.class, "flips", flips);
			Rec g = new Rec();
			s.extractBackground(g, 0, 0, 0);
			s.extractRenderState(g, 0, 0, 0);
			String at = size[0] + "x" + size[1];
			int px = (int) get(s, "px"), py = (int) get(s, "py"), pw = (int) get(s, "pw"), ph = (int) get(s, "ph");
			check(px >= 0 && py >= 0 && px + pw <= size[0] && py + ph <= size[1], at + ": the window fits the screen (" + pw + "x" + ph + ")");
			List<?> tiles = (List<?>) get(s, "tiles");
			List<int[]> boxes = new ArrayList<>();
			for (Object t : tiles) boxes.add(new int[]{call(t, "x"), call(t, "y"), call(t, "w"), call(t, "h")});
			boxes.add(new int[]{(int) get(s, "bestX"), (int) get(s, "bestY"), (int) get(s, "bestW"), (int) get(s, "bestH")});
			boolean apart = true, inside = true;
			for (int i = 0; i < boxes.size(); i++) {
				int[] b = boxes.get(i);
				if (b[0] < px || b[1] < py || b[0] + b[2] > px + pw || b[1] + b[3] > (int) get(s, "footerY")) inside = false;
				for (int j = 0; j < i; j++) { int[] c = boxes.get(j); if (b[0] < c[0] + c[2] && c[0] < b[0] + b[2] && b[1] < c[1] + c[3] && c[1] < b[1] + b[3]) apart = false; }
			}
			check(tiles.size() == 10 && apart && inside, at + ": 10 tiles and the best-now card, none overlapping or outside");
			boolean fit = true;
			for (Txt t : g.texts) if (t.x < px || t.x + t.w > px + pw || t.y < py || t.y + 8 > py + ph) { fit = false; System.out.println("     out: " + t); }
			List<Txt> cut = g.texts.stream().filter(t -> List.of("Auction flips", "Bazaar", "AI helper", "Settings", "Top flips").contains(t.s)).toList();
			check(fit && cut.size() == 5, at + ": all text inside, titles not cut off");
			int bestBottom = (int) get(s, "bestY") + (int) get(s, "bestH");
			check(g.texts.stream().filter(t -> t.x >= boxes.get(10)[0] && t.y >= boxes.get(10)[1] && t.y < bestBottom).allMatch(t -> t.y + 8 <= bestBottom)
					&& g.texts.stream().anyMatch(t -> t.s.equals("+123M") || t.s.startsWith("+123")), at + ": best-now lines stay in their card and show the profit");
			check(g.texts.stream().noneMatch(t -> t.y < boxes.get(10)[1] + boxes.get(10)[3] && t.x < boxes.get(10)[0] && t.y > boxes.get(0)[1] && t.s.endsWith("...")), at + ": nothing on a tile is cut off");
			Rec h = new Rec();
			s.extractRenderState(h, boxes.get(2)[0] + 2, boxes.get(2)[1] + 2, 0);
			check(h.tips == 1, at + ": hovering a tile explains it");
		}
		check(FlipperScreen.home() instanceof MenuScreen, "the key opens the menu by default");
		SbFlipperClient.config.openMenu = false;
		check(FlipperScreen.home() instanceof FlipperScreen, "with the setting off it opens the last tab");
		System.exit(fails == 0 ? 0 : 1);
	}
}
