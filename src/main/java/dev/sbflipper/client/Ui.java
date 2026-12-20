package dev.sbflipper.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.function.Supplier;

/** The window's look: the colours of SkyBlock Overhaul's default theme (SBO Dark), with rounded panels, cards, chips, pills and underlined tabs. */
final class Ui {
	private Ui() {}

	// theme
	static final int PANEL = 0xFF1E1F22, STRIP = 0xFF2B2D31, PANEL_BORDER = 0xFF3F4147, CARD = 0xFF26282C, CARD_BORDER = 0xFF3F4147,
			CARD_HOVER = 0xFF2A2C31, BORDER_HOVER = 0xFF5A5D66, SELECTED = 0xFF193454, DIVIDER = 0xFF3F4147, TINT = 0xFF333539,
			TEXT = 0xFFF2F3F5, SOFT = 0xFFDBDEE1, MUTED = 0xFF949BA4, FAINT = 0xFF80848E,
			ACCENT = 0xFF55FFFF, ACCENT_DARK = 0xFF006EFA, ACCENT_HOVER = 0xFF2A88FF, // titles are aqua, buttons and selections blue
			BANNER = 0xFF1A2A40, BANNER_HOVER = 0xFF192D49, BANNER_BORDER = 0xFF0F478E, BANNER_TEXT = 0xFFBCD9FF,
			GOLD = 0xFFFFAA00, GREEN = 0xFF57C96B, RED = 0xFFEE5C5C, YELLOW = 0xFFFAA61A, PURPLE = 0xFFC9A7F0,
			OK_BORDER = 0xFF41814F, BAD_BORDER = 0xFF9E474A,
			CHIP = 0xFF313338, CHIP_BORDER = 0xFF55595F, CONTROL_HOVER = 0xFF4A4E55;

