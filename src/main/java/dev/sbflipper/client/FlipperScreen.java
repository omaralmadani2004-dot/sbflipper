package dev.sbflipper.client;

import dev.sbflipper.core.AhFilter;
import dev.sbflipper.core.AuctionFlipper;
import dev.sbflipper.core.FlipConfig;
import dev.sbflipper.core.FlipperService;
import dev.sbflipper.core.Fmt;
import dev.sbflipper.core.MarketAdvisor;
import dev.sbflipper.core.MoneyMethods;
import dev.sbflipper.core.OrderTracker;
import dev.sbflipper.core.ProfitTracker;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.Supplier;

/**
 * The flipper window. Two sections: Flipping (a tab per flip type, your bazaar orders, search and
 * watchlist, profit tracking) and Money Making (method cards; each opens a gear guide). Rows show
 * details on hover; left-click opens the Hypixel menu, right-click hides / watches / removes.
 * Opened with the keybind (B by default) or /flips.
 */
public final class FlipperScreen extends Screen {
	/** The two halves of the window: flipping tools, and money-making methods. */
	enum Section { FLIPPING, MONEY }

	enum Tab {
		BAZAAR("Bazaar", "BZ", "BZ", Section.FLIPPING), AUCTIONS("Auctions", "AH", "AH", Section.FLIPPING),
		CRAFT("Craft", "Craft", "Cft", Section.FLIPPING), FORGE("Forge", "Forge", "Frg", Section.FLIPPING),
		NPC("NPC", "NPC", "NPC", Section.FLIPPING), ORDERS("Orders", "Orders", "Ord", Section.FLIPPING),
		SEARCH("Search", "Search", "Find", Section.FLIPPING), PROFIT("Profit", "Profit", "P/L", Section.FLIPPING),
		AI("AI helper", "AI", "AI", Section.FLIPPING),
		MONEY_ALL("All methods", "All", "All", Section.MONEY), MONEY_FARMING("Farming", "Farming", "Farm", Section.MONEY),
		MONEY_MINING("Mining", "Mining", "Mine", Section.MONEY), MONEY_COMBAT("Slayer & combat", "Combat", "Cmb", Section.MONEY),
		MONEY_HUNTING("Hunting", "Hunting", "Hunt", Section.MONEY), MONEY_OTHER("Fishing & more", "Fishing+", "Fish", Section.MONEY),
		SETTINGS("Settings", "Settings", "Opt", null); // shown in both sections

		final String label, shortLabel, tinyLabel;
		final Section section;

		Tab(String label, String shortLabel, String tinyLabel, Section section) {
			this.label = label;
			this.shortLabel = shortLabel;
			this.tinyLabel = tinyLabel;
			this.section = section;
		}

		boolean isFlips() {
			return this == BAZAAR || this == AUCTIONS || this == CRAFT || this == FORGE || this == NPC;
		}

		boolean isMoney() {
			return section == Section.MONEY;
		}

		boolean shownIn(Section s) {
			return section == null || section == s;
		}
	}

	static Section section = Section.FLIPPING;
	private static Tab lastFlipTab = Tab.AUCTIONS, lastMoneyTab = Tab.MONEY_ALL;
	/** Money method whose guide page is open (null = the cards). */
	static String moneyDetail;
	private static volatile List<MoneyMethods.Result> moneyResults = List.of();

	static Tab lastTab = Tab.AUCTIONS;
	/** Search box text, kept between openings. */
	static String lastQuery = "";
	/** Profit tab view: 0 finished flips, 1 holding, 2 chart. */
	static int profitView = 0;
	private static int settingsPage = 0;
	/** Money cards: which gear level to rank and show (index into MoneyMethods.TIERS), 4 = what players make on average, 5 = name. */
	private static int moneySort = 4;

	private static final int ROW_H = 12;
	private static final int COL_W = 54;
	private static final int MENU_W = 34, SIDE_W = 92;
	private static final int STATS_H = 46;
	private static final int FILTER_H = 18;
	private static final double[] AH_MIN_PROFITS = {50e3, 100e3, 250e3, 500e3, 1e6, 2.5e6, 5e6, 10e6, 25e6};
	private static final int CARD_H = 40, CARD_GAP = 6;
	private static final String[] CORNERS = {"Top left", "Top right", "Bottom left", "Bottom right"};

	private final Tab tab;
	private volatile Tables.Table table;
	/** The table as built, before any column sort. */
	private volatile Tables.Table rawTable;
	private int[] order = new int[0];
	private volatile boolean loading;
	private long requestId;
	private int scroll;
	private int ticks;
	private EditBox search;
	private volatile boolean removed;
	private volatile AuctionFlipper.Scan scan = AuctionFlipper.Scan.EMPTY;
	private List<OrderTracker.Order> orderSnapshot = List.of();
	private GuidePage guide;

	/** The whole window; px and pw are the part right of the sidebar (the same without one). */
	private int ox, ow;
	private boolean side;
	private int px, py, pw, ph, content, listTop, listBottom, footerY;
	private final List<SettingRow> settingRows = new ArrayList<>();
	private int settingsBottom;
	private final List<Ui.Pill> pills = new ArrayList<>();
	private record TabHit(Tab tab, int x, int y, int w, int h) {}
	private final List<TabHit> tabHits = new ArrayList<>();

	public FlipperScreen(Tab tab) {
		super(Component.literal("SkyBlock Flipper"));
		this.tab = tab;
		lastTab = tab;
		if (tab.section != null) section = tab.section;
		if (tab.section == Section.FLIPPING) lastFlipTab = tab;
		if (tab.isMoney()) lastMoneyTab = tab;
	}

	/** What the key and /flips open. */
	static Screen home() {
		return SbFlipperClient.config.openMenu ? new MenuScreen() : new FlipperScreen(lastTab);
	}

	/** Opens a section on the tab you last used there. */
	static FlipperScreen openSection(Section s) {
		section = s;
		return new FlipperScreen(s == Section.MONEY ? lastMoneyTab : lastFlipTab);
	}

	static Tab lastMoneyTab() {
		return lastMoneyTab;
	}

	static List<MoneyMethods.Result> moneyResults() {
		return moneyResults;
	}

	/** Called by the menu, so a guide opened from there has its numbers at once. */
	static void moneyResults(List<MoneyMethods.Result> list) {
		moneyResults = list;
	}

	/** Opens a method's guide page on its default step. */
	static void openGuide(String methodId) {
		moneyDetail = methodId;
		GuidePage.view = 0;
		GuidePage.stepIndex = -1;
		GuidePage.selectedSlot = null;
		GuidePage.rateTier = "Late";
	}

	private boolean detailView() {
		return tab.isMoney() && moneyDetail != null;
	}

	private boolean cardView() {
		return tab.isMoney() && moneyDetail == null;
	}

	private boolean chartView() {
		return tab == Tab.PROFIT && profitView == 2;
	}

	// ------------------------------------------------------------------ layout

	/** Room the menu button and the title take, from px + 8. */
	private int titleWidth() {
		return MENU_W + 4 + font.width("SkyBlock Flipper") + 8;
	}

	private Ui.Pill pill(String label, int x, int y, int w, Runnable action, String tooltip) {
		return pill(() -> label, x, y, w, action, tooltip, false);
	}

	private Ui.Pill pill(Supplier<String> label, int x, int y, int w, Runnable action, String tooltip, boolean primary) {
		Ui.Pill p = new Ui.Pill(label, x, y, w, 16, action, tooltip, primary);
		pills.add(p);
		return p;
	}

	/** A footer pill sized to its text; returns the x after it. */
	private int footerPill(String label, int x, Runnable action, String tooltip) {
		int w = font.width(label) + 14;
		pill(label, x, footerY, w, action, tooltip);
		return x + w + 4;
	}

