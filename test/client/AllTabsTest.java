package dev.sbflipper.client;

import dev.sbflipper.core.*;
import net.minecraft.client.gui.*;
import net.minecraft.network.chat.Component;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;

public class AllTabsTest {
	static List<String> out = new ArrayList<>();
	static int maxX, maxY;
	static class Rec extends GuiGraphicsExtractor {
		Font f; Rec(Font f) { this.f = f; }
		@Override public void text(Font font, String s, int x, int y, int c, boolean sh) { out.add(String.format("y=%3d x=%3d..%3d %s", y, x, x + f.width(s), s)); maxX = Math.max(maxX, x + f.width(s)); maxY = Math.max(maxY, y); }
		@Override public void text(Font font, String s, int x, int y, int c) { text(font, s, x, y, c, false); }
		@Override public void setComponentTooltipForNextFrame(Font font, List<Component> l, int x, int y) { out.add("TOOLTIP " + l.size()); }
	}
	static void set(Object o, Class<?> c, String n, Object v) throws Exception { Field f = c.getDeclaredField(n); f.setAccessible(true); f.set(o, v); }
	public static void main(String[] a) throws Exception {
		dev.sbflipper.core.Cofl.base = "";
		Path dir = Files.createTempDirectory("tabs");
		SbFlipperClient.configFile = dir.resolve("config.json");
		SbFlipperClient.config = FlipConfig.load(SbFlipperClient.configFile);
		set(null, SbFlipperClient.class, "configDir", dir);
		SbFlipperClient.service = new FlipperService(SbFlipperClient.config, dir, new FlipperService.Listener() { public void onAhFlip(AuctionFlipper.Flip f) {} public void onNotice(String m, boolean e) {} });
		long now = System.currentTimeMillis();
		ProfitTracker t = SbFlipperClient.tracker;
		t.onChat("You purchased Aspect of the End for 200,000 coins!", now - 800_000);
		t.onChat("You collected 300,000 coins from selling Aspect of the End to Bob in an auction!", now - 300_000);
		t.onChat("You purchased Withered Hyperion for 550,000,000 coins!", now - 30_000);
		SbFlipperClient.service.onChat("[Bazaar] Buy Order Setup! 64x Enchanted Diamond for 83,206 coins.");
		SbFlipperClient.service.onChat("[Bazaar] Sell Offer Setup! 160x Enchanted Cocoa Beans for 94,800 coins.");
		SbFlipperClient.service.addWatch("Hyperion", "HYPERION", false, 600_000_000);
		int problems = 0;
		for (int w : new int[]{480, 320}) {
			for (FlipperScreen.Tab tab : FlipperScreen.Tab.values()) {
				int views = tab == FlipperScreen.Tab.PROFIT ? 3 : 1;
				for (int v = 0; v < views; v++) {
					FlipperScreen.profitView = v;
					FlipperScreen s = new FlipperScreen(tab);
					Font font = new Font();
					set(s, net.minecraft.client.gui.screens.Screen.class, "font", font);
					set(s, net.minecraft.client.gui.screens.Screen.class, "minecraft", net.minecraft.client.Minecraft.getInstance());
					s.width = w; s.height = 300;
					var init = FlipperScreen.class.getDeclaredMethod("init"); init.setAccessible(true); init.invoke(s);
					if (tab.isFlips()) {
						List<Tables.Row> rows = new ArrayList<>();
						for (int i = 0; i < 25; i++) rows.add(new Tables.Row("Item " + i, i == 0 ? "SPIKE" : null, Tables.RED,
								List.of(new Tables.Cell("1M", 0), new Tables.Cell("2M", 0), new Tables.Cell("+1M", 0), new Tables.Cell("50%", 0), new Tables.Cell("12/d", 0), new Tables.Cell("-", 0)), List.of("x"), "bz x"));
						set(s, FlipperScreen.class, "table", new Tables.Table(List.of("Item", "Price", "Value", "Profit", "%", "Speed", "Upgrades"), rows, "none"));
					}
					out.clear(); maxX = 0; maxY = 0;
					Rec g = new Rec(font);
					s.extractBackground(g, 0, 0, 0);
					s.extractRenderState(g, w / 2, 120, 0);
					boolean bad = maxX > w || maxY > 300;
					if (bad) problems++;
					System.out.printf("%s w=%d %-9s view=%d  %3d texts  maxX=%d maxY=%d%n", bad ? "!!" : "ok", w, tab, v, out.size(), maxX, maxY);
					if (w == 480 && (tab == FlipperScreen.Tab.ORDERS || tab == FlipperScreen.Tab.SEARCH || (tab == FlipperScreen.Tab.PROFIT && v == 2) || tab == FlipperScreen.Tab.SETTINGS))
						out.stream().filter(l -> !l.contains("SkyBlock Flipper") && !l.contains("Session")).limit(9).forEach(l -> System.out.println("      " + l));
				}
			}
		}
		Hud.render(new Rec(new Font()), null);
		System.out.println(problems == 0 ? "LAYOUT OK" : problems + " LAYOUT PROBLEMS");
		System.exit(0);
	}
}
