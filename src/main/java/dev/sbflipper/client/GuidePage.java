package dev.sbflipper.client;

import dev.sbflipper.core.FlipConfig;
import dev.sbflipper.core.FlipperService;
import dev.sbflipper.core.Fmt;
import dev.sbflipper.core.Kit;
import dev.sbflipper.core.MoneyMethods;
import dev.sbflipper.core.ProfileRate;
import dev.sbflipper.core.SkyCrypt;
import dev.sbflipper.core.TrackedMethods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;

/**
 * A money method's page: Loadout (gear slots with icons, the selected item, steps and a checklist),
 * Extras (accessory power, attributes, bait, consumables per step), Rates (coins/hr per gear level, drops,
 * your own stats), My rate (what you make with your gear, and what to buy next) and Sources.
 */
final class GuidePage {
	static final String[] VIEWS = {"Loadout", "Rates", "Sources", "Extras", "My rate"};
	private static final int[] VIEW_ORDER = {0, 3, 1, 4, 2}; // left to right on the page
	private static final String[] ARMOR = {"helmet", "chestplate", "leggings", "boots"};
	private static final String[] EQUIP = {"necklace", "cloak", "belt", "gloves"};
	private static final String[] PETS = {"pet", "pet2"};
	private static final String[] HOTBAR = {"hotbar1", "hotbar2", "hotbar3", "hotbar4"};
	private int SLOT = 18;

	static int view = 0;
	static int stepIndex = -1;
	static String selectedSlot;
	static String rateTier = "Late";

	private final Minecraft mc;
	private final Font font;
	private final int px, py, pw, ph;
	private final String methodId;
	private final Consumer<Ui.Pill> addPill;
	/** Asks the screen for new data (after gear levels were loaded). */
	private final Runnable refresh;
	private boolean setupsAsked;
	private EditBox keyBox;
	private ProfileRate.Rate rate;
	private long rateAt;
	private int rateGear;
	private final List<Clickable> clicks = new ArrayList<>();
	private MoneyMethods.Pricer pricer;
	private long pricerAt;
	EditBox boxA, boxB, boxC;
	private volatile MoneyMethods.TierResult custom;
	private List<Component> tip;
	private int textScroll, textMax;

	private record Clickable(int x, int y, int w, int h, Runnable action) {}

	GuidePage(Minecraft mc, Font font, int px, int py, int pw, int ph, String methodId, Consumer<Ui.Pill> addPill, Runnable refresh) {
		this.mc = mc;
		this.font = font;
		this.px = px;
		this.py = py;
		this.pw = pw;
		this.ph = ph;
		this.methodId = methodId;
		this.addPill = addPill;
		this.refresh = refresh;
	}

	private MoneyMethods.Result result() {
		for (MoneyMethods.Result r : FlipperScreen.moneyResults()) if (r.id().equals(methodId)) return r;
		return null;
	}

	private MoneyMethods.Pricer pricer() {
		long now = System.currentTimeMillis();
		if (pricer == null || now - pricerAt > 15_000) {
			pricer = SbFlipperClient.service.moneyPricer();
			pricerAt = now;
		}
		return pricer;
	}

	int bodyTop() {
		return py + 81;
	}

	int bodyBottom() {
		return py + ph - 30;
	}

	// ------------------------------------------------------------------ widgets

	/** Adds the page's text boxes (Rates tab). Returns them so the screen can register them. */
	List<EditBox> buildBoxes() {
		List<EditBox> out = new ArrayList<>();
		MoneyMethods.Result r = result();
		if (view == 4) {
			recompute();
			if (wantsKey()) {
				keyBox = new EditBox(font, px + 12, bodyBottom() - 17, pw - 24 - 118, 14, Component.literal("SkyCrypt key"));
				keyBox.setMaxLength(1024);
				keyBox.setHint(Component.literal("Paste your SkyCrypt key"));
				out.add(keyBox);
			}
			return out;
		}
		if (r == null || view != 1 || r.kind() == MoneyMethods.Kind.ESTIMATE || r.kind() == MoneyMethods.Kind.TRACKED) return out;
		FlipConfig c = SbFlipperClient.config;
		int y = bodyBottom() - 16;
		int x = px + 10 + font.width("Your stats:") + 8;
		switch (r.kind()) {
			case FARMING -> boxA = box(out, x + font.width("Fortune") + 4, y, 56, "e.g. 1500", c.myFarmingFortune, v -> c.myFarmingFortune = v);
			case GEMSTONE -> {
				int bx = x;
				boxA = box(out, bx, y, 52, "speed", c.myMiningSpeed, v -> c.myMiningSpeed = v);
				boxB = box(out, bx + 56, y, 52, "fortune", c.myMiningFortune, v -> c.myMiningFortune = v);
				boxC = box(out, bx + 112, y, 46, "pristine", c.myPristine, v -> c.myPristine = v);
			}
			case LOOT -> {
				double pace = c.myPace == null ? 0 : c.myPace.getOrDefault(methodId, 0.0);
				boxA = box(out, x, y, 60, r.paceUnit() + "/hr", pace, v -> {
					if (c.myPace == null) c.myPace = new java.util.HashMap<>();
					c.myPace.put(methodId, v);
				});
				boxB = box(out, x + 64, y, 56, "magic find", c.myMagicFind, v -> c.myMagicFind = v);
			}
			case SHARDS -> boxA = box(out, x, y, 70, "shards/hr", c.myShardsPerHour, v -> c.myShardsPerHour = v);
			default -> { }
		}
		recompute();
		return out;
	}