	@Override
	protected void init() {
		pills.clear();
		tabHits.clear();
		side = !detailView() && width >= 576 && height >= 236; // room for a sidebar without losing columns
		ow = Math.min(width - 16, side ? 600 : detailView() ? 560 : 480);
		ox = (width - ow) / 2;
		px = side ? ox + SIDE_W : ox;
		pw = ow - (px - ox);
		py = 6;
		ph = height - 12;
		content = py + (side ? 32 : 47);
		listTop = switch (tab) {
			case PROFIT -> content + STATS_H + 14;
			case SEARCH -> content + 20 + 14;
			case AUCTIONS -> content + 2 * FILTER_H + 14;
			case AI -> content + 20 + 22 + 14;
			default -> content + 14;
		};
		listBottom = py + ph - 26;
		footerY = py + ph - 21;

		// menu button, title, section switch
		pill("Menu", ox + 6, py + 6, MENU_W, () -> Compat.openScreen(minecraft, new MenuScreen()), "Back to the main menu");
		if (!side) sectionPills(px + 8 + titleWidth());

		int x = px + 8;
		if (detailView()) {
			x = footerPill("< Back", x, () -> {
				moneyDetail = null;
				Compat.openScreen(minecraft, new FlipperScreen(tab));
			}, "Back to all methods");
			guide = new GuidePage(minecraft, font, px, py, pw, ph, moneyDetail, pills::add, () -> { if (!removed) requestData(); });
			for (EditBox b : guide.buildBoxes()) addRenderableWidget(b);
			MoneyMethods.Result r = detailResult();
			if (GuidePage.view == 1 && r != null && (r.kind() == MoneyMethods.Kind.FARMING || r.kind() == MoneyMethods.Kind.GEMSTONE || r.kind() == MoneyMethods.Kind.LOOT)) {
				footerPill("Read tab list", x, guide::readTabList, "Fill in your stats from Hypixel's tab list (turn on the Stats widget with /widget)");
			}
			if (GuidePage.view == 4) guide.profileButtons((label, tip, action) -> footerPill(label, nextPill(), action, tip));
			pill("Close", px + pw - 58, footerY, 50, this::onClose, null);
			requestData();
			return;
		}
		guide = null;
		switch (tab) {
			case SETTINGS -> buildSettings();
			case PROFIT -> {
				String[] views = {"View: Finished", "View: Holding", "View: Chart"};
				x = footerPill(views[profitView], x, () -> {
					profitView = (profitView + 1) % 3;
					Compat.openScreen(minecraft, new FlipperScreen(Tab.PROFIT));
				}, "Finished flips, items you're holding, or profit per day");
				x = footerPill("Reset session", x, () -> SbFlipperClient.tracker.resetSession(), "Start session profit and money/hr from zero. All-time totals stay.");
				footerPill("Export CSV", x, this::exportCsv, "Save your flips to config/sbflipper/profits.csv (opens in Excel or Sheets)");
				requestData();
			}
			case ORDERS -> {
				footerPill("Clear filled", x, () -> {
					SbFlipperClient.service.orders().clearFilled();
					requestData();
				}, "Remove filled orders from the list");
				requestData();
			}
			case SEARCH -> {
				search = new EditBox(font, px + 8, content, pw - 16, 16, Component.literal("Search"));
				search.setMaxLength(50);
				search.setHint(Component.literal("Search any item; right-click a result to watch it"));
				search.setValue(lastQuery);
				search.setResponder(q -> {
					lastQuery = q;
					scroll = 0;
					requestData();
				});
				addRenderableWidget(search);
				setInitialFocus(search);
				requestData();
			}
			case AI -> {
				buildAi();
				requestData();
			}
			default -> {
				if (tab == Tab.AUCTIONS) buildAuctionFilters();
				if (cardView()) {
					x = footerPill("Rank by: " + sortName(), x, () -> {
						moneySort = (moneySort + 1) % 6;
						applyMoneySort();
					}, "What the cards show and rank by: a gear level, or what players really make on average (SkyCofl)");
				}
				footerPill("Refresh", x, () -> {
					SbFlipperClient.service.refreshNow();
					requestData();
				}, "Fetch new prices and recalculate");
				if (cardView()) applyMoneySort();
				if (table == null) requestData();
			}
		}
		pill("Close", px + pw - 58, footerY, 50, this::onClose, null);
	}

	/** The two halves of the window, in the header of a window too narrow for the sidebar. */
	private void sectionPills(int x) {
		Ui.Pill flip = pill(() -> "Flipping", x, py + 6, 58, () -> Compat.openScreen(minecraft, openSection(Section.FLIPPING)),
				"Bazaar, AH, craft and NPC flips, orders, profit", section == Section.FLIPPING);
		Ui.Pill money = pill(() -> "Money Making", x + 62, py + 6, 82, () -> {
			moneyDetail = null;
			Compat.openScreen(minecraft, openSection(Section.MONEY));
		}, "Coins/hr for farming, mining, slayers, fishing and more, with the gear for each level", section == Section.MONEY);
		flip.active = section != Section.FLIPPING || detailView();
		money.active = section != Section.MONEY || detailView();
	}

	/** Two rows above the auction list: what kind of item, then rarity, upgrades and minimum profit. */
	private void buildAuctionFilters() {
		FlipConfig c = SbFlipperClient.config;
		int x = px + 8, y = content - 2, y2 = y + FILTER_H;
		AhFilter.Type[] types = AhFilter.Type.values();
		int chips = -3;
		for (AhFilter.Type t : types) chips += font.width(t.chip) + 8 + 3;
		if (chips <= pw - 16) {
			for (AhFilter.Type t : types) {
				int w = font.width(t.chip) + 8;
				pill(() -> t.chip, x, y, w, () -> {
					c.ahType = t.name();
					filterChanged();
				}, t.label + ": " + t.help, AhFilter.type(c.ahType) == t);
				x += w + 3;
			}
			x = px + 8;
		} else {
			cycle(() -> "Type: " + AhFilter.type(c.ahType).label, x, y, pw - 16, "Kind of item. Right-click: previous",
					d -> c.ahType = types[Math.floorMod(AhFilter.type(c.ahType).ordinal() + d, types.length)].name());
		}
		x = cycle(() -> "Rarity: " + (c.ahTier.equals("ANY") ? "Any" : Fmt.prettyId(c.ahTier)), x, y2, Math.min(112, (pw - 24) / 3), "Rarity of the item. Right-click: previous",
				d -> c.ahTier = AhFilter.TIERS.get(Math.floorMod(AhFilter.TIERS.indexOf(c.ahTier) + d, AhFilter.TIERS.size())));
		AhFilter.State[] states = AhFilter.State.values();
		x = cycle(() -> AhFilter.state(c.ahState).label, x, y2, Math.min(80, (pw - 24) / 3),
				"Clean: no upgrades in the value, easiest to resell. Upgraded: the value counts upgrades", d -> c.ahState = states[Math.floorMod(AhFilter.state(c.ahState).ordinal() + d, states.length)].name());
		cycle(() -> "Min " + Fmt.coins(c.ahMinProfit), x, y2, Math.min(70, (pw - 24) / 3), "Minimum profit for this list only. Snipe alerts and the other tabs keep their own. Right-click: lower",
				d -> c.ahMinProfit = step(AH_MIN_PROFITS, c.ahMinProfit, d));
	}

	/** A filter button: click for the next value, right-click for the previous. Returns the x after it. */
	private int cycle(Supplier<String> label, int x, int y, int w, String help, java.util.function.IntConsumer move) {
		Ui.Pill p = pill(label, x, y, w, () -> {
			move.accept(1);
			filterChanged();
		}, help, false);
		p.back = () -> {
			move.accept(-1);
			filterChanged();
		};
		return x + w + 4;
	}

	private void filterChanged() {
		SbFlipperClient.saveConfig();
		FlipperScreen next = new FlipperScreen(tab); // rebuilt so the picked chip lights up
		next.scan = scan;
		next.rawTable = rawTable;
		Compat.openScreen(minecraft, next);
		next.requestData();
	}

	private void buildAi() {
		FlipperService svc = SbFlipperClient.service;
		int x = px + 8;
		if (svc.aiModel() == null) {
			pill(() -> "Check again", x, content, 90, () -> svc.checkAi().thenRun(this::reopenAi), "Looks for Ollama on this PC again", true);
		} else {
			pill(() -> svc.aiAsking() ? "Analysing..." : "Analyse market", x, content, 100, () -> {
				svc.askAi();
				requestData();
			}, "A free AI on this PC compares the current flips, bazaar movers and money methods with your budget. Nothing is sent to the internet. The game may stutter while it thinks.", true);
			int w = Math.min(130, font.width("Model: " + svc.aiModel()) + 12);
			Ui.Pill p = pill(() -> "Model: " + svc.aiModel(), px + pw - 8 - w, content, w, () -> {
				svc.nextAiModel(1);
				reopenAi();
			}, svc.aiModel() + ". Click for the next model installed in Ollama, right-click for the previous", false);
			p.back = () -> {
				svc.nextAiModel(-1);
				reopenAi();
			};
		}
		if (!svc.aiChecked()) svc.checkAi().thenRun(this::reopenAi);
	}

	/** Rebuilds the AI tab (its buttons depend on what Ollama has), unless you've moved on. */
	private void reopenAi() {
		minecraft.execute(() -> {
			if (!removed) Compat.openScreen(minecraft, new FlipperScreen(Tab.AI));
		});
	}

	@Override
	public void removed() {
		removed = true;
		super.removed();
	}

