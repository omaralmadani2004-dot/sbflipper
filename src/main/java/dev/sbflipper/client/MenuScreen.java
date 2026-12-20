package dev.sbflipper.client;

import dev.sbflipper.core.AuctionFlipper;
import dev.sbflipper.core.FlipperService;
import dev.sbflipper.core.Fmt;
import dev.sbflipper.core.MoneyMethods;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The main menu: a grid of cards, arranged like SkyBlock Overhaul's hub. Two big tiles for the two
 * sections, a small tile per tool, a card with the best flips and methods right now, and a footer.
 */
public final class MenuScreen extends Screen {
	/** One clickable tile. Positions are set by init(). */
	private record Tile(String title, String sub, String icon, String help, Runnable open, int x, int y, int w, int h, Style style) {}

	private enum Style { FEATURED, BIG, TOOL }

	/** A line of the "Best right now" card. */
	private record Line(String name, String value, int color, Runnable open) {}

	private record Hit(int x, int y, int w, int h, String help, Runnable open) {}

	private final List<Tile> tiles = new ArrayList<>();
	private final List<Hit> hits = new ArrayList<>();
	private volatile List<AuctionFlipper.Flip> flips = List.of();
	private volatile List<MoneyMethods.Result> methods = List.of();
	private int px, py, pw, ph, heroH, footerY;
	private int bestX, bestY, bestW, bestH;
	private int ticks;

	public MenuScreen() {
		super(Component.literal("SkyBlock Flipper"));
	}

	@Override
	protected void init() {
		tiles.clear();
		boolean small = height < 256;
		int gap = small ? 4 : 6, big = small ? 32 : 40, tool = small ? 25 : 29, rows = 4;
		heroH = small ? 28 : 34;
		int footer = small ? 15 : 18, pad = small ? 5 : 8;
		pw = Math.min(width - 12, 440);
		ph = heroH + pad + big + gap + rows * tool + (rows - 1) * gap + pad + footer;
		px = (width - pw) / 2;
		py = Math.max(2, (height - ph) / 2);
		footerY = py + ph - footer;

		int x = px + 10, w = pw - 20, y = py + heroH + pad;
		int left = (w - gap) * 2 / 3, right = w - gap - left;
		tiles.add(new Tile("Auction flips", "Underpriced items, with filters", "GOLD_BLOCK", "BINs below what they resell for. Pick a kind of item, rarity, clean or upgraded, and a minimum profit",
				tab(FlipperScreen.Tab.AUCTIONS), x, y, left, big, Style.FEATURED));
		tiles.add(new Tile(right < 120 ? "Methods" : "Money Making", "Coins per hour", "DIAMOND_SWORD", "Farming, mining, slayers, fishing and more, with the full gear for each level",
				tab(FlipperScreen.Tab.MONEY_ALL), x + left + gap, y, right, big, Style.BIG));
		y += big + gap;

		int tw = (left - gap) / 2;
		Object[][] tools = {
				{"Bazaar", "/flips bz", "HOPPER", "Buy order to sell offer flips", FlipperScreen.Tab.BAZAAR},
				{"Craft", "/flips craft", "WORKBENCH", "Buy the ingredients, craft, sell the result", FlipperScreen.Tab.CRAFT},
				{"Forge", "/flips forge", "LAVA_BUCKET", "Dwarven Mines forge recipes by profit and time", FlipperScreen.Tab.FORGE},
				{"NPC", "/flips npc", "EMERALD", "Buy from shops to sell on the bazaar, and the other way round", FlipperScreen.Tab.NPC},
				{"Orders", "/flips orders", "PAPER", "Your bazaar orders, and when someone outbids you", FlipperScreen.Tab.ORDERS},
				{"Search", "/flips search", "COMPASS", "Price of any item, and your watchlist", FlipperScreen.Tab.SEARCH},
				{"Profit", "/flips profit", "GOLD_NUGGET", "What you made: finished flips, items you hold, and a chart", FlipperScreen.Tab.PROFIT},
				{"AI helper", "/flips ai", "NETHER_STAR", "A free AI on your own PC reads the market and suggests what to do. Needs Ollama", FlipperScreen.Tab.AI}};
		for (int i = 0; i < tools.length; i++) {
			Object[] t = tools[i];
			tiles.add(new Tile((String) t[0], (String) t[1], (String) t[2], (String) t[3], tab((FlipperScreen.Tab) t[4]),
					x + (i % 2) * (tw + gap), y + (i / 2) * (tool + gap), tw, tool, Style.TOOL));
		}
		bestX = x + left + gap;
		bestY = y;
		bestW = right;
		bestH = rows * tool + (rows - 1) * gap;
		requestData();
	}

	private Runnable tab(FlipperScreen.Tab t) {
		return () -> {
			if (t.isMoney()) FlipperScreen.moneyDetail = null;
			Compat.openScreen(minecraft, new FlipperScreen(t));
		};
	}