	/** Filled rectangle with 2px rounded corners. */
	static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
		if (w <= 0 || h <= 0) return;
		if (w < 5 || h < 5) {
			g.fill(x, y, x + w, y + h, color);
			return;
		}
		g.fill(x + 2, y, x + w - 2, y + h, color);
		g.fill(x + 1, y + 1, x + 2, y + h - 1, color);
		g.fill(x + w - 2, y + 1, x + w - 1, y + h - 1, color);
		g.fill(x, y + 2, x + 1, y + h - 2, color);
		g.fill(x + w - 1, y + 2, x + w, y + h - 2, color);
	}

	/** 1px rounded outline. */
	static void outline(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
		if (w < 5 || h < 5) return;
		g.fill(x + 2, y, x + w - 2, y + 1, color);
		g.fill(x + 2, y + h - 1, x + w - 2, y + h, color);
		g.fill(x, y + 2, x + 1, y + h - 2, color);
		g.fill(x + w - 1, y + 2, x + w, y + h - 2, color);
		g.fill(x + 1, y + 1, x + 2, y + 2, color);
		g.fill(x + w - 2, y + 1, x + w - 1, y + 2, color);
		g.fill(x + 1, y + h - 2, x + 2, y + h - 1, color);
		g.fill(x + w - 2, y + h - 2, x + w - 1, y + h - 1, color);
	}

	static void card(GuiGraphicsExtractor g, int x, int y, int w, int h, int bg, int border) {
		round(g, x, y, w, h, bg);
		outline(g, x, y, w, h, border);
	}

	static void card(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		card(g, x, y, w, h, CARD, CARD_BORDER);
	}

	static int chipWidth(Font font, String text) {
		return font.width(text) + 8;
	}

	/** A small rounded label; returns its width. */
	static int chip(GuiGraphicsExtractor g, Font font, String text, int x, int y, int fg, int border) {
		int w = chipWidth(font, text);
		round(g, x, y, w, 12, CHIP);
		outline(g, x, y, w, 12, border);
		g.text(font, text, x + 4, y + 2, fg, false);
		return w;
	}

	/** Text at a scale (headings). */
	static void big(GuiGraphicsExtractor g, Font font, String text, int x, int y, float scale, int color) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(scale, scale);
		g.text(font, text, 0, 0, color, false);
		g.pose().popMatrix();
	}

	/** Round-ish 7x7 badge with a mark (+ for missing, a tick for owned). */
	static void badge(GuiGraphicsExtractor g, int cx, int cy, int color, boolean tick) {
		g.fill(cx - 2, cy - 3, cx + 3, cy + 4, color);
		g.fill(cx - 3, cy - 2, cx + 4, cy + 3, color);
		int c = 0xFFFFFFFF;
		if (tick) {
			g.fill(cx - 2, cy, cx - 1, cy + 1, c);
			g.fill(cx - 1, cy + 1, cx, cy + 2, c);
			g.fill(cx, cy, cx + 1, cy + 1, c);
			g.fill(cx + 1, cy - 1, cx + 2, cy, c);
		} else {
			g.fill(cx - 2, cy, cx + 3, cy + 1, c);
			g.fill(cx, cy - 2, cx + 1, cy + 3, c);
		}
	}

	/** A thin bar, filled from the left. */
	static void bar(GuiGraphicsExtractor g, int x, int y, int w, int h, double part, int color) {
		g.fill(x, y, x + w, y + h, TINT);
		int f = (int) Math.round(w * Math.max(0, Math.min(1, part)));
		if (f > 0) g.fill(x, y, x + f, y + h, color);
	}

	static boolean in(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	/** A clickable rounded button drawn by the screen (vanilla buttons don't match the theme). */
	static final class Pill {
		final Supplier<String> label;
		final int x, y, w, h;
		final Runnable action;
		final String tooltip;
		final boolean primary;
		/** Right-click action (the previous value of a cycling button), or null. */
		Runnable back;
		boolean active = true;
		/** Drawn as an on/off switch while the label starts with On or Off. */
		boolean toggle;

		Pill(Supplier<String> label, int x, int y, int w, int h, Runnable action, String tooltip, boolean primary) {
			this.label = label;
			this.x = x;
			this.y = y;
			this.w = w;
			this.h = h;
			this.action = action;
			this.tooltip = tooltip;
			this.primary = primary;
		}

		boolean hit(double mx, double my) {
			return active && in(mx, my, x, y, w, h);
		}

		private void drawSwitch(GuiGraphicsExtractor g, Font font, boolean hov) {
			String text = label.get();
			boolean on = text.startsWith("On");
			int sx = x + w - 24, sy = y + (h - 12) / 2;
			round(g, sx, sy, 24, 12, on ? (hov ? ACCENT_HOVER : ACCENT_DARK) : hov ? CONTROL_HOVER : TINT);
			outline(g, sx, sy, 24, 12, on ? ACCENT_HOVER : CHIP_BORDER);
			round(g, on ? sx + 14 : sx + 2, sy + 2, 8, 8, on ? 0xFFFFFFFF : 0xFFB5BAC1);
			String extra = text.replaceFirst("^(On|Off) ?", ""); // "On (12.5M)"
			if (!extra.isEmpty()) g.text(font, extra, sx - 5 - font.width(extra), y + (h - 8) / 2, MUTED, false);
		}

		void draw(GuiGraphicsExtractor g, Font font, int mx, int my) {
			boolean hov = hit(mx, my);
			if (toggle) {
				drawSwitch(g, font, hov);
				return;
			}
			int bg = !active ? (primary ? ACCENT_DARK : STRIP) : // an inactive primary pill is the section you're in
					 primary ? (hov ? ACCENT_HOVER : ACCENT_DARK) : (hov ? CONTROL_HOVER : 0xFF3C3F45);
			int border = !active ? (primary ? ACCENT_HOVER : CARD_BORDER) : primary ? ACCENT_HOVER : (hov ? BORDER_HOVER : CHIP_BORDER);
			round(g, x, y, w, h, bg);
			outline(g, x, y, w, h, border);
			String text = FlipperScreen.ellipsizeStatic(font, label.get(), w - 6);
			g.text(font, text, x + (w - font.width(text)) / 2, y + (h - 8) / 2, !active && !primary ? FAINT : TEXT, false);
		}
	}
}