	/** Two lines under the buttons: the error, the summary, or what this tab does. */
	private void drawAi(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		FlipperService svc = SbFlipperClient.service;
		MarketAdvisor.Advice a = svc.advice();
		String text = svc.aiModel() != null && svc.aiError() != null ? svc.aiError() : svc.aiModel() != null && a != null ? a.summary()
				: !svc.aiChecked() ? "Looking for Ollama on this PC..."
				: !svc.aiRunning() ? "Needs Ollama, a free app that runs AI on your own PC. Start it (or get it from ollama.com), then press Check again."
				: svc.aiModel() == null ? "Ollama is running but has no model yet. Open a terminal, type: ollama pull qwen2.5:7b   then press Check again."
				: "A free AI on your PC compares the flips and methods found here and says which look best. It only suggests: it can't buy, sell or click anything.";
		List<String> lines = Tables.wrap(text, Math.max(20, (pw - 20) / 6));
		for (int i = 0; i < Math.min(2, lines.size()); i++) {
			String line = i == 1 && lines.size() > 2 ? lines.get(i) + "..." : lines.get(i);
			g.text(font, ellipsize(line, pw - 20), px + 10, content + 20 + i * 10, svc.aiModel() != null && svc.aiError() != null ? Ui.RED : Ui.MUTED, false);
		}
		if (lines.size() > 2 && Ui.in(mouseX, mouseY, px + 8, content + 19, pw - 16, 20)) {
			g.setComponentTooltipForNextFrame(font, Tables.wrap(text, 60).stream().map(s -> (Component) Component.literal(s).withColor(Ui.MUTED)).toList(), mouseX, mouseY);
		}
		if (a != null && svc.aiModel() != null) {
			String when = Fmt.duration(Math.max(0, (System.currentTimeMillis() - a.at()) / 1000)) + " ago, " + a.model();
			g.text(font, ellipsize(when, pw - 16 - 108 - 130 - 8), px + 8 + 108, content + 4, Ui.FAINT, false);
		}
	}

	/** Why the auction list isn't longer, right of the filters. */
	private void drawHidden(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		List<String> why = Tables.hiddenBy(scan);
		int x = px + 8, y = content - 2 + FILTER_H;
		for (Ui.Pill p : pills) if (p.y == y) x = Math.max(x, p.x + p.w + 6);
		int w = px + pw - 8 - x;
		if (why.isEmpty() || w < 40) return;
		g.text(font, ellipsize("+" + why.get(0), w), x, y + 4, Ui.FAINT, false);
		if (Ui.in(mouseX, mouseY, x, y, w, 16)) {
			List<Component> tip = new ArrayList<>();
			tip.add(Component.literal("More flips hidden by your settings").withColor(Tables.GOLD));
			for (String s : why) tip.add(Component.literal("  " + s).withColor(Tables.AQUA));
			tip.add(Component.literal("Budget and the rest are in the Settings tab").withColor(Tables.GRAY));
			g.setComponentTooltipForNextFrame(font, tip, mouseX, mouseY);
		}
	}

	private static String sortName() {
		return moneySort < 4 ? MoneyMethods.TIERS[moneySort] : moneySort == 4 ? "Average" : "Name";
	}

	private void applyMoneySort() {
		if (moneySort < 5) SORT.put(tab, new int[]{moneySort + 1, 1});
		else SORT.put(tab, new int[]{0, -1});
		scroll = 0;
		applySort();
		for (Ui.Pill p : pills) if (p.label.get().startsWith("Rank by")) {
			pills.set(pills.indexOf(p), new Ui.Pill(() -> "Rank by: " + sortName(), p.x, p.y, p.w, p.h, p.action, p.tooltip, false));
			break;
		}
	}

	/** Where the next footer button goes: after the last one. */
	private int nextPill() {
		int x = px + 8;
		for (Ui.Pill p : pills) if (p.y == footerY) x = Math.max(x, p.x + p.w + 4);
		return x;
	}

	private MoneyMethods.Result detailResult() {
		for (MoneyMethods.Result r : moneyResults) if (r.id().equals(moneyDetail)) return r;
		return null;
	}

	private void switchTo(Tab t) {
		if (t.isMoney()) moneyDetail = null;
		Compat.openScreen(minecraft, new FlipperScreen(t));
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void tick() {
		ticks++;
		switch (tab) {
			case PROFIT, ORDERS, AI -> { if (ticks % 20 == 0) requestData(); }   // local data: every second
			case SEARCH -> { if (ticks % 100 == 0) requestData(); }
			case SETTINGS -> { }
			default -> { if (ticks % 300 == 0) requestData(); }               // flips and methods: every 15 seconds
		}
	}

	// ------------------------------------------------------------------ data

	private void requestData() {
		FlipperService svc = SbFlipperClient.service;
		long id = ++requestId;
		long now = System.currentTimeMillis();
		loading = true;
		CompletableFuture<Tables.Table> f = switch (tab) {
			case BAZAAR -> svc.bazaarFlips().thenApply(l -> Tables.bazaar(l, svc));
			case AUCTIONS -> svc.auctionFlips().thenApply(s -> {
				scan = s;
				return Tables.auctions(s, svc.auctionsReady(), SbFlipperClient.recentSnipes(), svc);
			});
			case AI -> CompletableFuture.completedFuture(Tables.advice(svc.advice(), svc.aiModel() != null, svc.aiAsking()));
			case CRAFT -> svc.craftFlips().thenApply(l -> Tables.crafts(l, svc));
			case FORGE -> svc.forgeFlips().thenApply(l -> Tables.forges(l, svc));
			case NPC -> svc.npcShopFlips().thenCombine(svc.bazaarToNpcFlips(), (a, b) -> Tables.npc(a, b, svc));
			case ORDERS -> {
				orderSnapshot = svc.orders().orders();
				yield CompletableFuture.completedFuture(Tables.orders(orderSnapshot, now));
			}
			case SEARCH -> lastQuery.trim().length() < 2
					? CompletableFuture.completedFuture(Tables.watchlist(new ArrayList<>(SbFlipperClient.config.watchlist), svc))
					: svc.search(lastQuery).thenApply(r -> Tables.search(r, svc));
			case PROFIT -> CompletableFuture.completedFuture(switch (profitView) {
				case 1 -> Tables.profitHolding(SbFlipperClient.tracker.open(), svc, now);
				case 2 -> Tables.Table.message("");
				default -> Tables.profitRecent(SbFlipperClient.tracker.recent(200), now);
			});
			case SETTINGS -> CompletableFuture.completedFuture(Tables.Table.message(""));
			case MONEY_ALL, MONEY_FARMING, MONEY_MINING, MONEY_COMBAT, MONEY_HUNTING, MONEY_OTHER -> svc.moneyMethods().thenApply(l -> {
				moneyResults = l;
				if (guide != null) guide.recompute();
				return Tables.money(l, tab, svc.pricesReady());
			});
		};
		if (f.isDone()) { // built right here; no need to hop threads
			setTable(f.join());
			loading = false;
			clampScroll();
			return;
		}
		f.whenComplete((t, err) -> minecraft.execute(() -> {
			if (id != requestId) return;
			if (err != null) dev.sbflipper.core.Errors.once("window tab " + tab, err);
			setTable(err != null ? Tables.Table.message("Couldn't calculate: " + dev.sbflipper.core.Errors.describe(err) + "  (details in the game log)") : t);
			loading = false;
			clampScroll();
		}));
	}

	private int visibleRows() {
		return Math.max(1, (listBottom - listTop) / ROW_H);
	}

	private void clampScroll() {
		Tables.Table t = table;
		int rows = t == null ? 0 : cardView() ? (t.rows().size() + cardCols() - 1) / cardCols() : t.rows().size();
		int max = Math.max(0, rows - (cardView() ? cardRowsVisible() : visibleRows()));
		scroll = Math.max(0, Math.min(scroll, max));
	}

	// ------------------------------------------------------------------ sorting

	/** Per tab: {column (0 = name), direction (1 = high to low, -1 = low to high)}. Absent = the tab's own ranking. */
	private static final Map<Tab, int[]> SORT = new java.util.EnumMap<>(Tab.class);

	private void setTable(Tables.Table t) {
		rawTable = t;
		applySort();
	}

	/** Re-orders {@link #rawTable} into {@link #table}; {@link #order} maps each shown row to its original index. */
	private void applySort() {
		Tables.Table t = rawTable;
		if (t == null) {
			table = null;
			order = new int[0];
			return;
		}
		int n = t.rows().size();
		Integer[] idx = new Integer[n];
		for (int i = 0; i < n; i++) idx[i] = i;
		int[] st = SORT.get(tab);
		if (st != null && n > 1 && st[0] < t.headers().size()) {
			int col = st[0], dir = st[1];
			java.util.Comparator<Integer> cmp;
			if (col == 0) {
				cmp = java.util.Comparator.comparing(i -> t.rows().get(i).name().toLowerCase(Locale.ROOT));
				if (dir == 1) cmp = cmp.reversed();
			} else {
				cmp = (a, b) -> {
					double x = sortValue(t.rows().get(a), col - 1), y = sortValue(t.rows().get(b), col - 1);
					boolean nx = Double.isNaN(x), ny = Double.isNaN(y);
					if (nx || ny) return nx == ny ? 0 : nx ? 1 : -1; // unknown always at the bottom
					return dir == 1 ? Double.compare(y, x) : Double.compare(x, y);
				};
			}
			java.util.Arrays.sort(idx, cmp); // stable: ties keep the tab's own ranking
		}
		List<Tables.Row> rows = new ArrayList<>(n);
		order = new int[n];
		for (int i = 0; i < n; i++) {
			order[i] = idx[i];
			rows.add(t.rows().get(idx[i]));
		}
		table = new Tables.Table(t.headers(), rows, t.empty());
		clampScroll();
	}

	private static double sortValue(Tables.Row r, int cell) {
		return cell < r.cells().size() ? r.cells().get(cell).sort() : Double.NaN;
	}

	/** Click a header: sort by it (high to low; names A to Z), click again to reverse, a third time for the default. */
	private void cycleSort(int col) {
		int[] st = SORT.get(tab);
		int first = col == 0 ? -1 : 1;
		if (st == null || st[0] != col) SORT.put(tab, new int[]{col, first});
		else if (st[1] == first) st[1] = -first;
		else SORT.remove(tab);
		scroll = 0;
		applySort();
	}

	/** Which header the mouse is over: 0 = name, 1.. = columns, -1 = none. */
	private int headerAt(double mx, double my) {
		Tables.Table t = table;
		if (t == null || t.rows().isEmpty() || tab == Tab.SETTINGS || chartView() || tab.isMoney()) return -1;
		if (my < listTop - 14 || my >= listTop - 2 || mx < px || mx >= px + pw) return -1;
		int cols = columnsThatFit(t.headers().size() - 1);
		int x0 = px + 6 + pw - 12 - cols * COL_W;
		if (mx < x0) return 0;
		int c = (int) ((mx - x0) / COL_W);
		return c < cols ? c + 1 : -1;
	}

	private void exportCsv() {
		Path file = SbFlipperClient.configDir().resolve("profits.csv");
		try {
			SbFlipperClient.tracker.exportCsv(file);
			SbFlipperClient.toast("Exported", "config/sbflipper/profits.csv", false);
		} catch (Exception e) {
			SbFlipperClient.toast("Export failed", e.getMessage(), true);
		}
	}

	// ------------------------------------------------------------------ drawing

	/** Panel backgrounds go here so widgets (drawn after the background) stay on top. */
	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		super.extractBackground(g, mouseX, mouseY, a);
		Ui.card(g, ox, py, ow, ph, Ui.PANEL, Ui.PANEL_BORDER);
		int headerH = detailView() ? 76 : side ? 26 : 44;
		Ui.round(g, ox + 1, py + 1, ow - 2, headerH - 1, Ui.STRIP);
		if (side) {
			Ui.round(g, ox + 1, py + headerH, SIDE_W - 1, ph - headerH - 1, Ui.STRIP);
			g.fill(ox + 1, py + headerH, ox + ow - 1, py + headerH + 1, Ui.DIVIDER);
			g.fill(px, py + headerH, px + 1, py + ph - 1, Ui.DIVIDER);
		}
		Ui.round(g, px + 1, footerY - 4, pw - 2, py + ph - 1 - (footerY - 4), Ui.STRIP);
		g.fill(px + 1, footerY - 5, px + pw - 1, footerY - 4, Ui.DIVIDER);
		if (tab != Tab.SETTINGS && !chartView() && !tab.isMoney()) Ui.round(g, px + 4, listTop - 14, pw - 8, 12, Ui.STRIP);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		super.extractRenderState(g, mouseX, mouseY, a);
		g.text(font, "SkyBlock Flipper", ox + 8 + MENU_W + 4, py + 10, Ui.ACCENT, false);
		ProfitTracker.Summary sum = SbFlipperClient.tracker.summary(System.currentTimeMillis());
		int titleW = titleWidth();
		int used = 8 + titleW + (side ? -SIDE_W : 62 + 82 + 10);
		String money = "Session " + signed(sum.sessionProfit()) + "  \u00b7  " + signed(sum.perHour()) + "/hr";
		if (used + font.width(money) + 8 >= pw) money = signed(sum.sessionProfit());
		if (used + font.width(money) + 8 < pw) {
			g.text(font, money, px + pw - font.width(money) - 9, py + 10, sum.sessionProfit() >= 0 ? Ui.GREEN : Ui.RED, false);
		}
		if (side) drawSidebar(g, mouseX, mouseY);
		else if (!detailView()) drawTabs(g, mouseX, mouseY);

		String tip = null;
		if (detailView()) {
			guide.draw(g, mouseX, mouseY);
		} else if (tab == Tab.SETTINGS) {
			drawSettings(g, mouseX, mouseY);
		} else if (cardView()) {
			drawCards(g, mouseX, mouseY);
		} else {
			if (tab == Tab.AUCTIONS) drawHidden(g, mouseX, mouseY);
			if (tab == Tab.AI) drawAi(g, mouseX, mouseY);
			if (tab == Tab.PROFIT) drawProfitStats(g, sum, mouseX, mouseY);
			if (chartView()) drawChart(g, mouseX, mouseY);
			else drawTable(g, mouseX, mouseY);
		}
		for (Ui.Pill p : pills) {
			p.draw(g, font, mouseX, mouseY);
			if (p.hit(mouseX, mouseY) && p.tooltip != null) tip = p.tooltip;
		}
		if (!detailView()) {
			int left = px + 8;
			for (Ui.Pill p : pills) if (p.y == footerY && p.x < px + pw / 2 + 40) left = Math.max(left, p.x + p.w + 8);
			String status = SbFlipperClient.service.shortStatus();
			g.text(font, ellipsize(status, px + pw - 66 - left), left, footerY + 4, Ui.FAINT, false);
		}
		if (tip != null) g.setComponentTooltipForNextFrame(font, List.of(Component.literal(tip).withColor(Ui.MUTED)), mouseX, mouseY);
	}