	private void requestData() {
		FlipperService svc = SbFlipperClient.service;
		svc.auctionFlips().whenComplete((s, err) -> {
			if (s != null) flips = List.copyOf(s.flips().subList(0, Math.min(8, s.flips().size())));
			if (err != null) dev.sbflipper.core.Errors.once("menu auctions", err);
		});
		svc.moneyMethods().whenComplete((l, err) -> {
			if (l != null) {
				FlipperScreen.moneyResults(l); // a guide opened from here needs them
				java.util.Set<String> seen = new java.util.HashSet<>(); // the best of each category, or 12 gemstones fill the list
				methods = l.stream().filter(r -> r.kind() != MoneyMethods.Kind.SHARDS && r.main() != null && r.main().coinsPerHour() > 0 && (r.tracked() == null || !r.tracked().few()) && (r.note() == null || !r.note().startsWith("Only while")))
						.sorted(Comparator.comparingDouble((MoneyMethods.Result r) -> -r.main().coinsPerHour())).filter(r -> seen.add(r.category())).limit(8).toList();
			}
			if (err != null) dev.sbflipper.core.Errors.once("menu methods", err);
		});
	}

	@Override
	public void tick() {
		if (++ticks % 300 == 0) requestData();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	// ------------------------------------------------------------------ drawing

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		super.extractBackground(g, mouseX, mouseY, a);
		Ui.card(g, px, py, pw, ph, Ui.PANEL, Ui.PANEL_BORDER);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		super.extractRenderState(g, mouseX, mouseY, a);
		hits.clear();
		// hero: badge, title, what the prices are doing, close
		int by = py + (heroH - 22) / 2;
		Ui.card(g, px + 10, by, 22, 22, 0xFF111317, 0xFF3A8F95);
		g.item(Icons.of("GOLD_INGOT"), px + 13, by + 3);
		int closeW = font.width("Close") + 12;
		g.text(font, "SkyBlock Flipper", px + 38, by + 2, Ui.TEXT, false);
		g.text(font, FlipperScreen.ellipsizeStatic(font, SbFlipperClient.service.shortStatus(), pw - 38 - closeW - 20), px + 38, by + 13, Ui.MUTED, false);
		link(g, "Close", px + pw - 10 - closeW, by + 4, mouseX, mouseY, null, this::onClose, true);
		g.fill(px + 10, py + heroH - 1, px + pw - 10, py + heroH, Ui.DIVIDER);

		for (Tile t : tiles) drawTile(g, t, mouseX, mouseY);
		drawBest(g, mouseX, mouseY);

		// footer
		g.fill(px + 10, footerY, px + pw - 10, footerY + 1, Ui.DIVIDER);
		int fy = footerY + (py + ph - footerY - 8) / 2 + 1;
		int right = px + pw - 10;
		right -= font.width("Settings");
		link(g, "Settings", right, fy, mouseX, mouseY, "Budget, limits, alerts and the HUD", tab(FlipperScreen.Tab.SETTINGS), false);
		g.text(font, FlipperScreen.ellipsizeStatic(font, "Info only: you click, you buy", right - px - 20), px + 10, fy, Ui.FAINT, false);

		for (Tile t : tiles) if (Ui.in(mouseX, mouseY, t.x, t.y, t.w, t.h)) tip(g, t.help, mouseX, mouseY);
		for (Hit h : hits) if (h.help != null && Ui.in(mouseX, mouseY, h.x, h.y, h.w, h.h)) tip(g, h.help, mouseX, mouseY);
	}

	private void tip(GuiGraphicsExtractor g, String text, int mx, int my) {
		List<Component> lines = new ArrayList<>();
		for (String l : Tables.wrap(text, 44)) lines.add(Component.literal(l).withColor(Ui.SOFT));
		g.setComponentTooltipForNextFrame(font, lines, mx, my);
	}

	private void link(GuiGraphicsExtractor g, String text, int x, int y, int mx, int my, String help, Runnable open, boolean button) {
		int w = font.width(text) + (button ? 12 : 0), h = button ? 14 : 10;
		boolean hov = Ui.in(mx, my, x, y - (button ? 0 : 1), w, h);
		if (button) Ui.card(g, x, y, w, h, hov ? Ui.CONTROL_HOVER : Ui.CHIP, Ui.CHIP_BORDER);
		g.text(font, text, x + (button ? 6 : 0), y + (button ? 3 : 0), hov ? Ui.TEXT : button ? Ui.SOFT : Ui.BANNER_TEXT, false);
		hits.add(new Hit(x, y - (button ? 0 : 1), w, h, help, open));
	}

