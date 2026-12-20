package dev.sbflipper.client;

import dev.sbflipper.core.Fmt;
import dev.sbflipper.core.ProfitTracker;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/** Small corner display: session profit and money/hr, the last alert, and outbid orders. */
final class Hud {
	private static final Identifier ID = Identifier.fromNamespaceAndPath("sbflipper", "hud");

	private Hud() {}

	static void register() {
		HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT, ID, Hud::render);
	}

	private record Line(String label, String value, int color) {}

	static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
		if (!SbFlipperClient.config.hudEnabled || !SbFlipperClient.service.isActive() || !SbFlipperClient.alertsAllowed()) return;
		Font font = Minecraft.getInstance().font;
		long now = System.currentTimeMillis();
		ProfitTracker.Summary s = SbFlipperClient.tracker.summary(now);
		List<Line> lines = new ArrayList<>();
		lines.add(new Line("Profit", signed(s.sessionProfit()), s.sessionProfit() >= 0 ? Ui.GREEN : Ui.RED));
		lines.add(new Line("Per hour", signed(s.perHour()), s.perHour() >= 0 ? Ui.GOLD : Ui.RED));
		int outbid = SbFlipperClient.service.orders().outbidCount();
		if (outbid > 0) lines.add(new Line("Outbid", outbid + (outbid == 1 ? " order" : " orders"), Ui.RED));
		String alert = SbFlipperClient.lastAlertText(now);
		draw(g, font, lines, alert == null ? null : "[" + SbFlipperClient.keyName(SbFlipperClient.snipeKey) + "] " + alert);
	}

	/** A dark card like SBO's: coloured top edge, title with a chip, a line, then labels left and values right. */
	private static void draw(GuiGraphicsExtractor g, Font font, List<Line> lines, String alert) {
		String title = "Flipper", chip = "Session";
		int w = Math.max(118, font.width(title) + Ui.chipWidth(font, chip) + 22);
		for (Line l : lines) w = Math.max(w, font.width(l.label()) + font.width(l.value()) + 24);
		if (alert != null) {
			alert = FlipperScreen.ellipsizeStatic(font, alert, 200);
			w = Math.max(w, font.width(alert) + 12);
		}
		int h = 23 + lines.size() * 10 + (alert == null ? 0 : 13);
		int corner = Math.floorMod(SbFlipperClient.config.hudCorner, 4);
		int x = (corner == 1 || corner == 3) ? g.guiWidth() - w - 4 : 4;
		int y = corner >= 2 ? g.guiHeight() - h - 40 : 4;
		Ui.round(g, x, y, w, h, 0xE6141517);
		g.fill(x + 2, y, x + w - 2, y + 1, Ui.GOLD);
		g.text(font, title, x + 6, y + 5, Ui.GOLD, true);
		int cw = font.width(chip) + 6;
		g.fill(x + w - 5 - cw, y + 3, x + w - 5, y + 14, Ui.TINT);
		g.text(font, chip, x + w - 2 - cw, y + 5, Ui.SOFT, true);
		g.fill(x + 6, y + 17, x + w - 6, y + 18, Ui.DIVIDER);
		int ly = y + 21;
		for (Line l : lines) {
			g.text(font, l.label(), x + 6, ly, Ui.SOFT, true);
			g.text(font, l.value(), x + w - 6 - font.width(l.value()), ly, l.color(), true);
			ly += 10;
		}
		if (alert != null) {
			g.fill(x + 6, ly, x + w - 6, ly + 1, Ui.DIVIDER);
			g.text(font, alert, x + 6, ly + 3, Ui.PURPLE, true);
		}
	}

	private static String signed(double v) {
		return (v >= 0 ? "+" : "-") + Fmt.coins(Math.abs(v));
	}
}