	/** All tabs on the left, in groups, like SBO's settings window. */
	private void drawSidebar(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		tabHits.clear();
		int rows = Tab.values().length, top = py + 30;
		int rowH = Math.min(17, (py + ph - 4 - top - 2 * 13) / rows);
		int y = top;
		Section last = null;
		for (Tab t : Tab.values()) {
			if (t.section != null && t.section != last) {
				g.text(font, t.section == Section.FLIPPING ? "Flipping" : "Money making", ox + 7, y + 3, Ui.FAINT, false);
				y += 13;
				last = t.section;
			}
			boolean act = t == tab, hov = Ui.in(mouseX, mouseY, ox + 4, y, SIDE_W - 8, rowH);
			if (act) Ui.card(g, ox + 4, y, SIDE_W - 8, rowH, Ui.SELECTED, Ui.BANNER_BORDER);
			else if (hov) Ui.round(g, ox + 4, y, SIDE_W - 8, rowH, Ui.TINT);
			String label = font.width(t.label) <= SIDE_W - 20 ? t.label : t.shortLabel;
			g.text(font, label, ox + 10, y + (rowH - 8) / 2, act ? Ui.ACCENT : hov ? Ui.TEXT : Ui.SOFT, false);
			tabHits.add(new TabHit(t, ox + 4, y, SIDE_W - 8, rowH));
			y += rowH;
		}
	}

	/** Underlined text tabs for the current section. */
	private void drawTabs(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		Tab[] tabs = java.util.Arrays.stream(Tab.values()).filter(t -> t.shownIn(section)).toArray(Tab[]::new);
		int avail = pw - 16;
		int mode = 0; // 0 label, 1 short, 2 tiny
		while (mode < 2 && tabsWidth(tabs, mode) > avail) mode++;
		int gap = Math.max(10, (avail - tabsWidth(tabs, mode)) / Math.max(1, tabs.length - 1) / 2);
		gap = Math.min(gap, 18);
		int x = px + 10, y = py + 30;
		tabHits.clear();
		for (Tab t : tabs) {
			String label = mode == 0 ? t.label : mode == 1 ? t.shortLabel : t.tinyLabel;
			int w = font.width(label);
			boolean act = t == tab, hov = Ui.in(mouseX, mouseY, x - 3, y - 3, w + 6, 15);
			g.text(font, label, x, y, act || hov ? Ui.TEXT : Ui.MUTED, false);
			if (act) g.fill(x - 2, y + 11, x + w + 2, y + 13, Ui.ACCENT_DARK);
			tabHits.add(new TabHit(t, x - 3, y - 3, w + 6, 17));
			x += w + gap;
		}
		g.fill(px + 1, y + 13, px + pw - 1, y + 14, Ui.DIVIDER);
	}

	private int tabsWidth(Tab[] tabs, int mode) {
		int w = 0;
		for (Tab t : tabs) w += font.width(mode == 0 ? t.label : mode == 1 ? t.shortLabel : t.tinyLabel) + 10;
		return w;
	}

	// ------------------------------------------------------------------ money cards

	private int cardCols() {
		return pw >= 440 ? 3 : 2;
	}

	private int cardRowsVisible() {
		return Math.max(1, (listBottom - (content + 14) + CARD_GAP) / (CARD_H + CARD_GAP));
	}

	/** Card index under the mouse (index into table rows), or -1. */
	private int cardAt(double mx, double my) {
		Tables.Table t = table;
		if (t == null || !cardView()) return -1;
		int cols = cardCols();
		int cw = (pw - 16 - CARD_GAP * (cols - 1)) / cols;
		int top = content + 14;
		if (my < top || my >= listBottom || mx < px + 8 || mx >= px + pw - 8) return -1;
		int row = (int) ((my - top) / (CARD_H + CARD_GAP));
		int col = (int) ((mx - px - 8) / (cw + CARD_GAP));
		if (col >= cols || (my - top) % (CARD_H + CARD_GAP) >= CARD_H || (mx - px - 8) % (cw + CARD_GAP) >= cw) return -1;
		int idx = (scroll + row) * cols + col;
		return idx < t.rows().size() ? idx : -1;
	}