	private void drawTile(GuiGraphicsExtractor g, Tile t, int mx, int my) {
		boolean hov = Ui.in(mx, my, t.x, t.y, t.w, t.h), featured = t.style == Style.FEATURED, tool = t.style == Style.TOOL;
		int bg = featured ? (hov ? Ui.BANNER_HOVER : Ui.BANNER) : hov ? Ui.CARD_HOVER : Ui.CARD;
		int border = featured ? (hov ? Ui.ACCENT_DARK : Ui.BANNER_BORDER) : hov ? Ui.BORDER_HOVER : Ui.CARD_BORDER;
		Ui.card(g, t.x, t.y, t.w, t.h, bg, border);
		int box = tool ? 20 : 24, ix = t.x + (tool ? 5 : 8), iy = t.y + (t.h - box) / 2;
		Ui.round(g, ix, iy, box, box, Ui.TINT);
		g.item(Icons.of(t.icon), ix + (box - 16) / 2, iy + (box - 16) / 2 - (hov ? 1 : 0));
		int tx = ix + box + (tool ? 5 : 8), arrow = featured ? 14 : 0, tw = t.x + t.w - 4 - tx - arrow, ty = t.y + (t.h - 19) / 2;
		boolean sub = font.width(t.sub) <= tw; // on a small window the title alone, not "/fli..."
		if (!sub) ty += 5;
		g.text(font, FlipperScreen.ellipsizeStatic(font, t.title, tw), tx, ty, t.style == Style.BIG ? Ui.ACCENT : Ui.TEXT, false);
		if (sub) g.text(font, t.sub, tx, ty + 11, featured ? Ui.BANNER_TEXT : tool && hov ? Ui.ACCENT : tool ? Ui.FAINT : Ui.MUTED, false);
		if (featured) g.text(font, ">", t.x + t.w - 13 + (hov ? 2 : 0), t.y + (t.h - 8) / 2, Ui.ACCENT, false);
	}

	/** The right-hand card: the top auction flips, then the best methods by what players make. */
	private void drawBest(GuiGraphicsExtractor g, int mx, int my) {
		Ui.card(g, bestX, bestY, bestW, bestH);
		int x = bestX + 7, y = bestY + 6, w = bestW - 14, bottom = bestY + bestH - 5;
		int perList = Math.max(1, ((bottom - y) - 2 * 12 - 4) / 10 / 2);
		List<Line> a = new ArrayList<>(), b = new ArrayList<>();
		for (AuctionFlipper.Flip f : flips) a.add(new Line(f.listing().name(), "+" + Fmt.coins(f.profit()), Ui.GREEN, tab(FlipperScreen.Tab.AUCTIONS)));
		for (MoneyMethods.Result r : methods) b.add(new Line(r.name(), Fmt.coins(r.main().coinsPerHour()), Ui.GOLD, () -> {
			FlipperScreen.openGuide(r.id());
			Compat.openScreen(minecraft, new FlipperScreen(FlipperScreen.Tab.MONEY_ALL));
		}));
		y = list(g, "Top flips", a, SbFlipperClient.service.auctionsReady() ? "No flips right now" : "Reading auctions...", x, y, w, perList, mx, my) + 4;
		list(g, "Best coins/hr", b, "Waiting for prices...", x, y, w, perList, mx, my);
	}

	private int list(GuiGraphicsExtractor g, String head, List<Line> lines, String empty, int x, int y, int w, int max, int mx, int my) {
		g.text(font, FlipperScreen.ellipsizeStatic(font, head, w), x, y, Ui.TEXT, false);
		y += 12;
		if (lines.isEmpty()) g.text(font, FlipperScreen.ellipsizeStatic(font, empty, w - 6), x + 6, y, Ui.FAINT, false);
		for (int i = 0; i < Math.min(max, lines.size()); i++) {
			Line l = lines.get(i);
			int ly = y + i * 10;
			boolean hov = Ui.in(mx, my, x, ly - 1, w, 10);
			g.fill(x, ly - 1, x + 1, ly + 9, hov ? Ui.ACCENT_DARK : Ui.BANNER_BORDER);
			int vw = font.width(l.value);
			g.text(font, FlipperScreen.ellipsizeStatic(font, l.name, w - vw - 9), x + 5, ly, hov ? Ui.TEXT : Ui.SOFT, false);
			g.text(font, l.value, x + w - vw, ly, l.color, false);
			hits.add(new Hit(x, ly - 1, w, 10, l.name, l.open));
		}
		return y + max * 10;
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
		if (click.button() == 0) {
			for (Hit h : new ArrayList<>(hits)) if (Ui.in(click.x(), click.y(), h.x, h.y, h.w, h.h)) {
				h.open.run();
				return true;
			}
			for (Tile t : new ArrayList<>(tiles)) if (Ui.in(click.x(), click.y(), t.x, t.y, t.w, t.h)) {
				t.open.run();
				return true;
			}
		}
		return super.mouseClicked(click, doubled);
	}

	/** The window's key closes it again. */
	@Override
	public boolean keyPressed(KeyEvent input) {
		if (SbFlipperClient.openKey != null && SbFlipperClient.openKey.matches(input)) {
			onClose();
			return true;
		}
		return super.keyPressed(input);
	}
}