	private EditBox box(List<EditBox> out, int x, int y, int w, String hint, double value, DoubleConsumer set) {
		EditBox b = new EditBox(font, x, y, w, 14, Component.literal(hint));
		b.setMaxLength(9);
		b.setHint(Component.literal(hint));
		if (value > 0) b.setValue(value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value));
		b.setResponder(text -> {
			double v;
			try {
				v = text.isBlank() ? 0 : Double.parseDouble(text.replace(",", "").trim());
			} catch (NumberFormatException e) {
				return;
			}
			set.accept(Math.max(0, v));
			SbFlipperClient.saveConfig();
			recompute();
		});
		out.add(b);
		return b;
	}

	boolean typing() {
		return (boxA != null && boxA.isFocused()) || (boxB != null && boxB.isFocused()) || (boxC != null && boxC.isFocused()) || (keyBox != null && keyBox.isFocused());
	}

	void recompute() {
		MoneyMethods.Result r = result();
		FlipperService svc = SbFlipperClient.service;
		FlipConfig c = SbFlipperClient.config;
		if (r == null || !svc.pricesReady()) {
			custom = null;
			return;
		}
		try {
			MoneyMethods.Pricer p = svc.moneyPricer();
			// My rate also takes stats from the tab list when you haven't typed any
			Map<String, Double> tab = view == 4 ? MoneyMethods.parseTabStats(SbFlipperClient.tabListLines()) : Map.of();
			double farming = c.myFarmingFortune > 0 ? c.myFarmingFortune : tab.getOrDefault("Farming Fortune", 0.0);
			boolean typed = c.myMiningSpeed > 0;
			double speed = typed ? c.myMiningSpeed : tab.getOrDefault("Mining Speed", 0.0);
			double mining = typed ? c.myMiningFortune : tab.getOrDefault("Mining Fortune", 0.0) + tab.getOrDefault("Gemstone Fortune", 0.0);
			double pristine = typed ? c.myPristine : tab.getOrDefault("Pristine", 0.0);
			double mf = c.myMagicFind > 0 ? c.myMagicFind : tab.getOrDefault("Magic Find", 0.0);
			custom = switch (r.kind()) {
				case FARMING -> farming > 0 ? svc.money().farmingCustom(r.id().substring(5), farming, p) : null;
				case GEMSTONE -> speed > 0 ? svc.money().gemCustom(r.id().substring(4), speed, mining, pristine, p) : null;
				case LOOT -> {
					double pace = c.myPace == null ? 0 : c.myPace.getOrDefault(methodId, 0.0);
					yield pace > 0 ? svc.money().lootCustom(methodId, pace, mf, p, svc.mobDrops()) : null;
				}
				default -> null;
			};
		} catch (RuntimeException e) {
			dev.sbflipper.core.Errors.once("guide your stats", e);
			custom = null;
		}
	}

	void readTabList() {
		Map<String, Double> st = MoneyMethods.parseTabStats(SbFlipperClient.tabListLines());
		MoneyMethods.Result r = result();
		if (r == null || boxA == null) return;
		boolean found = false;
		if (r.kind() == MoneyMethods.Kind.FARMING && st.containsKey("Farming Fortune")) {
			boxA.setValue(String.valueOf(Math.round(st.get("Farming Fortune"))));
			found = true;
		} else if (r.kind() == MoneyMethods.Kind.GEMSTONE && st.containsKey("Mining Speed")) {
			boxA.setValue(String.valueOf(Math.round(st.get("Mining Speed"))));
			double f = st.getOrDefault("Mining Fortune", 0.0) + st.getOrDefault("Gemstone Fortune", 0.0);
			if (f > 0 && boxB != null) boxB.setValue(String.valueOf(Math.round(f)));
			if (st.containsKey("Pristine") && boxC != null) boxC.setValue(String.valueOf(st.get("Pristine")));
			found = true;
		} else if (r.kind() == MoneyMethods.Kind.LOOT && st.containsKey("Magic Find") && boxB != null) {
			boxB.setValue(String.valueOf(Math.round(st.get("Magic Find"))));
			found = true;
		}
		SbFlipperClient.toast(found ? "Stats read from the tab list" : "No stats in the tab list",
				found ? "Check them: the tab shows your current stats" : "Turn on the Stats widget with /widget, or type them in", !found);
	}

	// ------------------------------------------------------------------ drawing

	/** Loads SkyCofl's gear levels for this method once, then shows them. */
	private void askSetups(MoneyMethods.Result r) {
		if (setupsAsked || r.tracked() == null) return;
		setupsAsked = true;
		SbFlipperClient.service.loadSetups(r.tracked().setupSlug()).thenAccept(news -> {
			if (news) SbFlipperClient.runOnClient(mc -> refresh.run());
		});
	}

	void draw(GuiGraphicsExtractor g, int mx, int my) {
		clicks.clear();
		tip = null;
		textMax = 0;
		MoneyMethods.Result r = result();
		if (r == null) {
			g.text(font, "Loading...", px + pw / 2 - font.width("Loading...") / 2, py + ph / 2, Ui.MUTED, false);
			return;
		}
		askSetups(r);
		List<MoneyMethods.Step> steps = r.guide() == null ? List.of() : r.guide().steps();
		int step = stepIndex < 0 || stepIndex >= steps.size() ? defaultStep(steps) : stepIndex;
		MoneyMethods.Step st = steps.isEmpty() ? null : steps.get(step);

		// header: icon, name, chips
		int hx = px + 8, hy = py + 28;
		String iconId = st == null ? FlipperScreen.icon(r) : firstItem(st);
		if (iconId != null) g.item(Icons.of(iconId), hx, hy + 2);
		int nx = iconId != null ? hx + 22 : hx;
		Ui.big(g, font, FlipperScreen.ellipsizeStatic(font, r.name(), (int) ((pw - 40) / 1.35)), nx, hy, 1.35f, Ui.ACCENT);
		int cy = hy + 15;
		int cx = nx;
		cx += Ui.chip(g, font, r.category(), cx, cy, Ui.MUTED, Ui.CHIP_BORDER) + 4;
		MoneyMethods.TierResult t = st == null ? r.tier(rateTier) : r.tier(st.level());
		MoneyMethods.TierResult avg = r.tier(TrackedMethods.AVERAGE);
		if (t == null && st == null && avg == null) t = r.main();
		if (t != null && r.kind() != MoneyMethods.Kind.SHARDS) {
			String coins = t.estimate() ? "~" + Fmt.coins(t.coinsPerHour()) + "/hr" : Fmt.coins(t.coinsPerHour()) + "/hr";
			cx += Ui.chip(g, font, (st != null ? st.level() + ": " : "") + coins, cx, cy, t.coinsPerHour() >= 0 ? Ui.GOLD : Ui.RED, Ui.CHIP_BORDER) + 4;
		} else if (st != null && avg == null && r.kind() != MoneyMethods.Kind.SHARDS) {
			cx += Ui.chip(g, font, st.level() + ": no rate known", cx, cy, Ui.MUTED, Ui.CHIP_BORDER) + 4;
		}
		if (avg != null) {
			String coins = "Players: " + Fmt.coins(avg.coinsPerHour()) + "/hr";
			if (cx + Ui.chipWidth(font, coins) < px + pw - 8) cx += Ui.chip(g, font, coins, cx, cy, Ui.ACCENT, Ui.CHIP_BORDER) + 4;
		}
		if (r.note() != null && r.note().startsWith("Active now")) cx += Ui.chip(g, font, "Active now", cx, cy, Ui.GREEN, Ui.GREEN) + 4;
		else if (r.note() != null && r.note().startsWith("Only while")) cx += Ui.chip(g, font, "Not active", cx, cy, Ui.RED, Ui.RED) + 4;
		// right: you and your SkyBlock profile
		String who = mc.player == null ? "" : SbFlipperClient.playerName();
		String prof = SbFlipperClient.gear.profile();
		int whoW = who.isEmpty() ? 0 : 20 + font.width(who) + (prof.isEmpty() ? 0 : 6 + Ui.chipWidth(font, prof));
		if (whoW > 0 && cx + whoW + 12 < px + pw) {
			int wx = px + pw - 8 - whoW;
			g.item(Icons.me(), wx, cy - 2);
			g.text(font, who, wx + 20, cy + 2, Ui.TEXT, false);
			if (!prof.isEmpty()) {
				int bx = wx + 26 + font.width(who), bw = Ui.chipWidth(font, prof);
				Ui.round(g, bx, cy, bw, 12, Ui.SELECTED);
				g.text(font, prof, bx + 4, cy + 2, Ui.MUTED, false);
			}
		} else if (cx + font.width(r.where()) + 6 < px + pw - 6) g.text(font, r.where(), cx + 2, cy + 2, Ui.FAINT, false);

		// sub-tabs
		int ty = py + 62;
		int tx = px + 12;
		for (int i : VIEW_ORDER) {
			int w = font.width(VIEWS[i]);
			boolean act = i == view, hov = Ui.in(mx, my, tx - 2, ty - 2, w + 4, 13);
			if (act) g.fill(tx - 6, ty - 4, tx + w + 6, ty + 11, Ui.TINT);
			g.text(font, VIEWS[i], tx, ty, act || hov ? Ui.TEXT : Ui.MUTED, false);
			if (act) g.fill(tx - 6, ty + 11, tx + w + 6, ty + 13, Ui.ACCENT_DARK);
			int idx = i;
			clicks.add(new Clickable(tx - 2, ty - 2, w + 4, 15, () -> switchView(idx)));
			tx += w + 16;
		}
		g.fill(px + 1, ty + 13, px + pw - 1, ty + 14, Ui.DIVIDER);

		switch (view) {
			case 0 -> drawLoadout(g, r, steps, step, mx, my);
			case 1 -> drawRates(g, r, mx, my);
			case 3 -> drawExtras(g, steps, step, mx, my);
			case 4 -> drawMyRate(g, r, mx, my);
			default -> drawSources(g, r);
		}
		if (r.guide() != null && r.guide().credit() != null && view != 1 && view != 4) { // Rates has the Read tab list button there
			String credit = FlipperScreen.ellipsizeStatic(font, r.guide().credit(), pw - 140);
			g.text(font, credit, px + pw - 66 - font.width(credit), py + ph - 17, Ui.FAINT, false);
		}
		if (tip != null) g.setComponentTooltipForNextFrame(font, tip, mx, my);
	}

	private void switchView(int v) {
		view = v;
		Compat.openScreen(mc, new FlipperScreen(FlipperScreen.lastMoneyTab()));
	}

	private int defaultStep(List<MoneyMethods.Step> steps) {
		for (int i = 0; i < steps.size(); i++) {
			for (MoneyMethods.GearItem it : steps.get(i).items()) if (!slotIsUnknown(it.slot()) && !Icons.owns(it.id())) return i;
		}
		return Math.max(0, steps.size() - 1);
	}

	/** Pets and equipment can't be seen from the inventory: unknown until their menu has been read. */
	private static boolean slotIsUnknown(String slot) {
		if (SbFlipperClient.gear.checked("skycrypt")) return false;
		if (slot.startsWith("pet")) return !SbFlipperClient.gear.checked("pets");
		return java.util.Arrays.asList(EQUIP).contains(slot) && !SbFlipperClient.gear.checked("equipment");
	}

	private static String firstItem(MoneyMethods.Step st) {
		for (String s : new String[]{"helmet", "hotbar1", "chestplate", "pet"}) {
			for (MoneyMethods.GearItem it : st.items()) if (it.slot().equals(s)) return it.id();
		}
		return st.items().isEmpty() ? null : st.items().get(0).id();
	}

	private MoneyMethods.GearItem item(MoneyMethods.Step st, String slot) {
		if (st == null) return null;
		for (MoneyMethods.GearItem it : st.items()) if (it.slot().equals(slot)) return it;
		return null;
	}

	private void drawLoadout(GuiGraphicsExtractor g, MoneyMethods.Result r, List<MoneyMethods.Step> steps, int step, int mx, int my) {
		int top = bodyTop(), bottom = bodyBottom();
		MoneyMethods.Step st = steps.isEmpty() ? null : steps.get(step);
		if (st == null) {
			drawHowTo(g, r);
			return;
		}
		int avail = bottom - top;
		boolean compact = avail < 150; // short window (big GUI scale): smaller slots and item card
		SLOT = compact ? 16 : avail >= 190 ? 20 : 18; // roomier like SBO's when it fits
		int gap = compact ? 2 : 3, labelH = compact ? 9 : 10, first = compact ? 13 : 16;
		// left: slots
		int lw = 168, lx = px + 6;
		Ui.card(g, lx, top, lw, avail, Ui.STRIP, Ui.CARD_BORDER);
		g.text(font, "ARMOR", lx + 8, top + (compact ? 4 : 6), Ui.MUTED, false);
		g.text(font, "EQUIPMENT", lx + 86, top + (compact ? 4 : 6), Ui.MUTED, false);
		MoneyMethods.GearItem selected = item(st, selectedSlot);
		if (selected == null) {
			for (MoneyMethods.GearItem it : st.items()) if (!Icons.owns(it.id()) && !slotIsUnknown(it.slot())) { selected = it; break; }
			if (selected == null && !st.items().isEmpty()) selected = st.items().get(0);
		}
		for (int i = 0; i < 4; i++) {
			slot(g, item(st, ARMOR[i]), ARMOR[i], lx + 8, top + first + i * (SLOT + gap), selected, mx, my);
			slot(g, item(st, EQUIP[i]), EQUIP[i], lx + 86, top + first + i * (SLOT + gap), selected, mx, my);
		}
		int row2 = top + first + 4 * (SLOT + gap) + (compact ? 2 : 6);
		g.text(font, "PETS", lx + 8, row2, Ui.MUTED, false);
		g.text(font, "HOTBAR", lx + 58, row2, Ui.MUTED, false);
		for (int i = 0; i < 2; i++) slot(g, item(st, PETS[i]), PETS[i], lx + 8 + i * (SLOT + gap), row2 + labelH, selected, mx, my);
		for (int i = 0; i < 4; i++) slot(g, item(st, HOTBAR[i]), HOTBAR[i], lx + 58 + i * (SLOT + gap), row2 + labelH, selected, mx, my);
		int sy = row2 + labelH + SLOT + 8;
		int have = 0, total = 0;
		MoneyMethods.GearItem next = null;
		for (MoneyMethods.GearItem it : st.items()) {
			total++;
			if (Icons.owns(it.id())) have++;
			else if (next == null && !slotIsUnknown(it.slot())) next = it;
		}
		if (sy + 10 < bottom) {
			g.fill(lx + 6, sy - 4, lx + lw - 6, sy - 3, Ui.DIVIDER);
			stat(g, "Items", have + " of " + total, lx + 8, sy, lw - 16);
			if (sy + 21 < Math.min(bottom, Math.max(sy + 10, bottom - 15))) stat(g, "Next upgrade", next == null ? "-" : SbFlipperClient.service.name(next.id()), lx + 8, sy + 11, lw - 16);
		}
		boolean roomy = sy + 52 <= bottom;
		if (roomy) g.text(font, "Open to check:", lx + 8, sy + 26, Ui.FAINT, false);
		int by = roomy ? sy + 37 : Math.min(bottom - 15, sy + 25); // buttons that open the menus the rest is read from
		if (by >= sy + (compact ? 8 : 10)) {
			int bx = lx + 7;
			bx += check(g, "Pets", "pets", "pets", r, bx, by, mx, my) + 3;
			bx += check(g, "Equipment", "equipment", "equipment", r, bx, by, mx, my) + 3;
			check(g, "Armor", "wardrobe", "wardrobe", r, bx, by, mx, my);
		}

		// right: selected item
		int rx = lx + lw + 6, rw = px + pw - 6 - rx;
		boolean goal = r.guide().goal() != null;
		int spare = avail - 6 - 30 - (goal ? 13 : 0); // what the item card and the checklist share
		int rowsH = 0;
		for (MoneyMethods.Task task : st.tasks()) rowsH += taskHeight(task);
		int cardH = Math.max(60, Math.max(Math.min(78, spare - 19), Math.min(118, spare - rowsH)));
		Ui.card(g, rx, top, rw, cardH);
		if (selected != null) drawItemCard(g, selected, rx, top, rw, cardH, mx, my);

		int stepsY = top + cardH + 6;
		drawSteps(g, steps, step, rx, stepsY, rw, mx, my);
		drawTasks(g, st.tasks(), rx, stepsY + 29, rw, bottom - (goal ? 13 : 0), rowsH, mx, my);
		if (goal) {
			g.fill(rx, bottom - 13, rx + rw, bottom - 12, Ui.DIVIDER);
			g.text(font, "Goal", rx, bottom - 9, Ui.TEXT, false);
			g.text(font, FlipperScreen.ellipsizeStatic(font, r.guide().goal(), rw - 30), rx + font.width("Goal") + 6, bottom - 9, Ui.MUTED, false);
		}
	}

	/** No gear levels: what to do instead. */
	private void drawHowTo(GuiGraphicsExtractor g, MoneyMethods.Result r) {
		MoneyMethods.Tracked t = r.tracked();
		List<Line> lines = new ArrayList<>();
		boolean loading = t != null && t.setupSlug() != null && SbFlipperClient.service.useCofl() && SbFlipperClient.service.cofl().setups(t.setupSlug()) == null && !SbFlipperClient.service.cofl().paused();
		lines.add(new Line(loading ? "Looking up the gear for this method..." : "Nobody has published a gear list for this one yet.", 0, Ui.MUTED));
		if (t != null && !t.steps().isEmpty()) {
			lines.add(new Line("", 0, 0));
			howTo(lines, t, pw - 20);
		}
		drawLines(g, lines, px + 10, bodyTop() + 2, pw - 20);
	}

	private void howTo(List<Line> lines, MoneyMethods.Tracked t, int w) {
		lines.add(new Line("How to do it", 0, Ui.TEXT));
		for (String s : t.steps()) bullet(lines, s, w, Ui.SOFT);
	}

	private static int taskHeight(MoneyMethods.Task task) {
		return task.itemId() != null ? 18 : 12;
	}

	/** The step's checklist: an icon and one line each, or only icons when the window is short. The tooltip has the full text. */
	private void drawTasks(GuiGraphicsExtractor g, List<MoneyMethods.Task> tasks, int x, int y, int w, int limit, int rowsH, int mx, int my) {
		boolean rows = y + rowsH <= limit;
		int tx = x;
		for (MoneyMethods.Task task : tasks) {
			boolean ok = task.itemId() != null && Icons.owns(task.itemId());
			int h = rows ? taskHeight(task) : 18;
			if (y + h > limit) return;
			int hitW = w;
			if (task.itemId() != null) {
				g.item(Icons.of(task.itemId()), tx + 1, y);
				if (ok) Ui.badge(g, tx + 15, y + 13, Ui.GREEN, true);
				if (!rows) hitW = 20;
			} else if (rows) {
				drawCheck(g, tx + 5, y + 1, false);
			} else {
				if (tx + 60 > x + w) return;
				drawCheck(g, tx + 2, y + 5, false);
				hitW = x + w - tx;
				g.text(font, FlipperScreen.ellipsizeStatic(font, task.text(), hitW - 14), tx + 13, y + 5, Ui.SOFT, false);
			}
			if (rows) {
				int ty = y + (task.itemId() != null ? 4 : 1);
				String line = FlipperScreen.ellipsizeStatic(font, task.text(), w - 24);
				g.text(font, line, tx + 23, ty, ok ? Ui.FAINT : Ui.SOFT, false);
				if (ok) g.fill(tx + 23, ty + 4, tx + 23 + font.width(line), ty + 5, Ui.FAINT);
			}
			if (Ui.in(mx, my, tx, y, hitW, h)) tip = textTip(null, task.text());
			if (rows) y += h;
			else tx += 22;
			if (!rows && (task.itemId() == null || tx + 20 > x + w)) return;
		}
	}

	private static List<Component> textTip(String title, String text) {
		List<Component> out = new ArrayList<>();
		if (title != null) out.add(Component.literal(title).withColor(Ui.ACCENT));
		for (String l : Tables.wrap(text, 50)) out.add(Component.literal(l).withColor(Ui.TEXT));
		return out;
	}

	/** A button that opens a SkyBlock menu so the mod can read it. Blue until it has been read. Returns its width. */
	private int check(GuiGraphicsExtractor g, String label, String menu, String command, MoneyMethods.Result r, int x, int y, int mx, int my) {
		dev.sbflipper.core.OwnedGear gear = SbFlipperClient.gear;
		int w = font.width(label) + 8;
		boolean hov = Ui.in(mx, my, x, y, w, 12), done = gear.checked(menu);
		Ui.card(g, x, y, w, 12, hov ? Ui.CONTROL_HOVER : 0xFF3C3F45, done ? Ui.CHIP_BORDER : Ui.ACCENT_HOVER);
		g.text(font, label, x + 4, y + 2, Ui.TEXT, false);
		clicks.add(new Clickable(x, y, w, 12, () -> MenuReader.open(mc, command, r.id())));
		if (hov) {
			String read = gear.readAt(menu) == 0 ? "Not read yet." : "Read " + Tables.ago(System.currentTimeMillis() - gear.readAt(menu)) + (gear.pageCount(menu) > 1 ? ", " + gear.pagesRead(menu) + " of " + gear.pageCount(menu) + " pages" : "") + ".";
			tip = textTip("Check your " + label.toLowerCase(java.util.Locale.ROOT), read + " Opens /" + command + " so the guide can see what you have. If it has more pages, turn them too. Close it to come back here.");
		}
		return w;
	}

	/** A bar per step with its number and name (click to switch). 27px high. */
	private void drawSteps(GuiGraphicsExtractor g, List<MoneyMethods.Step> steps, int step, int x, int y, int w, int mx, int my) {
		int n = steps.size();
		int segW = (w - (n - 1) * 4) / Math.max(1, n);
		for (int i = 0; i < n; i++) {
			int sx = x + i * (segW + 4);
			MoneyMethods.Step st = steps.get(i);
			boolean act = i == step, done = stepDone(st), hov = Ui.in(mx, my, sx, y - 2, segW, 27);
			g.fill(sx, y, sx + segW, y + 2, act ? Ui.ACCENT_DARK : done ? Ui.OK_BORDER : Ui.CARD_BORDER);
			String label = "Step " + (i + 1) + (done ? " \u2713" : "");
			g.text(font, FlipperScreen.ellipsizeStatic(font, label, segW), sx, y + 5, act ? Ui.ACCENT : done ? Ui.GREEN : Ui.MUTED, false);
			g.text(font, FlipperScreen.ellipsizeStatic(font, st.name(), segW), sx, y + 15, act ? Ui.ACCENT : hov ? Ui.TEXT : Ui.MUTED, false);
			int idx = i;
			clicks.add(new Clickable(sx, y - 2, segW, 27, () -> {
				stepIndex = idx;
				selectedSlot = null;
				textScroll = 0;
			}));
			if (hov) tip = textTip("Step " + (i + 1), st.name() + (st.level() != null ? " (" + st.level() + " gear)" : ""));
		}
	}

	private boolean stepDone(MoneyMethods.Step s) {
		boolean any = false;
		for (MoneyMethods.GearItem it : s.items()) {
			if (slotIsUnknown(it.slot())) continue;
			any = true;
			if (!Icons.owns(it.id())) return false;
		}
		return any;
	}

	private void stat(GuiGraphicsExtractor g, String label, String value, int x, int y, int w) {
		g.text(font, label, x, y, Ui.MUTED, false);
		String v = FlipperScreen.ellipsizeStatic(font, value, w - font.width(label) - 6);
		g.text(font, v, x + w - font.width(v), y, Ui.TEXT, false);
	}

	private void slot(GuiGraphicsExtractor g, MoneyMethods.GearItem it, String slot, int x, int y, MoneyMethods.GearItem selected, int mx, int my) {
		boolean sel = it != null && selected != null && it.slot().equals(selected.slot());
		boolean hov = Ui.in(mx, my, x, y, SLOT, SLOT);
		if (it == null) {
			Ui.card(g, x, y, SLOT, SLOT, Ui.PANEL, Ui.STRIP);
			return;
		}
		boolean owned = Icons.owns(it.id());
		boolean unknown = !owned && slotIsUnknown(slot);
		int border = sel ? Ui.ACCENT_DARK : owned ? Ui.OK_BORDER : unknown ? Ui.CHIP_BORDER : Ui.BAD_BORDER;
		Ui.card(g, x, y, SLOT, SLOT, sel ? 0xFF193048 : hov ? Ui.CARD_HOVER : Ui.PANEL, border);
		g.item(Icons.of(it.id()), x + (SLOT - 16) / 2, y + (SLOT - 16) / 2);
		if (!owned && !sel) g.fill(x + 1, y + 1, x + SLOT - 1, y + SLOT - 1, unknown ? 0x501E1F22 : 0x901E1F22); // faded = missing
		if (owned) Ui.badge(g, x + SLOT - 2, y + SLOT - 2, Ui.GREEN, true);
		else if (!unknown) Ui.badge(g, x + SLOT - 2, y + SLOT - 2, Ui.RED, false);
		clicks.add(new Clickable(x, y, SLOT, SLOT, () -> selectedSlot = it.slot()));
		if (hov) tip = itemTip(it);
	}

	/** Everything about an item: the card only has room for part of a long enchant list. */
	private static List<Component> itemTip(MoneyMethods.GearItem it) {
		List<Component> out = new ArrayList<>();
		out.add(Component.literal(SbFlipperClient.service.name(it.id())).withColor(Ui.GOLD));
		if (it.why() != null) for (String l : Tables.wrap(it.why(), 50)) out.add(Component.literal(l).withColor(Ui.TEXT));
		if (it.stat() != null) out.add(Component.literal(it.stat()).withColor(Ui.GREEN));
		tipList(out, "Enchants", it.enchants());
		tipList(out, "Upgrades", it.upgrades());
		return out;
	}

	private static void tipList(List<Component> out, String label, List<String> items) {
		if (items == null || items.isEmpty()) return;
		out.add(Component.literal(label).withColor(Ui.MUTED));
		for (String l : Tables.wrap(String.join(", ", items), 50)) out.add(Component.literal("  " + l).withColor(CHIP_TEXT));
	}

	private static final int CHIP_TEXT = 0xFF7F8CFF;

	private void drawItemCard(GuiGraphicsExtractor g, MoneyMethods.GearItem it, int x, int y, int w, int h, int mx, int my) {
		Ui.round(g, x + 6, y + 6, 30, 30, 0xFF121315);
		g.pose().pushMatrix();
		g.pose().translate(x + 7, y + 7);
		g.pose().scale(1.75f, 1.75f);
		g.item(Icons.of(it.id()), 0, 0);
		g.pose().popMatrix();
		String name = SbFlipperClient.service.name(it.id());
		int tx = x + 42;
		Ui.big(g, font, FlipperScreen.ellipsizeStatic(font, name, (int) ((w - 48) / 1.25)), tx, y + 7, 1.25f, Ui.GOLD);
		int cy = y + 21, cx = tx;
		String slotName = switch (it.slot()) {
			case "pet", "pet2" -> it.id().contains(";") ? "Pet" : "Pet item";
			case "hotbar1", "hotbar2", "hotbar3", "hotbar4" -> "Hotbar";
			default -> Character.toUpperCase(it.slot().charAt(0)) + it.slot().substring(1);
		};
		g.text(font, slotName, cx, cy + 2, Ui.MUTED, false);
		cx += font.width(slotName) + 6;
		boolean owned = Icons.owns(it.id());
		boolean unknown = !owned && slotIsUnknown(it.slot());
		cx += Ui.chip(g, font, owned ? "Owned" : unknown ? "Not checked" : "Missing", cx, cy, owned ? Ui.GREEN : unknown ? Ui.MUTED : Ui.RED, owned ? Ui.OK_BORDER : unknown ? Ui.CHIP_BORDER : Ui.BAD_BORDER) + 4;
		if (it.stat() != null && cx + Ui.chipWidth(font, it.stat()) < x + w - 6) cx += Ui.chip(g, font, it.stat(), cx, cy, Ui.GREEN, Ui.CHIP_BORDER) + 4;
		double price = pricer().buyPrice(it.id());
		if (!Double.isNaN(price)) {
			String ps = Fmt.coins(price);
			if (cx + Ui.chipWidth(font, ps) < x + w - 6) cx += Ui.chip(g, font, ps, cx, cy, Ui.TEXT, Ui.CHIP_BORDER) + 4;
		}
		if (!owned && cx + Ui.chipWidth(font, "Buy >") < x + w - 6) {
			boolean hov = Ui.in(mx, my, cx, cy, Ui.chipWidth(font, "Buy >"), 12);
			int bw = Ui.chip(g, font, "Buy >", cx, cy, hov ? Ui.TEXT : Ui.ACCENT, Ui.ACCENT);
			clicks.add(new Clickable(cx, cy, bw, 12, () -> search(it.id(), name)));
		}
		int ly = y + 41, end = y + h - 4;
		boolean both = !it.enchants().isEmpty() && !it.upgrades().isEmpty() && ly + 26 <= end; // keep a row for the upgrades
		int rows = (it.enchants().isEmpty() ? 0 : 14) + (it.upgrades().isEmpty() ? 0 : 14);
		if (it.why() != null && ly + 12 + rows <= end) { // the tooltip has it all
			List<String> why = wrap(it.why(), w - 16);
			int room = Math.max(1, Math.min(3, (end - ly - 2 * rows) / 10)); // more lines when the enchants leave space
			for (int i = 0; i < Math.min(room, why.size()); i++) {
				String l = i == room - 1 && why.size() > room ? String.join(" ", why.subList(i, why.size())) : why.get(i);
				g.text(font, FlipperScreen.ellipsizeStatic(font, l, w - 16), x + 8, ly, Ui.SOFT, false);
				ly += 10;
			}
			ly += 3;
		}
		ly = chips(g, "Enchants", it.enchants(), owned ? it.id() : null, x + 8, ly, w - 16, both ? end - 14 : end);
		chips(g, "Upgrades", it.upgrades(), null, x + 8, ly, w - 16, end);
		if (Ui.in(mx, my, x, y, w, h) && tip == null) tip = itemTip(it);
	}

	/** Chips in rows; what doesn't fit becomes a "+N" chip (the tooltip lists everything). */
	private int chips(GuiGraphicsExtractor g, String label, List<String> items, String ownedId, int x, int y, int w, int maxY) {
		if (items == null || items.isEmpty() || y + 12 > maxY) return y;
		g.text(font, label, x, y + 2, Ui.TEXT, false);
		int left = x + font.width(label) + 6, cx = left;
		for (int i = 0; i < items.size(); i++) {
			String s = items.get(i);
			int cw = Ui.chipWidth(font, s), rest = items.size() - i - 1;
			boolean lastRow = y + 26 > maxY;
			int need = cw + (lastRow && rest > 0 ? 3 + Ui.chipWidth(font, "+" + rest) : 0);
			if (cx + need > x + w) {
				if (lastRow) {
					Ui.chip(g, font, "+" + (rest + 1), cx, y, Ui.MUTED, Ui.CARD_BORDER);
					return y + 14;
				}
				y += 14;
				cx = left;
				i--; // try again on the next row
				if (cw > w - (left - x)) return y; // can't fit on any row
				continue;
			}
			boolean done = ownedId != null && Icons.hasEnchant(ownedId, s); // already on yours
			cx += Ui.chip(g, font, s, cx, y, done ? Ui.GREEN : CHIP_TEXT, done ? Ui.OK_BORDER : Ui.CARD_BORDER) + 3;
		}
		return y + 14;
	}

	private void drawCheck(GuiGraphicsExtractor g, int x, int y, boolean ok) {
		if (ok) {
			g.fill(x + 1, y + 4, x + 2, y + 5, Ui.GREEN);
			g.fill(x + 2, y + 5, x + 3, y + 6, Ui.GREEN);
			g.fill(x + 3, y + 4, x + 4, y + 5, Ui.GREEN);
			g.fill(x + 4, y + 3, x + 5, y + 4, Ui.GREEN);
			g.fill(x + 5, y + 2, x + 6, y + 3, Ui.GREEN);
		} else {
			Ui.outline(g, x, y, 7, 7, Ui.MUTED);
		}
	}

	private void drawRates(GuiGraphicsExtractor g, MoneyMethods.Result r, int mx, int my) {
		int top = bodyTop(), bottom = bodyBottom();
		int x = px + 10, w = pw - 20;
		g.text(font, FlipperScreen.ellipsizeStatic(font, "Where: " + r.where(), w), x, top, Ui.MUTED, false);
		g.text(font, FlipperScreen.ellipsizeStatic(font, "Needs: " + r.requirements(), w), x, top + 10, Ui.MUTED, false);
		int y = top + 22;
		if (r.note() != null) {
			g.text(font, FlipperScreen.ellipsizeStatic(font, r.note(), w), x, y, Ui.YELLOW, false);
			y += 11;
		}
		Ui.card(g, px + 6, y, pw - 12, 12 + 12 * (r.tiers().size() + (custom != null ? 1 : 0)) + 4, Ui.CARD, Ui.CARD_BORDER);
		String first = r.kind() == MoneyMethods.Kind.SHARDS ? "Shard" : "Gear level";
		double best = 1;
		for (MoneyMethods.TierResult t : r.tiers()) best = Math.max(best, t.coinsPerHour());
		if (custom != null) best = Math.max(best, custom.coinsPerHour());
		g.text(font, first, x, y + 3, Ui.MUTED, false);
		int statX = x + (r.kind() == MoneyMethods.Kind.SHARDS ? 134 : 78);
		String hdr = r.kind() == MoneyMethods.Kind.SHARDS && SbFlipperClient.config.myShardsPerHour <= 0 ? "Price" : "Coins/hr";
		g.text(font, hdr, px + pw - 12 - font.width(hdr), y + 3, Ui.MUTED, false);
		y += 14;
		List<MoneyMethods.TierResult> rows = new ArrayList<>(r.tiers());
		if (custom != null) rows.add(custom);
		MoneyMethods.TierResult sel = null;
		for (MoneyMethods.TierResult t : rows) if (t.name().equals(rateTier)) sel = t;
		if (sel == null && !rows.isEmpty()) sel = custom != null ? custom : rows.get(rows.size() - 1);
		for (MoneyMethods.TierResult t : rows) {
			boolean s = t == sel, hov = Ui.in(mx, my, px + 6, y, pw - 12, 12);
			if (s) g.fill(px + 7, y, px + pw - 7, y + 12, Ui.SELECTED);
			else if (hov) g.fill(px + 7, y, px + pw - 7, y + 12, Ui.CARD_HOVER);
			g.text(font, FlipperScreen.ellipsizeStatic(font, t.name(), statX - x - 4), x, y + 2, t == custom ? Ui.PURPLE : Ui.TEXT, false);
			double rate = SbFlipperClient.config.myShardsPerHour;
			String coins = r.kind() == MoneyMethods.Kind.SHARDS ? Fmt.coins(rate > 0 ? t.coinsPerHour() * rate : t.coinsPerHour())
					: t.estimate() ? (t.low() == t.high() ? "~" + Fmt.coins(t.low()) : Fmt.coins(t.low()) + "-" + Fmt.coins(t.high())) : Fmt.coins(t.coinsPerHour());
			int cw = font.width(coins);
			g.text(font, coins, px + pw - 12 - cw, y + 2, t.estimate() ? Ui.YELLOW : t.coinsPerHour() < 0 ? Ui.RED : Ui.GOLD, false);
			int barW = px + pw - 12 - 78 - statX;
			if (barW > 20) Ui.bar(g, statX, y + 3, barW, 6, t.coinsPerHour() / best, t == custom ? Ui.PURPLE : s ? Ui.ACCENT_DARK : 0xFF1C4F94);
			if (hov && !t.stats().isEmpty()) tip = textTip(t.name(), String.join(", ", t.stats()));
			String name = t.name();
			clicks.add(new Clickable(px + 6, y, pw - 12, 12, () -> rateTier = name));
			y += 12;
		}
		y += 8;
		if (sel != null) {
			int colW = (w - 8) / 2;
			int maxY = bottom - (boxA == null ? 0 : 20);
			String with = sel.stats().isEmpty() ? "" : "  \u00b7  " + String.join(" \u00b7 ", sel.stats());
			if (y + 9 <= maxY) g.text(font, FlipperScreen.ellipsizeStatic(font, "Per hour" + (sel.estimate() ? " (guide)" : ", live prices") + with, w), x, y, Ui.TEXT, false);
			List<String> lines = sel.estimate() ? List.of(sel.low() == sel.high() ? "About " + Fmt.coins(sel.low()) + " coins/hr" : Fmt.coins(sel.low()) + " - " + Fmt.coins(sel.high()) + " coins/hr") : sel.breakdown();
			int ly = y + 12;
			double top1 = 1;
			for (String l : lines) if (!Double.isNaN(perHour(l))) top1 = Math.max(top1, Math.abs(perHour(l)));
			for (String l : lines) {
				double v = perHour(l);
				if (!Double.isNaN(v)) { // "Warden Heart: 2.8M/hr": icon, name, bar, value
					if (ly + 11 > maxY) break;
					String name = l.substring(0, l.lastIndexOf(": ")), value = l.substring(l.lastIndexOf(": ") + 2);
					String id = SbFlipperClient.service.idForName(name.replaceFirst("^[\\d.,]+[kMB]?x? ", ""));
					if (id != null) {
						g.pose().pushMatrix();
						g.pose().translate(x, ly - 1);
						g.pose().scale(0.625f, 0.625f);
						g.item(Icons.of(id), 0, 0);
						g.pose().popMatrix();
					}
					g.text(font, FlipperScreen.ellipsizeStatic(font, name, 118), x + 14, ly, Ui.SOFT, false);
					int vw = font.width(value), bx = x + 138, bw = w - 138 - 66;
					if (bw > 20) Ui.bar(g, bx, ly + 1, bw, 6, Math.abs(v) / top1, v < 0 ? Ui.BAD_BORDER : Ui.OK_BORDER);
					g.text(font, value, x + w - vw, ly, v < 0 ? Ui.RED : Ui.GOLD, false);
					ly += 12;
					continue;
				}
				if (ly + 9 > maxY) break;
				g.text(font, FlipperScreen.ellipsizeStatic(font, l, w), x, ly, Ui.MUTED, false);
				ly += 10;
			}
		}
		if (r.kind() != MoneyMethods.Kind.ESTIMATE && boxA != null) {
			int sy = bottom - 13;
			g.text(font, "Your stats:", px + 10, sy, Ui.PURPLE, false);
			if (r.kind() == MoneyMethods.Kind.FARMING) g.text(font, "Fortune", px + 10 + font.width("Your stats:") + 8, sy, Ui.MUTED, false);
		}
	}

	// ------------------------------------------------------------------ my rate

	/** A footer button, placed by the screen. */
	interface Footer { void add(String label, String tip, Runnable action); }

	private static boolean changeKey;
	private static String lookupError;
	private static long lookupAt;

	private static boolean wantsKey() {
		String k = SbFlipperClient.config.skyCryptKey;
		return changeKey || k == null || k.isBlank();
	}

	void profileButtons(Footer f) {
		if (wantsKey()) {
			f.add("Get a key", "Opens sky.shiiyu.moe in your browser (the game asks first). Sign in there and make a key on the developer page", () -> link(SkyCrypt.SITE));
			return;
		}
		f.add("Update", "Look your profile up on SkyCrypt again", this::lookup);
		f.add("My SkyCrypt", "Opens your profile on sky.shiiyu.moe in your browser (the game asks first). SkyCrypt only knows profiles that were opened there", () -> link(SkyCrypt.SITE + "/stats/" + SbFlipperClient.playerName()));
		f.add("Change key", "Paste another SkyCrypt key", () -> {
			changeKey = true;
			switchView(4);
		});
		long read = SbFlipperClient.gear.readAt("skycrypt"), now = System.currentTimeMillis();
		if (now - read > 15 * 60_000L && now - lookupAt > 2 * 60_000L) lookup();
	}

	private void link(String url) {
		net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(new FlipperScreen(FlipperScreen.lastMoneyTab()), java.net.URI.create(url));
	}

	private void saveKey() {
		String k = keyBox == null ? "" : keyBox.getValue().trim();
		if (k.isEmpty()) {
			changeKey = false; // keep the old one
		} else {
			SbFlipperClient.config.skyCryptKey = k;
			SbFlipperClient.saveConfig();
			changeKey = false;
			lookupAt = 0;
			lookupError = null;
		}
		switchView(4);
	}

	private void lookup() {
		if (mc.player == null || SbFlipperClient.service.skyCryptBusy()) return;
		lookupAt = System.currentTimeMillis();
		lookupError = null;
		SbFlipperClient.service.lookupProfile(mc.player.getUUID().toString(), SbFlipperClient.gear.profile()).whenComplete((p, err) -> SbFlipperClient.runOnClient(m -> {
			if (err == null) SbFlipperClient.gear.readSkyCrypt(p.profile(), p.ids(), p.kits());
			else lookupError = dev.sbflipper.core.Errors.unwrap(err) instanceof SkyCrypt.LookupException e ? e.getMessage() : "Couldn't reach SkyCrypt: " + dev.sbflipper.core.Errors.describe(err);
		}));
	}

	private ProfileRate.Rate rate(MoneyMethods.Result r) {
		long now = System.currentTimeMillis();
		int gear = SbFlipperClient.gear.version();
		if (rate == null || now - rateAt > 1000 || gear != rateGear) {
			MoneyMethods.Pricer p = pricer();
			rate = ProfileRate.of(r, custom, Icons::owns, GuidePage::slotIsUnknown, p::buyPrice, SbFlipperClient.gear.levels(), Icons::kit);
			rateAt = now;
			rateGear = gear;
		}
		return rate;
	}

	/** What you'd make an hour with your gear, and which missing items pay for themselves first. */
	private void drawMyRate(GuiGraphicsExtractor g, MoneyMethods.Result r, int mx, int my) {
		int top = bodyTop(), bottom = bodyBottom() - 20, x = px + 12, w = pw - 24;
		if (r.kind() == MoneyMethods.Kind.SHARDS) {
			double mine = SbFlipperClient.config.myShardsPerHour;
			MoneyMethods.TierResult best = r.tiers().isEmpty() ? null : r.tiers().get(0);
			g.text(font, FlipperScreen.ellipsizeStatic(font, mine > 0 && best != null ? "At " + Math.round(mine) + " shards an hour: " + Fmt.coins(best.coinsPerHour() * mine) + "/hr with " + best.name()
					: "Type your shards an hour on the Rates tab. The Hunting tab has a rate for each mob.", w), x, top + 4, Ui.SOFT, false);
			drawProfileLine(g, x, bottom + 4, w, mx, my);
			return;
		}
		ProfileRate.Rate m = rate(r);
		boolean compact = bottom - top < 120;
		int cardH = compact ? 40 : 46;
		Ui.card(g, px + 6, top, pw - 12, cardH);
		String coins = Double.isNaN(m.coinsPerHour()) ? "?" : (m.fromStats() ? "" : "~") + Fmt.coins(m.coinsPerHour());
		Ui.big(g, font, coins, x, top + 6, 2f, m.coinsPerHour() < 0 ? Ui.RED : Ui.GOLD);
		int tx = x + font.width(coins) * 2 + 4;
		g.text(font, "/hr", tx, top + 13, Ui.MUTED, false);
		tx += font.width("/hr") + 10;
		int room = px + pw - 12 - tx;
		MoneyMethods.TierResult avg = r.tier(TrackedMethods.AVERAGE);
		String vs = avg == null ? "" : "Players make " + Fmt.coins(avg.coinsPerHour()) + " on average";
		g.text(font, FlipperScreen.ellipsizeStatic(font, vs, room), tx, top + 6, Ui.SOFT, false);
		if (avg != null && room > 60 && !Double.isNaN(m.coinsPerHour()) && avg.coinsPerHour() > 0) {
			double most = Math.max(avg.coinsPerHour(), m.coinsPerHour());
			Ui.bar(g, tx, top + 17, room, 5, m.coinsPerHour() / most, Ui.ACCENT_DARK);
			int mark = tx + (int) ((room - 1) * avg.coinsPerHour() / most);
			g.fill(mark, top + 15, mark + 1, top + 24, Ui.GOLD);
		}
		String basis = Character.toUpperCase(m.basis().charAt(0)) + m.basis().substring(1);
		if (m.unchecked() > 0 && !m.fromStats()) basis = "Up to " + Fmt.coins(m.high()) + " with your " + m.unchecked() + " unchecked items";
		if (m.total() > 0) basis += "  \u00b7  " + m.have() + " of " + m.total() + " items of the next step";
		g.text(font, FlipperScreen.ellipsizeStatic(font, basis, w - 4), x, top + cardH - 12, Ui.MUTED, false);
		if (Ui.in(mx, my, px + 6, top, pw - 12, cardH)) tip = textTip("How this is worked out", m.fromStats()
				? "From your own stats (typed on the Rates tab, or from the tab list) and live prices."
				: "Each step's rate counts for the share of its gear you own. " + basis + ". It counts your enchants, reforges, stars and recombobulators" + (SbFlipperClient.gear.levels().containsKey("magical_power") ? " and your " + Math.round(SbFlipperClient.gear.levels().get("magical_power")) + " magical power" : "") + ", not potato books, gems or how you play: an estimate." + (m.capped() ? " Nobody publishes a rate for the top gear here, so it stops at the last known one." : "")
				+ (m.unchecked() > 0 ? " Open your pets and equipment from the Loadout tab, or look your profile up on SkyCrypt." : ""));
		int y = top + cardH + 5;
		if (!m.unmet().isEmpty()) {
			g.text(font, FlipperScreen.ellipsizeStatic(font, "You still need: " + String.join(", ", m.unmet()), w), x, y, Ui.RED, false);
			y += 12;
		}
		g.text(font, "Buy next", x, y, Ui.TEXT, false);
		String head = "adds  \u00b7  price  \u00b7  pays back in";
		g.text(font, head, px + pw - 14 - font.width(head), y, Ui.FAINT, false);
		y += 11;
		if (m.upgrades().isEmpty()) {
			String none = r.guide() == null ? "There is no gear list for this method." : m.have() == m.total() && m.total() > 0 ? "You have everything on the list." : "Nothing on the list adds to the known rates.";
			g.text(font, FlipperScreen.ellipsizeStatic(font, none, w), x, y + 2, Ui.MUTED, false);
		}
		for (ProfileRate.Upgrade u : m.upgrades()) {
			if (y + 18 > bottom) break;
			boolean hov = Ui.in(mx, my, px + 6, y, pw - 12, 18);
			if (hov) g.fill(px + 7, y, px + pw - 7, y + 18, Ui.CARD_HOVER);
			g.item(Icons.of(u.id()), x, y + 1);
			String item = SbFlipperClient.service.name(u.id());
			boolean books = !u.enchants().isEmpty();
			String name = books ? "Enchant " + item : item;
			String back = Double.isNaN(u.hours()) ? "?" : u.hours() >= 100 ? "100h+" : Fmt.duration(Math.max(60, Math.round(u.hours() * 3600)));
			String price = Double.isNaN(u.price()) ? "not sold" : Fmt.coins(u.price());
			int rx = px + pw - 14;
			g.text(font, back, rx - font.width(back), y + 5, u.hours() <= 5 ? Ui.GREEN : Ui.SOFT, false);
			rx -= 44;
			g.text(font, price, rx - font.width(price), y + 5, Ui.MUTED, false);
			rx -= 56;
			String gain = "+" + Fmt.coins(u.gain()) + "/hr";
			g.text(font, gain, rx - font.width(gain), y + 5, Ui.GREEN, false);
			rx -= font.width(gain) + 8;
			g.text(font, FlipperScreen.ellipsizeStatic(font, name, rx - x - 20), x + 20, y + 5, hov ? Ui.TEXT : Ui.SOFT, false);
			if (hov) tip = textTip(name, books ? "Missing: " + String.join(", ", u.enchants()) + ". Adds about " + Fmt.coins(u.gain()) + " coins an hour" + (Double.isNaN(u.price()) ? "." : ", books cost " + Fmt.coins(u.price()) + ". Click to look up the first one.") : "From the step \"" + u.step() + "\". Adds about " + Fmt.coins(u.gain()) + " coins an hour" + (Double.isNaN(u.price()) ? ". It can't be bought right now: craft or earn it." : ", costs " + Fmt.coins(u.price()) + ". Click to look it up."));
			if (!Double.isNaN(u.price())) clicks.add(new Clickable(px + 6, y, pw - 12, 18, () -> search(books ? Kit.books(u.enchants().get(0)).get(0) : u.id(), books ? u.enchants().get(0) : item)));
			y += 18;
		}
		drawProfileLine(g, x, bottom + 4, w, mx, my);
	}

	/** SkyCrypt's state, or the Save button next to the key box. */
	private void drawProfileLine(GuiGraphicsExtractor g, int x, int y, int w, int mx, int my) {
		if (wantsKey()) {
			int bx = px + pw - 12 - 112;
			boolean hov = Ui.in(mx, my, bx, y - 1, 36, 14);
			Ui.card(g, bx, y - 1, 36, 14, hov ? Ui.ACCENT_HOVER : Ui.ACCENT_DARK, Ui.ACCENT_HOVER);
			g.text(font, "Save", bx + 6, y + 2, Ui.TEXT, false);
			clicks.add(new Clickable(bx, y - 1, 36, 14, this::saveKey));
			String why = "Why a key?";
			g.text(font, FlipperScreen.ellipsizeStatic(font, why, 72), bx + 41, y + 2, Ui.FAINT, false);
			if (Ui.in(mx, my, bx + 38, y - 1, 76, 14) || hov) tip = textTip("Why a key?", "SkyCrypt only answers programs that bring a key you made yourself. It is saved in this mod's config file and only sent to api.shiiyu.moe. Without one, this page uses your inventory and the menus you open.");
			return;
		}
		long read = SbFlipperClient.gear.readAt("skycrypt");
		String s = SbFlipperClient.service.skyCryptBusy() ? "Looking your profile up on SkyCrypt..." : lookupError != null ? lookupError
				: read == 0 ? "Your SkyCrypt profile isn't read yet" : "Profile from SkyCrypt, read " + Tables.ago(System.currentTimeMillis() - read);
		g.text(font, FlipperScreen.ellipsizeStatic(font, s, w), x, y + 2, lookupError != null ? Ui.YELLOW : Ui.FAINT, false);
		if (lookupError != null && Ui.in(mx, my, x, y, w, 12)) tip = textTip("SkyCrypt", lookupError);
	}

	/** Opens the bazaar or the AH search for an item you clicked. */
	private void search(String id, String name) {
		if (mc.player == null) return;
		String plain = id.contains(";") ? name.replaceFirst("^(Common|Uncommon|Rare|Epic|Legendary|Mythic) ", "") : name;
		Compat.openScreen(mc, null);
		mc.player.connection.sendCommand((pricer().onBazaar(id) ? "bz " : "ahs ") + plain);
	}

	private static final java.util.regex.Pattern PER_HOUR = java.util.regex.Pattern.compile("^.+: (-?)([\\d.]+)([kMB]?)/hr$");

	/** Coins in a line like "Spawn cost: -12.0M/hr", or NaN. */
	private static double perHour(String line) {
		java.util.regex.Matcher m = PER_HOUR.matcher(line);
		if (!m.matches()) return Double.NaN;
		double v = Double.parseDouble(m.group(2)) * switch (m.group(3)) {
			case "k" -> 1e3;
			case "M" -> 1e6;
			case "B" -> 1e9;
			default -> 1;
		};
		return m.group(1).isEmpty() ? v : -v;
	}

	/** A line of a scrolling text view. */
	private record Line(String text, int indent, int color) {}

	/** A row of the Extras view; h is its height. */
	private interface Draw { void at(int y); }

	private record Row(int h, Draw draw) {}

	/** Icons for the things a guide asks for besides gear. */
	private static final Map<String, String> EXTRA_ICONS = Map.ofEntries(Map.entry("Accessory power", "MASTER_SKULL_TIER_7"), Map.entry("Magical power", "HEGEMONY_ARTIFACT"),
			Map.entry("Consumables", "GOD_POTION_2"), Map.entry("Bait", "WHALE_BAIT"), Map.entry("Cakes", "EPOCH_CAKE_RED"), Map.entry("Garden chips", "HYPERCHARGE_GARDEN_CHIP"),
			Map.entry("Traps", "HUNTING_TOOLKIT"), Map.entry("Accessories", "HEGEMONY_ARTIFACT"), Map.entry("Accessory", "HEGEMONY_ARTIFACT"), Map.entry("Gemstones", "FINE_JADE_GEM"), Map.entry("Scrolls", "IMPLOSION_SCROLL"), Map.entry("Stats", "SKYBLOCK_MENU"));

	/** Attributes as cards with their shard and your level, then the other extras as chips. */
	private void drawExtras(GuiGraphicsExtractor g, List<MoneyMethods.Step> steps, int step, int mx, int my) {
		int x = px + 10, w = pw - 20, y = bodyTop();
		MoneyMethods.Result r = result();
		if (steps.isEmpty()) {
			if (r != null) drawHowTo(g, r);
			return;
		}
		drawSteps(g, steps, step, x, y, w, mx, my);
		int inner = w - 6;
		List<Row> rows = new ArrayList<>();
		for (MoneyMethods.Extra e : steps.get(step).extras()) {
			if (e.label().equals("Attributes")) attributeRows(g, rows, dev.sbflipper.core.OwnedGear.wanted(e.text()), x, inner, mx, my);
		}
		for (MoneyMethods.Extra e : steps.get(step).extras()) if (!e.label().equals("Attributes")) rows.add(extraRow(g, e, x, inner, mx, my));
		if (r != null && r.tracked() != null && !r.tracked().steps().isEmpty()) {
			List<Line> lines = new ArrayList<>();
			howTo(lines, r.tracked(), inner);
			for (Line l : lines) rows.add(new Row(10, at -> g.text(font, l.text(), x + l.indent(), at, l.color(), false)));
		}
		drawRows(g, rows, x, y + 31, w);
	}

	private void attributeRows(GuiGraphicsExtractor g, List<Row> rows, List<dev.sbflipper.core.OwnedGear.Wanted> wanted, int x, int w, int mx, int my) {
		dev.sbflipper.core.OwnedGear gear = SbFlipperClient.gear;
		rows.add(new Row(17, y -> {
			g.text(font, "Attributes", x, y + 4, Ui.TEXT, false);
			String b = gear.readAt("attributes") == 0 ? "Check my levels" : "Update";
			int bw = font.width(b) + 8, bx = x + w - bw;
			check(g, b, "attributes", "attributemenu", result(), bx, y + 1, mx, my);
			String read = gear.readAt("attributes") == 0 ? "levels not read yet" : gear.pagesRead("attributes") + " of " + gear.pageCount("attributes") + " pages read " + Tables.ago(System.currentTimeMillis() - gear.readAt("attributes"));
			int left = x + font.width("Attributes") + 8;
			read = FlipperScreen.ellipsizeStatic(font, read, bx - 6 - left);
			g.text(font, read, bx - 6 - font.width(read), y + 4, Ui.FAINT, false);
			g.fill(x, y + 15, x + w, y + 16, Ui.DIVIDER);
		}));
		int cols = w >= 480 ? 3 : 2, cw = (w - 4 * (cols - 1)) / cols;
		for (int i = 0; i < wanted.size(); i += cols) {
			int from = i;
			rows.add(new Row(31, y -> {
				for (int c = 0; c < cols && from + c < wanted.size(); c++) attributeCard(g, wanted.get(from + c), x + c * (cw + 4), y + 1, cw, mx, my);
			}));
		}
	}

	private void attributeCard(GuiGraphicsExtractor g, dev.sbflipper.core.OwnedGear.Wanted want, int x, int y, int w, int mx, int my) {
		dev.sbflipper.core.Recipes.Shard shard = SbFlipperClient.service.shards().get(want.attribute().toLowerCase(java.util.Locale.ROOT));
		int level = SbFlipperClient.gear.attribute(want.attribute()), max = dev.sbflipper.core.OwnedGear.MAX_LEVEL;
		boolean hov = Ui.in(mx, my, x, y, w, 28), maxed = level >= max;
		Ui.card(g, x, y, w, 28, hov ? Ui.CARD_HOVER : Ui.CARD, level < 0 ? Ui.CARD_BORDER : maxed ? Ui.OK_BORDER : level == 0 ? Ui.BAD_BORDER : Ui.ACCENT_DARK);
		if (shard != null) g.item(Icons.of(shard.id()), x + 5, y + 6);
		int tx = x + 26, tw = w - 32;
		String lv = level < 0 ? "?" : maxed ? "Max" : level + "/" + max;
		int lw = font.width(lv);
		g.text(font, FlipperScreen.ellipsizeStatic(font, want.attribute(), tw - lw - 5), tx, y + 5, shard == null ? Ui.TEXT : rarity(shard.color()), false);
		g.text(font, lv, x + w - 6 - lw, y + 5, level < 0 ? Ui.FAINT : maxed ? Ui.GREEN : level == 0 ? Ui.RED : Ui.TEXT, false);
		int part = (tw - (max - 1)) / max; // ten segments, one per level
		for (int i = 0; i < max && part > 0; i++) g.fill(tx + i * (part + 1), y + 18, tx + i * (part + 1) + part, y + 21, i < level ? (maxed ? Ui.GREEN : Ui.ACCENT_DARK) : Ui.TINT);
		if (shard == null) return;
		if (!maxed) clicks.add(new Clickable(x, y, w, 28, () -> {
			if (mc.player == null) return;
			Compat.openScreen(mc, null);
			mc.player.connection.sendCommand("bz " + shard.name() + " Shard");
		}));
		if (hov) {
			String state = level < 0 ? "Your level isn't read yet." : level == 0 ? "Not unlocked." : maxed ? "Maxed." : "Level " + level + " of " + max + ".";
			tip = textTip(want.attribute(), "From the " + shard.name() + " Shard. " + state + (want.maxed() && !maxed ? " This step wants it maxed." : "") + (maxed ? "" : " Click to look it up on the bazaar."));
		}
	}

	private static int rarity(char code) {
		return switch (code) {
			case 'a' -> 0xFF55FF55;
			case '9' -> 0xFF7F8CFF;
			case '5' -> 0xFFC46BFF;
			case '6' -> Ui.GOLD;
			case 'd' -> 0xFFFF55FF;
			default -> Ui.TEXT;
		};
	}

	/** An icon, the label, and the text cut into chips. */
	private Row extraRow(GuiGraphicsExtractor g, MoneyMethods.Extra e, int x, int w, int mx, int my) {
		String[] parts = e.text().split(", ");
		int left = 24, right = w - 4;
		List<int[]> at = new ArrayList<>();
		int cx = left, cy = 13;
		for (String p : parts) {
			int cw = Math.min(right - left, Ui.chipWidth(font, p));
			if (cx + cw > right) {
				cx = left;
				cy += 14;
			}
			at.add(new int[]{cx, cy, cw});
			cx += cw + 3;
		}
		int h = cy + 17;
		return new Row(h, y -> {
			g.item(Icons.of(EXTRA_ICONS.getOrDefault(e.label(), "SKYBLOCK_MENU")), x + 2, y + 5);
			g.text(font, e.label(), x + left, y + 3, Ui.MUTED, false);
			for (int i = 0; i < parts.length; i++) Ui.chip(g, font, FlipperScreen.ellipsizeStatic(font, parts[i], at.get(i)[2] - 8), x + at.get(i)[0], y + at.get(i)[1], Ui.TEXT, Ui.CHIP_BORDER);
			if (Ui.in(mx, my, x, y, w, h - 2)) tip = textTip(e.label(), e.text());
		});
	}

	/** Draws rows from y down to the footer, scrolled a row at a time by the mouse wheel. */
	private void drawRows(GuiGraphicsExtractor g, List<Row> rows, int x, int y, int w) {
		int room = bodyBottom() - y;
		int tail = 0, fits = 0; // how many of the last rows fit: the scroll limit
		for (int i = rows.size() - 1; i >= 0 && tail + rows.get(i).h() <= room; i--, fits++) tail += rows.get(i).h();
		textMax = Math.max(0, rows.size() - Math.max(1, fits));
		textScroll = Math.max(0, Math.min(textMax, textScroll));
		int ry = y;
		for (int i = textScroll; i < rows.size() && ry + rows.get(i).h() <= bodyBottom(); i++) {
			rows.get(i).draw().at(ry);
			ry += rows.get(i).h();
		}
		if (textMax > 0) {
			int bar = Math.max(10, room * Math.max(1, rows.size() - textMax) / rows.size());
			int by = y + (room - bar) * textScroll / textMax;
			g.fill(x + w - 2, y, x + w, y + room, Ui.CARD);
			g.fill(x + w - 2, by, x + w, by + bar, Ui.FAINT);
		}
	}

	private void drawSources(GuiGraphicsExtractor g, MoneyMethods.Result r) {
		int w = pw - 20;
		List<Line> lines = new ArrayList<>();
		lines.add(new Line("How this method is worked out", 0, Ui.TEXT));
		for (String l : wrap(r.source(), w - 8)) lines.add(new Line(l, 0, Ui.MUTED));
		if (r.note() != null) for (String l : wrap(r.note(), w - 8)) lines.add(new Line(l, 0, Ui.YELLOW));
		if (!r.sources().isEmpty()) {
			lines.add(new Line("", 0, 0));
			lines.add(new Line("Sources for this method", 0, Ui.TEXT));
			for (String s : r.sources()) bullet(lines, s, w, Ui.MUTED);
		}
		lines.add(new Line("", 0, 0));
		lines.add(new Line("All methods (data " + SbFlipperClient.service.money().updated() + ")", 0, Ui.TEXT));
		for (String s : SbFlipperClient.service.money().sources()) bullet(lines, s, w, Ui.FAINT);
		drawLines(g, lines, px + 10, bodyTop(), w);
	}

	private void bullet(List<Line> out, String text, int w, int color) {
		boolean first = true;
		for (String l : wrap(text, w - 16)) {
			out.add(new Line(first ? "\u2022 " + l : l, first ? 0 : 8, color));
			first = false;
		}
	}

	/** Draws lines from y down to the footer, scrolled by the mouse wheel, with a scroll bar when they don't all fit. */
	private void drawLines(GuiGraphicsExtractor g, List<Line> lines, int x, int y, int w) {
		int fit = Math.max(1, (bodyBottom() - y) / 10);
		textMax = Math.max(0, lines.size() - fit);
		textScroll = Math.max(0, Math.min(textMax, textScroll));
		for (int i = 0; i < fit && i + textScroll < lines.size(); i++) {
			Line l = lines.get(i + textScroll);
			if (!l.text().isEmpty()) g.text(font, FlipperScreen.ellipsizeStatic(font, l.text(), w - l.indent() - 6), x + l.indent(), y + i * 10, l.color(), false);
		}
		if (textMax > 0) {
			int h = fit * 10, bar = Math.max(8, h * fit / lines.size());
			int by = y + (h - bar) * textScroll / textMax;
			g.fill(x + w - 2, y, x + w, y + h, Ui.CARD);
			g.fill(x + w - 2, by, x + w, by + bar, Ui.FAINT);
		}
	}

	// ------------------------------------------------------------------ input

	/** Mouse wheel on Extras and Sources. */
	boolean scroll(double amount) {
		if (textMax == 0) return false;
		textScroll = Math.max(0, Math.min(textMax, textScroll - (int) Math.signum(amount) * (view == 3 ? 1 : 2)));
		return true;
	}

	boolean click(double mx, double my) {
		for (Clickable c : clicks) {
			if (Ui.in(mx, my, c.x(), c.y(), c.w(), c.h())) {
				c.action().run();
				return true;
			}
		}
		return false;
	}

	private List<String> wrap(String text, int w) {
		List<String> out = new ArrayList<>();
		if (text == null) return out;
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			String test = line.isEmpty() ? word : line + " " + word;
			if (font.width(test) > w && !line.isEmpty()) {
				out.add(line.toString());
				line = new StringBuilder(word);
			} else {
				line = new StringBuilder(test);
			}
		}
		if (!line.isEmpty()) out.add(line.toString());
		return out;
	}
}