	private void drawCards(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		Tables.Table t = table;
		if (t == null || (loading && t.rows().isEmpty())) {
			centered(g, "Loading...", (listTop + listBottom) / 2, Ui.MUTED);
			return;
		}
		boolean ready = SbFlipperClient.service.pricesReady();
		String head = t.rows().size() + " methods  \u00b7  " + (moneySort < 4 ? "coins/hr at " + sortName() + " gear" : moneySort == 4 ? "what players make an hour" : "A to Z")
				+ (ready ? ", live prices" : ", waiting for prices...");
		g.text(font, ellipsize(head, pw - 20), px + 10, content + 1, Ui.MUTED, false);
		if (t.rows().isEmpty()) {
			centered(g, t.empty(), (listTop + listBottom) / 2, Ui.MUTED);
			return;
		}
		int cols = cardCols();
		int cw = (pw - 16 - CARD_GAP * (cols - 1)) / cols;
		int top = content + 14;
		int hovered = cardAt(mouseX, mouseY);
		int visRows = cardRowsVisible();
		String tier = moneySort < 4 ? MoneyMethods.TIERS[moneySort] : dev.sbflipper.core.TrackedMethods.AVERAGE;
		for (int r = 0; r < visRows; r++) {
			for (int c = 0; c < cols; c++) {
				int idx = (scroll + r) * cols + c;
				if (idx >= t.rows().size()) break;
				Tables.Row row = t.rows().get(idx);
				MoneyMethods.Result res = resultById(row.key());
				int x = px + 8 + c * (cw + CARD_GAP), y = top + r * (CARD_H + CARD_GAP);
				boolean hov = idx == hovered;
				Ui.card(g, x, y, cw, CARD_H, hov ? Ui.CARD_HOVER : Ui.CARD, hov ? Ui.BORDER_HOVER : Ui.CARD_BORDER);
				if (res == null) continue;
				String icon = icon(res);
				if (icon != null) g.item(Icons.of(icon), x + 6, y + 5);
				int tx = x + 26;
				g.text(font, ellipsize(res.name(), cw - 32), tx, y + 5, Ui.TEXT, false);
				String cat = res.category();
				g.text(font, cat, tx, y + 16, Tables.categoryColor(cat), false);
				int sx = tx + font.width(cat) + 5;
				String badge = res.kind() == MoneyMethods.Kind.TRACKED && res.tracked().few() ? "few data" : res.kind() == MoneyMethods.Kind.ESTIMATE && !tier.equals(dev.sbflipper.core.TrackedMethods.AVERAGE) ? "guide range" : res.note() != null && res.note().startsWith("Active now") ? "active now"
						: res.note() != null && res.note().startsWith("Only while") ? "not active" : null;
				if (badge != null) g.text(font, ellipsize(badge, x + cw - 6 - sx), sx, y + 16, badge.equals("not active") ? Ui.RED : badge.equals("active now") ? Ui.GREEN : Ui.FAINT, false);
				g.text(font, ellipsize(cardValue(res, tier, ready), cw - 32), tx, y + 27, cardColor(res, tier, ready), false);
			}
		}
		int total = (t.rows().size() + cols - 1) / cols;
		if (total > visRows) {
			int trackH = listBottom - top;
			int barH = Math.max(12, trackH * visRows / total);
			int barY = top + (trackH - barH) * scroll / Math.max(1, total - visRows);
			g.fill(px + pw - 5, top, px + pw - 3, listBottom, 0x30FFFFFF);
			g.fill(px + pw - 5, barY, px + pw - 3, barY + barH, 0xA0FFFFFF);
		}
		if (hovered >= 0) {
			List<Component> tip = new ArrayList<>();
			List<String> lines = t.rows().get(hovered).tooltip();
			for (int i = 0; i < lines.size(); i++) tip.add(Component.literal(lines.get(i)).withColor(tooltipColor(i, lines.get(i))));
			g.setComponentTooltipForNextFrame(font, tip, mouseX, mouseY);
		}
	}

	private MoneyMethods.Result resultById(String id) {
		if (id == null) return null;
		for (MoneyMethods.Result r : moneyResults) if (r.id().equals(id)) return r;
		return null;
	}

	/** Our own icon for a method, else its best drop. */
	static String icon(MoneyMethods.Result r) {
		String own = SbFlipperClient.service.money().iconFor(r.id());
		return own != null || r.tracked() == null ? own : r.tracked().icon();
	}

	/** The rate at this gear level, or the closest thing the method has. */
	private static MoneyMethods.TierResult shown(MoneyMethods.Result r, String tier) {
		MoneyMethods.TierResult t = r.tier(tier);
		return t != null ? t : r.main();
	}

	private static String cardValue(MoneyMethods.Result r, String tier, boolean ready) {
		if (r.kind() == MoneyMethods.Kind.SHARDS) {
			if (r.tiers().isEmpty()) return ready ? "No shard prices" : "...";
			MoneyMethods.TierResult top = r.tiers().get(0);
			double rate = SbFlipperClient.config.myShardsPerHour;
			return rate > 0 ? Fmt.coins(top.coinsPerHour() * rate) + "/hr (" + top.name() + ")" : "Top: " + top.name() + " " + Fmt.coins(top.coinsPerHour());
		}
		MoneyMethods.TierResult t = shown(r, tier);
		if (t == null) return "-";
		String label = t.name();
		if (t.estimate()) return label + "  ~" + Fmt.coins(t.coinsPerHour()) + "/hr";
		if (!ready) return label + "  ...";
		return label + "  " + Fmt.coins(t.coinsPerHour()) + "/hr";
	}

	private static int cardColor(MoneyMethods.Result r, String tier, boolean ready) {
		if (r.kind() == MoneyMethods.Kind.SHARDS) return Ui.GOLD;
		MoneyMethods.TierResult t = shown(r, tier);
		if (t == null || !ready && !t.estimate()) return Ui.FAINT;
		if (t.estimate()) return Ui.YELLOW;
		return t.coinsPerHour() < 0 ? Ui.RED : Ui.GOLD;
	}

	// ------------------------------------------------------------------ tables

	private void drawTable(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		Tables.Table t = table;
		if (t == null || (loading && t.rows().isEmpty())) {
			centered(g, "Loading...", (listTop + listBottom) / 2, Ui.MUTED);
			return;
		}
		List<String> headers = t.headers();
		int cols = columnsThatFit(headers.size() - 1);
		int nameW = pw - 12 - cols * COL_W;

		int headerY = listTop - 11;
		int[] st = SORT.get(tab);
		int hoverHead = headerAt(mouseX, mouseY);
		String nameHead = headers.get(0) + "  (" + t.rows().size() + ")";
		if (st != null && st[0] == 0) nameHead += st[1] == 1 ? "  \u25BC" : "  \u25B2";
		g.text(font, ellipsize(nameHead, nameW), px + 8, headerY, st != null && st[0] == 0 ? Ui.ACCENT : hoverHead == 0 ? Ui.TEXT : Ui.MUTED, false);
		for (int c = 0; c < cols; c++) {
			int right = px + 6 + nameW + (c + 1) * COL_W;
			boolean active = st != null && st[0] == c + 1;
			String arrow = active ? (st[1] == 1 ? "\u25BC" : "\u25B2") : "";
			int arrowW = active ? font.width(arrow) + 2 : 0;
			String h = ellipsize(headers.get(c + 1), COL_W - 6 - arrowW);
			int color = active ? Ui.ACCENT : hoverHead == c + 1 ? Ui.TEXT : Ui.MUTED;
			if (active) g.text(font, arrow, right - 4 - font.width(arrow), headerY, Ui.ACCENT, false);
			g.text(font, h, right - 4 - arrowW - font.width(h), headerY, color, false);
		}
		if (hoverHead >= 0 && hoveredRow(mouseX, mouseY) < 0) {
			String label = hoverHead == 0 ? "name" : headers.get(hoverHead);
			boolean isActive = st != null && st[0] == hoverHead;
			int first = hoverHead == 0 ? -1 : 1;
			String next = !isActive ? (first == 1 ? "high to low" : "A to Z")
					: st[1] == first ? (first == 1 ? "low to high" : "Z to A") : "default order";
			g.setComponentTooltipForNextFrame(font, List.of(Component.literal("Sort by " + label).withColor(Tables.GOLD),
					Component.literal("Click: " + next).withColor(Tables.YELLOW)), mouseX, mouseY);
		}

		if (t.rows().isEmpty()) {
			centered(g, t.empty(), (listTop + listBottom) / 2, Ui.MUTED);
			return;
		}

		int hovered = hoveredRow(mouseX, mouseY);
		int first = scroll;
		int last = Math.min(t.rows().size(), first + visibleRows());
		g.enableScissor(px, listTop, px + pw, listBottom);
		for (int i = first; i < last; i++) {
			Tables.Row r = t.rows().get(i);
			int y = listTop + (i - first) * ROW_H;
			if (i == hovered) Ui.round(g, px + 4, y, pw - 8, ROW_H, Ui.SELECTED);
			else if (i % 2 == 1) g.fill(px + 4, y, px + pw - 4, y + ROW_H, 0x0CFFFFFF);
			int textY = y + 2;
			g.text(font, (i + 1) + ".", px + 8, textY, Ui.FAINT, false);
			int nameX = px + 8 + 18;
			int tagW = r.tag() == null ? 0 : font.width(r.tag()) + 6;
			String name = ellipsize(r.name(), nameW - 20 - tagW - 4);
			boolean dim = r.command() == null && tab.isFlips();
			g.text(font, name, nameX, textY, dim ? Ui.MUTED : Ui.TEXT, false);
			if (r.tag() != null) g.text(font, r.tag(), nameX + font.width(name) + 4, textY, r.tagColor(), false);
			for (int c = 0; c < cols && c < r.cells().size(); c++) {
				Tables.Cell cell = r.cells().get(c);
				int right = px + 6 + nameW + (c + 1) * COL_W;
				String txt = ellipsize(cell.text(), COL_W - 6);
				g.text(font, txt, right - font.width(txt) - 4, textY, cell.color(), false);
			}
		}
		g.disableScissor();

		int total = t.rows().size();
		int vis = visibleRows();
		if (total > vis) { // scrollbar
			int trackH = listBottom - listTop;
			int barH = Math.max(12, trackH * vis / total);
			int barY = listTop + (trackH - barH) * scroll / Math.max(1, total - vis);
			g.fill(px + pw - 4, listTop, px + pw - 2, listBottom, 0x30FFFFFF);
			g.fill(px + pw - 4, barY, px + pw - 2, barY + barH, 0xA0FFFFFF);
		}

		if (hovered >= 0) {
			List<Component> tip = new ArrayList<>();
			List<String> lines = t.rows().get(hovered).tooltip();
			for (int i = 0; i < lines.size(); i++) tip.add(Component.literal(lines.get(i)).withColor(tooltipColor(i, lines.get(i))));
			g.setComponentTooltipForNextFrame(font, tip, mouseX, mouseY);
		}
	}

