package dev.sbflipper.client;

import dev.sbflipper.core.AuctionFlipper;
import dev.sbflipper.core.Fmt;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Big centred title for a snipe ("SNIPE +97k" / item, price, value), fading in and out. Text is customisable. */
final class SnipeTitle {
	private static final Identifier ID = Identifier.fromNamespaceAndPath("sbflipper", "snipe_title");
	private static final long FADE_IN = 150, HOLD = 2600, FADE_OUT = 600;

	private static volatile String line1, line2;
	private static volatile long shownAt;

	private SnipeTitle() {}

	static void register() {
		HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT, ID, SnipeTitle::render);
	}

	static void show(AuctionFlipper.Flip f, String itemName) {
		show(itemName, f.listing().price(), f.value(), f.profit(), f.profitPct());
	}

	static void show(String item, double price, double value, double profit, double pct) {
		String key = SbFlipperClient.keyName(SbFlipperClient.snipeKey);
		line1 = fill(SbFlipperClient.config.snipeTitleText, item, price, value, profit, pct, key);
		line2 = fill(SbFlipperClient.config.snipeSubtitleText, item, price, value, profit, pct, key);
		shownAt = System.currentTimeMillis();
	}

	/** Swaps placeholders and turns & colour codes into Minecraft's formatting codes. */
	static String fill(String template, String item, double price, double value, double profit, double pct, String key) {
		if (template == null) return "";
		String s = template.replace("{item}", item).replace("{price}", Fmt.coins(price)).replace("{value}", Fmt.coins(value))
				.replace("{profit}", Fmt.coins(profit)).replace("{pct}", Fmt.pct(pct)).replace("{key}", key);
		return s.replaceAll("&([0-9a-fk-orA-FK-OR])", "\u00a7$1");
	}

	static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
		String a = line1, b = line2;
		if (a == null || !SbFlipperClient.config.snipeTitle || !SbFlipperClient.alertsAllowed()) return;
		long t = System.currentTimeMillis() - shownAt;
		if (t > FADE_IN + HOLD + FADE_OUT) {
			line1 = null;
			return;
		}
		double alpha = t < FADE_IN ? t / (double) FADE_IN : t > FADE_IN + HOLD ? 1 - (t - FADE_IN - HOLD) / (double) FADE_OUT : 1;
		int alphaBits = (int) Math.round(Math.max(0.05, Math.min(1, alpha)) * 255) << 24;
		Font font = Minecraft.getInstance().font;
		float scale = (float) Math.max(1, Math.min(4, SbFlipperClient.config.snipeTitleScale));
		int cx = g.guiWidth() / 2;
		int top = g.guiHeight() / 2 - 60;
		drawCentered(g, font, a, cx, top, scale, alphaBits | 0xFFFFFF);
		if (b != null && !b.isBlank()) drawCentered(g, font, b, cx, top + Math.round(10 * scale) + 4, Math.max(1, scale * 0.5f), alphaBits | 0xFFFFFF);
	}

	private static void drawCentered(GuiGraphicsExtractor g, Font font, String text, int cx, int y, float scale, int color) {
		g.pose().pushMatrix();
		g.pose().translate(cx, y);
		g.pose().scale(scale, scale);
		g.text(font, text, -font.width(text) / 2, 0, color, true);
		g.pose().popMatrix();
	}
}