	/** Daily profit bars for the last 14 days. */
	private void drawChart(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		List<Map.Entry<String, Double>> days = SbFlipperClient.tracker.daily(14, System.currentTimeMillis());
		int top = listTop - 10, bottom = listBottom - 12, left = px + 40, right = px + pw - 8;
		double max = 1, min = 0;
		for (var d : days) {
			max = Math.max(max, d.getValue());
			min = Math.min(min, d.getValue());
		}
		double range = max - min;
		int zeroY = bottom - (int) Math.round((0 - min) / range * (bottom - top));
		g.text(font, signed(max), px + 4, top, Tables.DIM, false);
		if (min < 0) g.text(font, signed(min), px + 4, bottom - 8, Tables.DIM, false);
		g.fill(left, zeroY, right, zeroY + 1, 0x60FFFFFF);
		int slot = (right - left) / days.size();
		int barW = Math.max(3, slot - 4);
		int hovered = -1;
		for (int i = 0; i < days.size(); i++) {
			double v = days.get(i).getValue();
			int x = left + i * slot + (slot - barW) / 2;
			int y = bottom - (int) Math.round((v - min) / range * (bottom - top));
			int y1 = Math.min(y, zeroY), y2 = Math.max(y, zeroY);
			if (y2 - y1 < 1 && v != 0) y2 = y1 + 1;
			g.fill(x, y1, x + barW, y2, v >= 0 ? 0xFF3FBF5F : 0xFFBF3F3F);
			if (i % 2 == 1 || days.size() <= 7) {
				String label = days.get(i).getKey().substring(5);
				g.text(font, label, x + barW / 2 - font.width(label) / 2, bottom + 3, Tables.DIM, false);
			}
			if (mouseX >= left + i * slot && mouseX < left + (i + 1) * slot && mouseY >= top && mouseY <= bottom + 12) hovered = i;
		}
		g.text(font, "Profit per day, last 14 days", left, top - 12 > content + STATS_H ? top - 12 : top, Tables.GRAY, false);
		if (hovered >= 0) {
			var d = days.get(hovered);
			g.setComponentTooltipForNextFrame(font, List.of(Component.literal(d.getKey()).withColor(Tables.GOLD),
					Component.literal(signed(d.getValue())).withColor(d.getValue() >= 0 ? Tables.GREEN : Tables.RED)), mouseX, mouseY);
		}
	}

	private static String signed(double v) {
		return (v >= 0 ? "+" : "-") + Fmt.coins(Math.abs(v));
	}

	private void drawProfitStats(GuiGraphicsExtractor g, ProfitTracker.Summary s, int mouseX, int mouseY) {
		int top = content;
		int boxW = (pw - 16) / 4;
		String[][] cells = {
				{"Session", signed(s.sessionProfit())},
				{"Money/hr", signed(s.perHour())},
				{"Played", Fmt.duration(s.sessionActiveMs() / 1000)},
				{"Flips", String.valueOf(s.sessionFlips())},
				{"Today", signed(s.today())},
				{"All time", signed(s.allTime()) + " (" + s.allTimeFlips() + ")"},
				{"Flipper picks", signed(s.sessionViaFlipper())},
				{"Holding", s.openLots() + " \u00b7 " + Fmt.coins(s.openCost())},
		};
		for (int i = 0; i < cells.length; i++) {
			int x = px + 8 + (i % 4) * boxW;
			int y = top + (i / 4) * (STATS_H / 2);
			Ui.card(g, x + 1, y + 1, boxW - 3, STATS_H / 2 - 2);
			g.text(font, ellipsize(cells[i][0], boxW - 8), x + 4, y + 3, Tables.DIM, false);
			String v = cells[i][1];
			int color = v.startsWith("+") ? Tables.GREEN : v.startsWith("-") ? Tables.RED : Tables.WHITE;
			g.text(font, ellipsize(v, boxW - 8), x + 4, y + 12, color, false);
		}
		if (mouseX >= px && mouseX < px + pw && mouseY >= top && mouseY < top + STATS_H) {
			List<Component> tip = new ArrayList<>();
			tip.add(Component.literal("How profit is counted").withColor(Tables.GOLD));
			tip.add(Component.literal("Read from Hypixel's buy, sell and claim messages in chat.").withColor(Tables.GRAY));
			tip.add(Component.literal("Profit = what you sold for - what you paid - est. AH listing fee.").withColor(Tables.GRAY));
			tip.add(Component.literal("Money/hr uses time spent on Hypixel this session.").withColor(Tables.GRAY));
			tip.add(Component.literal("Flipper picks = buys from a pop-up or a clicked row.").withColor(Tables.PURPLE));
			if (s.untrackedSales() > 0) {
				tip.add(Component.literal("Untracked sales: " + Fmt.coins(s.untrackedSales()) + " (bought before tracking, not counted)").withColor(Tables.YELLOW));
			}
			g.setComponentTooltipForNextFrame(font, tip, mouseX, mouseY);
		}
	}

	private static int tooltipColor(int index, String line) {
		if (index == 0) return Tables.GOLD;
		if (line.startsWith("Profit") || line.startsWith("You'd get")) return Tables.GREEN;
		if (line.startsWith("Price spike") || line.startsWith("Someone")) return Tables.RED;
		if (line.startsWith("Click") || line.startsWith("Check") || line.startsWith("Right-click")) return Tables.YELLOW;
		if (line.startsWith("Mostly") || line.startsWith("NPCs") || line.startsWith("Filled")) return Tables.YELLOW;
		if (line.startsWith("Picked")) return Tables.PURPLE;
		if (line.startsWith("  ")) return Tables.AQUA;
		return Tables.GRAY;
	}

	private int columnsThatFit(int wanted) {
		int cols = wanted;
		while (cols > 1 && pw - 12 - cols * COL_W < 110) cols--;
		return cols;
	}

	private int hoveredRow(int mouseX, int mouseY) {
		Tables.Table t = table;
		if (t == null || tab == Tab.SETTINGS || chartView() || tab.isMoney()) return -1;
		if (mouseX < px || mouseX >= px + pw || mouseY < listTop || mouseY >= listBottom) return -1;
		int idx = scroll + (mouseY - listTop) / ROW_H;
		return idx < t.rows().size() ? idx : -1;
	}

	private void centered(GuiGraphicsExtractor g, String text, int y, int color) {
		String s = ellipsize(text, pw - 20);
		g.text(font, s, px + (pw - font.width(s)) / 2, y - 4, color, false);
	}

	private String ellipsize(String s, int maxW) {
		return ellipsizeStatic(font, s, maxW);
	}

	static String ellipsizeStatic(Font font, String s, int maxW) {
		if (s == null || maxW <= 0) return "";
		if (font.width(s) <= maxW) return s;
		String dots = "...";
		int end = s.length();
		while (end > 0 && font.width(s.substring(0, end) + dots) > maxW) end--;
		return s.substring(0, end) + dots;
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
		if (click.button() == 0) {
			for (Ui.Pill p : new ArrayList<>(pills)) {
				if (p.hit(click.x(), click.y())) {
					p.action.run();
					if (tab == Tab.SETTINGS) SbFlipperClient.saveConfig();
					return true;
				}
			}
			if (!detailView()) {
				for (TabHit h : tabHits) {
					if (Ui.in(click.x(), click.y(), h.x(), h.y(), h.w(), h.h())) {
						if (h.tab() != tab) switchTo(h.tab());
						return true;
					}
				}
			}
		}
		if (click.button() == 1) {
			for (Ui.Pill p : new ArrayList<>(pills)) {
				if (p.back != null && p.hit(click.x(), click.y())) {
					p.back.run();
					return true;
				}
			}
		}
		if (super.mouseClicked(click, doubled)) return true;
		if (detailView()) {
			if (click.button() == 0 && guide.click(click.x(), click.y())) return true;
			return false;
		}
		if (cardView()) {
			int idx = cardAt(click.x(), click.y());
			if (idx >= 0 && click.button() == 0 && table.rows().get(idx).key() != null) {
				openGuide(table.rows().get(idx).key());
				Compat.openScreen(minecraft, new FlipperScreen(tab));
				return true;
			}
			return false;
		}
		int head = headerAt(click.x(), click.y());
		if (head >= 0 && click.button() == 0) {
			cycleSort(head);
			return true;
		}
		int idx = hoveredRow((int) click.x(), (int) click.y());
		if (idx < 0) return false;
		Tables.Row r = table.rows().get(idx);
		FlipperService svc = SbFlipperClient.service;
		if (click.button() == 1) return rightClick(r, idx, svc);
		if (tab == Tab.AI && click.button() == 0 && r.key() != null) {
			openGuide(r.key());
			Compat.openScreen(minecraft, new FlipperScreen(Tab.MONEY_ALL));
			return true;
		}
		if (click.button() != 0 || r.command() == null) return false;
		if (r.command().startsWith("viewauction") || r.command().startsWith("bz ") || r.command().startsWith("ahs ")) {
			SbFlipperClient.tracker.noteIntent(r.name(), r.intentPrice(), System.currentTimeMillis());
		}
		onClose();
		if (minecraft.player != null) minecraft.player.connection.sendCommand(r.command());
		return true;
	}

	/** Right-click: hide (flip tabs), watch (search), stop watching / tracking / remove (others). */
	private boolean rightClick(Tables.Row r, int idx, FlipperService svc) {
		switch (tab) {
			case PROFIT -> {
				if (r.key() == null) return false;
				SbFlipperClient.tracker.dropLots(r.key());
			}
			case ORDERS -> {
				int orig = idx < order.length ? order[idx] : idx; // rows may be sorted
				if (orig < orderSnapshot.size()) svc.orders().removeOrder(orderSnapshot.get(orig));
			}
			case SEARCH -> {
				if ("watch".equals(r.key())) {
					svc.removeWatch(r.name());
				} else if (r.key() != null && r.key().contains("|")) {
					if (svc.removeWatch(r.name())) {
						SbFlipperClient.toast("Stopped watching", r.name(), false);
					} else {
						String[] parts = r.key().split("\\|");
						double target = Math.max(1, Math.round(r.intentPrice() * 0.95));
						svc.addWatch(r.name(), parts[0], Boolean.parseBoolean(parts[1]), target);
						SbFlipperClient.toast("Watching " + r.name(), "alert at " + Fmt.coins(target) + " or less", false);
					}
				}
			}
			default -> {
				if (!tab.isFlips()) return false;
				String name = r.name();
				int paren = name.indexOf(" (");
				if (paren > 0 && tab == Tab.NPC) name = name.substring(0, paren);
				String key = name.replaceAll("^\\d+x ", "").toLowerCase(Locale.ROOT);
				if (!SbFlipperClient.config.hidden.contains(key)) SbFlipperClient.config.hidden.add(key);
				SbFlipperClient.saveConfig();
				SbFlipperClient.toast("Hidden: " + name, "Undo in Settings (Hidden items) or /flips unhide", false);
			}
		}
		requestData();
		return true;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		if (detailView() && guide != null && guide.scroll(verticalAmount)) return true;
		if (tab == Tab.SETTINGS || chartView() || detailView()) return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
		scroll -= (int) Math.signum(verticalAmount) * (cardView() ? 1 : 3);
		clampScroll();
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent input) {
		boolean typing = (search != null && search.isFocused()) || (guide != null && guide.typing());
		if (!typing && SbFlipperClient.openKey != null && SbFlipperClient.openKey.matches(input)) {
			onClose();
			return true;
		}
		return super.keyPressed(input);
	}

	// ------------------------------------------------------------------ settings tab

	/** One setting. Numbers have prev/next presets; toggles and actions have a single button. */
	private record Spec(String label, String help, Supplier<String> value, Runnable next, Runnable prev) {}

	private record SettingRow(String label, String help, int x, int y, int w) {}

	private List<Spec> specs() {
		FlipConfig c = SbFlipperClient.config;
		List<Spec> l = new ArrayList<>();
		l.add(number("Budget per flip", "Most coins you'll tie up in one flip", new double[]{1e6, 5e6, 10e6, 25e6, 50e6, 100e6, 250e6, 500e6, 1e9, 5e9}, () -> c.budget, v -> c.budget = v, Fmt::coins));
		l.add(number("Min profit", "Per forge item and per craft batch. The Auctions tab has its own", new double[]{10e3, 50e3, 100e3, 250e3, 500e3, 1e6, 5e6, 10e6}, () -> c.minProfit, v -> c.minProfit = v, Fmt::coins));
		l.add(number("Min AH profit", "Skip AH flips below this % of the price", new double[]{3, 5, 8, 10, 15, 20, 30, 50}, () -> c.minAhProfitPercent, v -> c.minAhProfitPercent = v, v -> Fmt.coins(v) + "%"));
		l.add(number("Upgrade value", "How much of each upgrade's resale value to count. Lower = more cautious", new double[]{0.5, 0.6, 0.7, 0.8, 0.9, 1.0, 1.1}, () -> c.upgradeValueFactor, v -> c.upgradeValueFactor = v, v -> Math.round(v * 100) + "%"));
		l.add(toggle("Proven prices only", "AH values need 3+ real sales, or 3 other listings priced close together. Off = trust the next listing", () -> c.requireEvidence ? "On" : "Off", () -> c.requireEvidence = !c.requireEvidence));
		l.add(number("Upgrade cap", "Upgrades can add at most this much on top of the item's cheapest listing", new double[]{0, 0.25, 0.5, 1, 2}, () -> c.upgradeCap, v -> c.upgradeCap = v, v -> v == 0 ? "Off (clean only)" : "+" + Math.round(v * 100) + "%"));
		l.add(number("Min BZ volume", "Bazaar items traded per week, on both sides", new double[]{1e3, 5e3, 10e3, 20e3, 50e3, 100e3, 500e3}, () -> c.minWeeklyVolume, v -> c.minWeeklyVolume = v, Fmt::coins));
		l.add(number("Min AH sales", "Skip AH items that sell less often than this (needs a few hours of data)", new double[]{0, 1, 2, 5, 10, 25, 50}, () -> c.minSalesPerDay, v -> c.minSalesPerDay = v, v -> v == 0 ? "Off" : Math.round(v) + "/day"));
		l.add(number("Spike limit", "Flag a flip when its price is this far above the 7-day average", new double[]{20, 30, 40, 60, 100, 200}, () -> c.spikePercent, v -> c.spikePercent = v, v -> "+" + Math.round(v) + "%"));
		l.add(number("Bazaar tax", "1.25% normally, 1.125% with the free Bazaar Flipper upgrade", new double[]{1.0, 1.125, 1.25}, () -> c.bazaarTaxPercent, v -> c.bazaarTaxPercent = v, v -> v + "%"));
		l.add(toggle("Craft pricing", "Orders: buy orders and sell offers (cheaper, slower). Insta: instant buy/sell", () -> c.orderMode() ? "Orders" : "Insta", () -> c.priceMode = c.orderMode() ? "insta" : "order"));
		l.add(toggle("AH sort", "Profit, or profit weighted by how fast the item sells", () -> c.sortBySpeed() ? "Profit x speed" : "Profit", () -> c.ahSort = c.sortBySpeed() ? "profit" : "speed"));
		l.add(toggle("Hide price spikes", "Hide flips that rely on a price far above its 7-day average (else tag them SPIKE)", () -> c.hideSpikes ? "On" : "Off", () -> c.hideSpikes = !c.hideSpikes));
		l.add(toggle("Budget from purse", "Cap the budget at the coins in your purse (read from the sidebar)", () -> c.budgetFromPurse ? (c.purse > 0 ? "On (" + Fmt.coins(c.purse) + ")" : "On") : "Off", () -> c.budgetFromPurse = !c.budgetFromPurse));
		l.add(toggle("Hide pets", "Leave pets out of all flip lists", () -> c.hidePets ? "On" : "Off", () -> c.hidePets = !c.hidePets));
		l.add(toggle("Hide cosmetics", "Leave skins, dyes and runes out", () -> c.hideCosmetics ? "On" : "Off", () -> c.hideCosmetics = !c.hideCosmetics));
		l.add(toggle("Hide books", "Leave enchanted books out", () -> c.hideBooks ? "On" : "Off", () -> c.hideBooks = !c.hideBooks));
		l.add(toggle("Hidden items", "Items you right-clicked to hide. Click to show them all again", () -> c.hidden.isEmpty() ? "None" : "Clear (" + c.hidden.size() + ")", c.hidden::clear));
		l.add(toggle("Alerts where", "Snipes, the HUD and pop-ups only in the Hub, your Island and the Garden, or everywhere", () -> c.alertsOnlySafeAreas ? "Hub/Island/Garden" : "Everywhere", () -> c.alertsOnlySafeAreas = !c.alertsOnlySafeAreas));
		l.add(toggle("Snipe alerts", "Master switch for everything below about snipes (new AH listings that are flips)", () -> c.ahAlerts ? "On" : "Off", () -> c.ahAlerts = !c.ahAlerts));
		l.add(number("Min snipe profit", "Only alert for snipes that make at least this, after AH fees", new double[]{10e3, 25e3, 50e3, 100e3, 250e3, 500e3, 1e6, 2.5e6, 5e6, 10e6, 25e6}, () -> c.snipeMinProfit, v -> c.snipeMinProfit = v, Fmt::coins));
		l.add(toggle("Snipe title", "Big title in the middle of the screen. Text: /flips set snipetitle", () -> c.snipeTitle ? "On" : "Off", () -> c.snipeTitle = !c.snipeTitle));
		l.add(toggle("Title size", "How big the snipe title is", () -> c.snipeTitleScale <= 1.5 ? "Small" : c.snipeTitleScale >= 3 ? "Large" : "Medium",
				() -> c.snipeTitleScale = c.snipeTitleScale <= 1.5 ? 2.0 : c.snipeTitleScale < 3 ? 3.0 : 1.5));
		l.add(toggle("Snipe sound", "Click to change (plays a preview)", () -> AlertSound.label(c.snipeSound), () -> {
			c.snipeSound = AlertSound.next(c.snipeSound);
			AlertSound.preview(minecraft, c.snipeSound);
		}));
		l.add(number("Sound volume", "Volume of the snipe sound", new double[]{0.25, 0.5, 0.75, 1.0}, () -> c.snipeVolume, v -> c.snipeVolume = v, v -> Math.round(v * 100) + "%"));
		l.add(number("Sound repeats", "How many times the snipe sound plays", new double[]{1, 2, 3, 4, 5}, () -> (double) c.snipeRepeats, v -> c.snipeRepeats = (int) v, v -> (int) Math.round(v) + "x"));
		l.add(toggle("Snipe pop-up", "Small pop-up in the corner for each snipe", () -> c.snipeToast ? "On" : "Off", () -> c.snipeToast = !c.snipeToast));
		l.add(toggle("Test snipe alert", "Shows a made-up snipe with your title, sound and pop-up settings", () -> "Test", SbFlipperClient::testSnipe));
		l.add(toggle("Outbid pop-ups", "Pop-up when someone outbids or undercuts your bazaar order", () -> c.orderAlerts ? "On" : "Off", () -> c.orderAlerts = !c.orderAlerts));
		l.add(toggle("Watch pop-ups", "Pop-up when a watched item hits its target price", () -> c.watchAlerts ? "On" : "Off", () -> c.watchAlerts = !c.watchAlerts));
		l.add(toggle("Flip-done pop-ups", "Pop-up with the profit when you sell something you bought", () -> c.profitToasts ? "On" : "Off", () -> c.profitToasts = !c.profitToasts));
		l.add(toggle("Other alert sounds", "Sounds for outbid and watch alerts", () -> c.alertSounds ? "On" : "Off", () -> c.alertSounds = !c.alertSounds));
		l.add(toggle("Status pop-ups", "Pop-ups like \"Auction index ready\" or a failed price fetch", () -> c.noticeToasts ? "On" : "Off", () -> c.noticeToasts = !c.noticeToasts));
		l.add(toggle("Alerts in chat", "Also post alerts and notices in chat", () -> c.chatAlerts ? "On" : "Off", () -> c.chatAlerts = !c.chatAlerts));
		l.add(toggle("Start on", "What the key and /flips open: the menu, or the tab you used last", () -> c.openMenu ? "Menu" : "Last tab", () -> c.openMenu = !c.openMenu));
		l.add(toggle("HUD", "Small corner display: session profit, money/hr, last alert, outbid orders", () -> c.hudEnabled ? "On" : "Off", () -> c.hudEnabled = !c.hudEnabled));
		l.add(toggle("HUD corner", "Where the HUD sits", () -> CORNERS[Math.floorMod(c.hudCorner, 4)], () -> c.hudCorner = (c.hudCorner + 1) % 4));
		l.add(toggle("SkyCofl", "Check AH and craft prices with sky.coflnet.com and show its money methods. Sends the item data of public auctions, nothing about you", () -> c.useCofl ? "On" : "Off", () -> c.useCofl = !c.useCofl));
		l.add(toggle("Polling", "Fetch prices in the background", () -> c.enabled ? "On" : "Off", () -> c.enabled = !c.enabled));
		l.add(toggle("Only on Hypixel", "Pause everywhere except Hypixel", () -> c.onlyOnHypixel ? "On" : "Off", () -> c.onlyOnHypixel = !c.onlyOnHypixel));
		return l;
	}

	private static Spec number(String label, String help, double[] steps, Supplier<Double> get, DoubleConsumer set, DoubleFunction<String> fmt) {
		return new Spec(label, help, () -> fmt.apply(get.get()), () -> set.accept(step(steps, get.get(), 1)), () -> set.accept(step(steps, get.get(), -1)));
	}

	private static Spec toggle(String label, String help, Supplier<String> value, Runnable flip) {
		return new Spec(label, help, value, flip, null);
	}

	private void buildSettings() {
		settingRows.clear();
		List<Spec> all = specs();
		boolean twoCols = pw >= 400;
		int colW = twoCols ? (pw - 30) / 2 : pw - 20;
		int top = content + 2;
		int rowH = 20;
		int perCol = Math.max(1, (footerY - 8 - top) / rowH);
		int perPage = twoCols ? perCol * 2 : perCol;
		int pages = (all.size() + perPage - 1) / perPage;
		settingsPage = Math.floorMod(settingsPage, Math.max(1, pages));
		int from = settingsPage * perPage, to = Math.min(all.size(), from + perPage);
		settingsBottom = top;
		for (int i = from; i < to; i++) {
			int k = i - from;
			int col = twoCols ? k / perCol : 0;
			int x = col == 0 ? px + 10 : px + 20 + colW;
			int y = top + (k % perCol) * rowH;
			addSetting(all.get(i), x, y, colW);
			settingsBottom = Math.max(settingsBottom, y + rowH);
		}
		if (pages > 1) {
			footerPill("Page " + (settingsPage + 1) + "/" + pages, px + 8, () -> {
				settingsPage = (settingsPage + 1) % pages;
				Compat.openScreen(minecraft, new FlipperScreen(Tab.SETTINGS));
			}, "More settings");
		}
	}

	private void addSetting(Spec s, int x, int y, int colW) {
		int right = x + colW;
		if (s.prev() != null) {
			pill(() -> "<", right - 100, y + 1, 16, s.prev(), null, false);
			pill(s.value(), right - 82, y + 1, 64, s.next(), s.help(), false);
			pill(() -> ">", right - 16, y + 1, 16, s.next(), null, false);
		} else {
			String v = s.value().get();
			pill(s.value(), right - 100, y + 1, 100, s.next(), s.help(), false).toggle = v.startsWith("On") || v.startsWith("Off");
		}
		settingRows.add(new SettingRow(s.label(), s.help(), x, y, colW));
	}

	/** Next/previous preset from the current value (works even if the value isn't a preset). */
	static double step(double[] steps, double current, int dir) {
		if (dir > 0) {
			for (double s : steps) if (s > current + 1e-9) return s;
			return steps[steps.length - 1];
		}
		for (int i = steps.length - 1; i >= 0; i--) if (steps[i] < current - 1e-9) return steps[i];
		return steps[0];
	}

	private void drawSettings(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		for (SettingRow r : settingRows) {
			if (Ui.in(mouseX, mouseY, r.x(), r.y(), r.w(), 18)) Ui.round(g, r.x() - 4, r.y(), r.w() + 8, 18, Ui.CARD_HOVER);
			g.text(font, ellipsize(r.label(), r.w() - 106), r.x() + 2, r.y() + 5, Ui.TEXT, false);
			if (Ui.in(mouseX, mouseY, r.x(), r.y(), r.w() - 102, 18)) {
				g.setComponentTooltipForNextFrame(font, List.of(Component.literal(r.label()).withColor(Ui.ACCENT),
						Component.literal(r.help()).withColor(Ui.MUTED)), mouseX, mouseY);
			}
		}
		String keys = "Keys: open " + SbFlipperClient.keyName(SbFlipperClient.openKey) + ", last alert " + SbFlipperClient.keyName(SbFlipperClient.snipeKey)
				+ " (change in Options > Controls)";
		int keysY = settingsBottom + 2;
		if (keysY + 9 <= footerY - 8) g.text(font, ellipsize(keys, pw - 20), px + 10, keysY, Ui.FAINT, false);
	}
}
