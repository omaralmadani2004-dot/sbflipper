package dev.sbflipper.client;

import dev.sbflipper.core.*;
import net.minecraft.client.gui.*;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

/** Layout and click tests for the v1.6 window: method cards, guide pages (Loadout / Extras / Rates / Sources), settings pills. */
public class UiTest {
	static int fails;
	static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }

	record T(int x1, int x2, int y, int h, String s) {}
	static List<T> texts = new ArrayList<>();
	static List<String> tips = new ArrayList<>();
	static List<int[]> fills = new ArrayList<>(), items = new ArrayList<>();

	static class Rec extends GuiGraphicsExtractor {
		final Font f = new Font();
		@Override public void text(Font font, String s, int x, int y, int c, boolean sh) {
			var p = pose();
			int X = Math.round(p.tx + x * p.sx), Y = Math.round(p.ty + y * p.sy);
			texts.add(new T(X, Math.round(X + f.width(s) * p.sx), Y, Math.round(8 * p.sy), s));
		}
		@Override public void text(Font font, String s, int x, int y, int c) { text(font, s, x, y, c, false); }
		@Override public void fill(int a, int b, int c, int d, int color) { var p = pose(); fills.add(new int[]{Math.round(p.tx + a * p.sx), Math.round(p.ty + b * p.sy), Math.round(p.tx + c * p.sx), Math.round(p.ty + d * p.sy)}); }
		@Override public void item(ItemStack s, int x, int y) { var p = pose(); items.add(new int[]{Math.round(p.tx + x * p.sx), Math.round(p.ty + y * p.sy), Math.round(16 * p.sx)}); }
		@Override public void setComponentTooltipForNextFrame(Font font, List<Component> l, int x, int y) { for (Component c : l) tips.add(c.getString()); }
	}

	static Object get(Object o, Class<?> c, String n) throws Exception { Field f = c.getDeclaredField(n); f.setAccessible(true); return f.get(o); }
	static Object get(Object o, String n) throws Exception { return get(o, FlipperScreen.class, n); }
	static void set(Object o, Class<?> c, String n, Object v) throws Exception { Field f = c.getDeclaredField(n); f.setAccessible(true); f.set(o, v); }
	static Method m(String n, Class<?>... t) throws Exception { Method x = FlipperScreen.class.getDeclaredMethod(n, t); x.setAccessible(true); return x; }

	static int W = 480, H = 300;

	static FlipperScreen screen(FlipperScreen.Tab tab, int w, int h) throws Exception {
		FlipperScreen s = new FlipperScreen(tab);
		set(s, net.minecraft.client.gui.screens.Screen.class, "font", new Font());
		set(s, net.minecraft.client.gui.screens.Screen.class, "minecraft", net.minecraft.client.Minecraft.getInstance());
		s.width = w; s.height = h; W = w; H = h;
		m("init").invoke(s);
		return s;
	}

	static void render(FlipperScreen s, int mx, int my) {
		texts.clear(); tips.clear(); fills.clear(); items.clear(); Icons.DRAWN.clear();
		Rec g = new Rec();
		s.extractBackground(g, mx, my, 0);
		s.extractRenderState(g, mx, my, 0);
	}

	/** Things drawn outside the window, or text drawn on top of other text. */
	static List<String> problems(FlipperScreen s) throws Exception {
		int px = (int) get(s, "ox"), py = (int) get(s, "py"), pw = (int) get(s, "ow"), ph = (int) get(s, "ph");
		List<String> out = new ArrayList<>();
		for (T t : texts) if (t.x1 < px || t.x2 > px + pw || t.y < py || t.y + t.h > py + ph) out.add("text outside: " + t);
		for (int[] f : fills) if (f[0] < px || f[2] > px + pw || f[1] < py || f[3] > py + ph) { out.add("fill outside: " + Arrays.toString(f)); break; }
		for (int[] it : items) if (it[0] < px || it[0] + it[2] > px + pw || it[1] < py || it[1] + it[2] > py + ph) out.add("item outside: " + Arrays.toString(it));
		for (int i = 0; i < texts.size(); i++) for (int j = i + 1; j < texts.size(); j++) {
			T a = texts.get(i), b = texts.get(j);
			if (a.equals(b)) continue;
			boolean vert = a.y < b.y + b.h && b.y < a.y + a.h;
			boolean hor = a.x1 < b.x2 && b.x1 < a.x2;
			if (vert && hor) out.add("overlap: '" + a.s + "' @" + a.x1 + "," + a.y + "  '" + b.s + "' @" + b.x1 + "," + b.y);
		}
		return out;
	}

	static T find(String s) {
		for (T t : texts) if (t.s.equals(s)) return t;
		return null;
	}

	static void click(FlipperScreen s, int x, int y) {
		try { s.mouseClicked(new MouseButtonEvent(x, y, 0), false); } catch (NullPointerException stubHasNoGui) { }
	}

	/** The My rate tab without and with a SkyCrypt key. */
	static void myRate() throws Exception {
		FlipperScreen.openGuide("cofl_ghost-hunting");
		GuidePage.view = 4;
		FlipperScreen s = screen(FlipperScreen.Tab.MONEY_ALL, 640, 360);
		render(s, 5, 5);
		if (find("Buy next") == null) texts.forEach(t -> System.out.println("      " + t));
		check(find("My rate") != null && find("Buy next") != null && find("/hr") != null && texts.stream().anyMatch(t -> t.s.startsWith("Players make 12.3M")), "My rate: your number, the players' average and what to buy");
		check(find("Save") != null && find("Get a key") != null && find("Update") == null, "without a key: a box for one, and it still works");
		check(texts.stream().anyMatch(t -> t.s.startsWith("~")), "an estimate is marked with ~");
		T k = find("Get a key");
		click(s, k.x1 + 2, k.y + 2);
		check(SkyCrypt.SITE.equals(net.minecraft.client.gui.screens.ConfirmLinkScreen.last), "Get a key asks before opening SkyCrypt's site");
		Object guide = get(s, "guide");
		set(guide, GuidePage.class, "keyBox", new net.minecraft.client.gui.components.EditBox(new Font(), 0, 0, 10, 10, null) { @Override public String getValue() { return " my-key "; } });
		T save = find("Save");
		click(s, save.x1 + 2, save.y + 2);
		check(SbFlipperClient.config.skyCryptKey.equals("my-key") && Files.readString(SbFlipperClient.configFile).contains("my-key"), "Save keeps the key in the config");
		SkyCrypt.Profile p = new SkyCrypt.Profile("Blueberry", Set.of(), Set.of(), Map.of(), Map.of("skill_level:combat", 30.0), System.currentTimeMillis());
		SbFlipperClient.gear.readSkyCrypt(p, Set.of("EMERALD_BLADE"), Map.of("EMERALD_BLADE", Kit.PLAIN));
		s = screen(FlipperScreen.Tab.MONEY_ALL, 640, 360);
		render(s, 5, 5);
		check(find("Update") != null && find("Change key") != null && find("Save") == null && texts.stream().anyMatch(t -> t.s.startsWith("Profile from SkyCrypt")) && texts.stream().noneMatch(t -> t.s.contains("my-key")), "with a key: when it was read, never the key itself");
		check(texts.stream().anyMatch(t -> t.s.startsWith("Enchant ")), "a plain weapon: enchanting it is offered");
		check(texts.stream().anyMatch(t -> t.s.contains("Combat level 45 (you: 30)")) && problems(s).isEmpty(), "a level you still need is shown " + problems(s));
		System.out.println("   My rate:");
		texts.stream().sorted(Comparator.comparingInt((T t) -> t.y).thenComparingInt(t -> t.x1)).map(t -> "      " + t.y + "  x" + t.x1 + "  " + t.s).forEach(System.out::println);
		SbFlipperClient.config.skyCryptKey = "";
		set(null, SbFlipperClient.class, "gear", new OwnedGear(null));
		GuidePage.view = 0;
	}

	public static void main(String[] a) throws Exception {
		dev.sbflipper.core.Cofl.base = "";
		SkyCrypt.base = "http://127.0.0.1:1"; // nothing there
		Path dir = Files.createTempDirectory("ui");
		SbFlipperClient.configFile = dir.resolve("config.json");
		SbFlipperClient.config = FlipConfig.load(SbFlipperClient.configFile);
		set(null, SbFlipperClient.class, "configDir", dir);
		FlipperService svc = new FlipperService(SbFlipperClient.config, dir, new FlipperService.Listener() { public void onAhFlip(AuctionFlipper.Flip f) {} public void onNotice(String m, boolean e) {} });
		SbFlipperClient.service = svc;
		set(svc, FlipperService.class, "aiChecked", true); // no look for Ollama, whose late answer would replace the test's
		Map<String, Bazaar.Product> p = new HashMap<>();
		for (String id : List.of("CARROT_ITEM", "ROUGH_RUBY_GEM", "FLAWED_RUBY_GEM", "ROUGH_JASPER_GEM", "FLAWED_JASPER_GEM", "SHARD_JAWBUS", "SHARD_THUNDER", "SHARD_LORD_JAWBUS_EXTRA_LONG_NAME"))
			p.put(id, new Bazaar.Product(id, id.startsWith("FLAWED") ? 400 : id.startsWith("SHARD") ? 250_000 : 4, 5, 1e6, 1e6, 5, 5));
		String guides = new String(UiTest.class.getResourceAsStream("/assets/sbflipper/money_methods.json").readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		java.util.regex.Matcher book = java.util.regex.Pattern.compile("\"([A-Z][A-Za-z' -]+ [IVX]+)\"").matcher(guides);
		while (book.find()) for (String id : Kit.books(book.group(1)).stream().limit(1).toList()) p.put(id, new Bazaar.Product(id, 1000, 1100, 1e6, 1e6, 5, 5));
		Field bf = FlipperService.class.getDeclaredField("bazaar"); bf.setAccessible(true); bf.set(svc, new Bazaar(p, System.currentTimeMillis()));
		List<MoneyMethods.Result> results = svc.moneyMethods().get();
		check(results.size() == 42, "42 methods: 13 crops, 12 gems, 8 loot, shards, 8 guides (" + results.size() + ")");
		// SkyCofl's: an average on one of ours, one with a guide, one with their gear, one without gear, one out of season
		List<Cofl.Requirement> needs = List.of(new Cofl.Requirement("Heart of the Mountain tier 10", "hotm_tier", null, 10), new Cofl.Requirement("Combat level 45", "skill_level", "combat", 45));
		List<String> how = List.of("Warp to the place and walk for a while until you get to the spot where everything happens", "Kill everything you see, then sell what drops");
		List<Cofl.Task> tasks = new ArrayList<>();
		for (String[] t : new String[][]{{"carrot-farming", "Farming"}, {"ghost-hunting", "Mob Farming"}, {"their-gear", "Mining"}, {"no-gear-a-method-with-a-really-long-name-that-goes-on", "Fishing"}, {"season", "Daily"}, {"shard-hunt", "Hunting"}})
			tasks.add(new Cofl.Task(t[0], t[0].replace('-', ' '), t[1], "", "", 12_345_678, false, t[0].equals("season") ? 2 : 321, 45, "Crystal Hollows, Precursor Remnants", "ch", how,
					List.of(new Cofl.Drop("SORROW", "Sorrow", 2, 4e6, 8e6), new Cofl.Drop("VOLTA", "Volta", 2, 2e6, 4e6)), needs, !t[0].equals("season"), null));
		List<Cofl.SetupItem> kit = new ArrayList<>();
		for (String sl : List.of("helmet", "chestplate", "leggings", "boots", "necklace", "cloak", "belt", "gloves", "tool", "weapon", "pet", "talisman1", "gem1", "scroll1")) kit.add(new Cofl.SetupItem(sl, "ITEM_" + sl.toUpperCase(), "Some item for the " + sl, "It is good for this because of the stats it has"));
		List<Cofl.Setup> theirs = List.of(new Cofl.Setup("Starter gear", "baseline", 8e6, "medium", kit, List.of("https://www.youtube.com/watch?v=abc")), new Cofl.Setup("Better gear with a long name", "budget", 12e6, "low", kit, List.of()), new Cofl.Setup("Top", "endgame", Double.NaN, "low", kit, List.of()));
		// into the service itself, so a refresh keeps them; the address answers nothing and the long pause means it isn't asked
		Cofl.base = "http://127.0.0.1:1";
		set(svc.cofl(), Cofl.class, "pausedUntil", Long.MAX_VALUE);
		set(svc.cofl(), Cofl.class, "tasks", tasks);
		@SuppressWarnings("unchecked") Map<String, List<Cofl.Setup>> loaded = (Map<String, List<Cofl.Setup>>) get(svc.cofl(), Cofl.class, "setups");
		for (Cofl.Task t : tasks) loaded.put(t.slug(), t.slug().equals("their-gear") ? theirs : List.of());
		results = svc.moneyMethods().get();
		set(null, FlipperScreen.class, "moneyResults", results);
		check(results.size() == 47, "5 more from SkyCofl (" + results.size() + ")");

		FlipperScreen.Tab[] money = {FlipperScreen.Tab.MONEY_ALL, FlipperScreen.Tab.MONEY_FARMING, FlipperScreen.Tab.MONEY_MINING, FlipperScreen.Tab.MONEY_COMBAT, FlipperScreen.Tab.MONEY_HUNTING, FlipperScreen.Tab.MONEY_OTHER};
		int[][] sizes = {{640, 360}, {576, 240}, {960, 540}, {480, 300}, {480, 240}, {427, 240}, {360, 300}};
		int bad = 0;
		Map<FlipperScreen.Tab, Integer> counts = new EnumMap<>(FlipperScreen.Tab.class);
		for (int[] sz : sizes) {
			for (FlipperScreen.Tab tab : money) {
				FlipperScreen.moneyDetail = null;
				FlipperScreen s = screen(tab, sz[0], sz[1]);
				m("setTable", Tables.Table.class).invoke(s, Tables.money(results, tab, true));
				render(s, sz[0] / 2, 100);
				List<String> pr = problems(s);
				counts.put(tab, ((Tables.Table) get(s, "table")).rows().size());
				if (!pr.isEmpty()) { bad++; System.out.println("!! " + sz[0] + "x" + sz[1] + " " + tab + ": " + pr.subList(0, Math.min(4, pr.size()))); }
				if (sz[0] == 480 && sz[1] == 300 && tab == FlipperScreen.Tab.MONEY_COMBAT) {
					System.out.println("   Combat cards:");
					texts.stream().filter(t -> t.y > 60 && t.y < 200).map(t -> "      " + t.y + "  " + t.s).limit(16).forEach(System.out::println);
				}
			}
		}
		check(bad == 0, "method cards fit with no overlapping text at every size, with and without the sidebar");
		check(counts.get(FlipperScreen.Tab.MONEY_COMBAT) == 12 && counts.get(FlipperScreen.Tab.MONEY_HUNTING) == 2 && counts.get(FlipperScreen.Tab.MONEY_OTHER) == 5,
				"Combat tab: 6 slayers, Diana, Kuudra, 2 dungeons, mob drops, ghosts; Hunting: shards and one tracked; Fishing+: lava, hotspot, fig, 2 tracked " + counts);

		// rank by: Max, then name
		FlipperScreen.moneyDetail = null;
		FlipperScreen cards = screen(FlipperScreen.Tab.MONEY_ALL, 480, 300);
		m("setTable", Tables.Table.class).invoke(cards, Tables.money(results, FlipperScreen.Tab.MONEY_ALL, true));
		render(cards, 0, 0);
		T rank = texts.stream().filter(t -> t.s.startsWith("Rank by")).findFirst().orElse(null);
		check(rank != null && rank.s.equals("Rank by: Average"), "cards rank by what players make by default");
		click(cards, rank.x1 + 2, rank.y + 2);
		render(cards, 0, 0);
		check(find("Rank by: Name") != null, "clicking Rank by switches to Name");
		for (int i = 0; i < 4; i++) {
			T again = texts.stream().filter(t -> t.s.startsWith("Rank by")).findFirst().orElseThrow();
			click(cards, again.x1 + 2, again.y + 2);
			render(cards, 0, 0);
		}
		check(find("Rank by: Max") != null, "then through the gear levels to Max");

		// clicking a card opens its guide
		int content = (int) get(cards, "content"), px = (int) get(cards, "px");
		String firstKey = ((Tables.Table) get(cards, "table")).rows().get(0).key();
		click(cards, px + 30, content + 14 + 10);
		check(firstKey.equals(FlipperScreen.moneyDetail), "clicking a card opens its guide (" + firstKey + ")");

		// every guide, every view, two window sizes
		int guideBad = 0;
		for (int[] sz : new int[][]{{640, 360}, {480, 300}, {427, 240}}) {
			for (MoneyMethods.Result r : results) {
				for (int v = 0; v < GuidePage.VIEWS.length; v++) for (int stp = 0; stp < (r.guide() == null ? 1 : r.guide().steps().size()); stp++) {
					SbFlipperClient.config.skyCryptKey = stp % 2 == 0 ? "" : "k";
					FlipperScreen.openGuide(r.id());
					GuidePage.view = v;
					GuidePage.stepIndex = stp;
					FlipperScreen d = screen(FlipperScreen.Tab.MONEY_ALL, sz[0], sz[1]);
					for (String slot : v == 0 ? List.of("helmet", "boots", "pet", "hotbar1", "hotbar4") : List.of("helmet")) {
						GuidePage.selectedSlot = slot;
						render(d, 5, 5);
						List<String> pr = problems(d);
						if (!pr.isEmpty()) { guideBad++; System.out.println("!! " + sz[0] + "x" + sz[1] + " " + r.id() + " " + GuidePage.VIEWS[v] + " step " + (stp + 1) + " " + slot + ": " + pr.subList(0, Math.min(3, pr.size()))); }
					}
				}
			}
		}
		check(guideBad == 0, "all 47 guide pages fit, every step, in Loadout, Extras, Rates, My rate and Sources, at 640x360, 480x300 and 427x240");
		SbFlipperClient.config.skyCryptKey = "";
		myRate();

		FlipperScreen.openGuide("hotspot_fishing"); // nobody has published an Early rate
		GuidePage.stepIndex = 0;
		render(screen(FlipperScreen.Tab.MONEY_ALL, 480, 300), 5, 5);
		check(find("Early: no rate known") != null && texts.stream().noneMatch(t -> t.s.contains("70M")), "a step without a rate says so, not the Max rate");
		GuidePage.stepIndex = -1;

		// Diana loadout, like the SBO guide
		FlipperScreen.openGuide("diana");
		FlipperScreen d = screen(FlipperScreen.Tab.MONEY_ALL, 480, 300);
		render(d, 5, 5);
		System.out.println("   Diana loadout:");
		texts.stream().sorted(Comparator.comparingInt((T t) -> t.y).thenComparingInt(t -> t.x1)).map(t -> "      " + t.y + "  x" + t.x1 + "  " + t.s).forEach(System.out::println);
		check(find("ARMOR") != null && find("EQUIPMENT") != null && find("PETS") != null && find("HOTBAR") != null, "loadout has ARMOR / EQUIPMENT / PETS / HOTBAR");
		check(find("Step 1") != null && find("Step 4") != null && texts.stream().anyMatch(t -> t.s.equals("Goal")), "steps 1-4 and a Goal line");
		check(find("Missing") != null, "a gear item you don't have shows Missing");
		check(items.size() >= 10, "slot icons drawn (" + items.size() + ")");
		check(texts.stream().anyMatch(t -> t.s.contains("worldcraft_uwu")), "credit line for the Diana guide");

		// owning the selected item flips it to Owned, and the slot's step moves on
		MoneyMethods.Result diana = results.stream().filter(r -> r.id().equals("diana")).findFirst().orElseThrow();
		MoneyMethods.Step s1 = diana.guide().steps().get(0);
		for (MoneyMethods.GearItem it : s1.items()) if (!it.slot().startsWith("pet") && !List.of("necklace", "cloak", "belt", "gloves").contains(it.slot())) Icons.OWNED.add(it.id());
		GuidePage.stepIndex = 0;
		MoneyMethods.GearItem known = s1.items().stream().filter(it -> Icons.OWNED.contains(it.id())).findFirst().orElseThrow();
		GuidePage.selectedSlot = known.slot();
		render(d, 5, 5);
		check(find("Owned") != null, "owned item shows Owned (" + known.id() + ")");
		check(texts.stream().anyMatch(t -> t.s.startsWith("Items")) , "Items x of y count shown");
		GuidePage.stepIndex = -1;
		GuidePage.selectedSlot = null;
		render(d, 5, 5);
		Object gp = get(d, "guide");
		String lvl2 = diana.guide().steps().get(1).level();
		check(texts.stream().anyMatch(t -> t.s.startsWith(lvl2 + ":")) && texts.stream().anyMatch(t -> t.s.startsWith("Step 1 ")), "with step 1's gear owned the page opens on step 2 and step 1 is ticked");

		// clicking Step 3 selects it
		T step3 = texts.stream().filter(t -> t.s.startsWith("Step 3")).findFirst().orElse(null);
		click(d, step3.x1 + 2, step3.y + 2);
		check(GuidePage.stepIndex == 2, "clicking Step 3 selects it");
		// clicking a slot selects it
		GuidePage.selectedSlot = null;
		render(d, 5, 5);
		T armor = find("ARMOR");
		click(d, armor.x1 + 4, armor.y + 10 + 21 + 5); // second armor slot
		check("chestplate".equals(GuidePage.selectedSlot), "clicking a slot selects it (" + GuidePage.selectedSlot + ")");
		// long enchant lists: "+N" on the card, all of them in the tooltip
		GuidePage.stepIndex = 3;
		GuidePage.selectedSlot = "hotbar1";
		render(d, 5, 5);
		check(texts.stream().anyMatch(t -> t.s.matches("\\+\\d+")), "enchants that don't fit are counted on the card");
		T ench = find("Enchants");
		render(d, ench.x1, ench.y);
		String all = String.join(" ", tips);
		MoneyMethods.GearItem blade = diana.guide().steps().get(3).items().stream().filter(it -> it.slot().equals("hotbar1")).findFirst().orElseThrow();
		check(blade.enchants().stream().allMatch(e -> all.replaceAll("\\s+", " ").contains(e)) && all.contains("Withered reforge"), "hovering the card lists every enchant and upgrade");
		// Extras
		T extras = find("Extras");
		click(d, extras.x1 + 2, extras.y + 2);
		check(GuidePage.view == 3, "clicking Extras switches the view");
		render(d, 5, 5);
		check(find("Accessory power") != null && find("Attributes") != null, "Extras shows power and attributes");
		// menus read: attribute levels, pets and equipment
		OwnedGear gear = SbFlipperClient.gear;
		check(find("Check my levels") != null && texts.stream().filter(t -> t.s.equals("?")).count() >= 2, "attribute levels unknown until the menu is read");
		gear.read("(1/2) Attribute Menu", List.of(new OwnedGear.Seen("", "", "Mythological Ruler X", List.of()), new OwnedGear.Seen("", "", "Mythological Fortune III", List.of())), Set.of("mythological ruler", "mythological fortune"), System.currentTimeMillis());
		GuidePage.stepIndex = 0;
		render(d, 5, 5);
		check(find("Max") != null && find("3/10") != null && texts.stream().anyMatch(t -> t.s.startsWith("1 of 2 pages")) && problems(d).isEmpty(), "levels and pages read show on the cards " + problems(d));
		GuidePage.view = 0;
		MoneyMethods.GearItem pet = s1.items().stream().filter(it -> it.slot().equals("pet")).findFirst().orElseThrow();
		GuidePage.selectedSlot = "pet";
		FlipperScreen lo = screen(FlipperScreen.Tab.MONEY_ALL, 640, 360);
		render(lo, 5, 5);
		check(find("Not checked") != null && find("Pets") != null && find("Equipment") != null, "pets unknown before the Pets menu is read, with buttons to check");
		gear.read("Pets", List.of(new OwnedGear.Seen("x", "", "x", List.of())), Set.of(), 1);
		render(lo, 5, 5);
		check(find("Missing") != null, "pets read without it: Missing");
		gear.read("Pets", List.of(new OwnedGear.Seen("PET", "{\"type\":\"" + pet.id().split(";")[0] + "\",\"tier\":\"MYTHIC\"}", "x", List.of())), Set.of(), 2);
		render(lo, 5, 5);
		check(find("Owned") != null, "pets read with it: Owned (" + pet.id() + ")");
		GuidePage.selectedSlot = null;
		// sidebar
		FlipperScreen.moneyDetail = null;
		FlipperScreen sb = screen(FlipperScreen.Tab.AUCTIONS, 640, 360);
		render(sb, 5, 5);
		check(find("Flipping") != null && find("Money making") != null && find("Bazaar") != null && find("Farming") != null && find("Money Making") == null, "wide window: one sidebar with both groups");
		FlipperScreen.openGuide("diana");
		GuidePage.view = 2;
		FlipperScreen src = screen(FlipperScreen.Tab.MONEY_ALL, 427, 240);
		render(src, 5, 5);
		check(texts.stream().noneMatch(t -> t.s.contains("farming-weight")), "a long Sources page is cut at the footer");
		for (int i = 0; i < 20; i++) src.mouseScrolled(100, 150, 0, -1);
		render(src, 5, 5);
		check(texts.stream().anyMatch(t -> t.s.contains("farming-weight")) && problems(src).isEmpty(), "the mouse wheel scrolls to the end of it");
		GuidePage.view = 0;
		// sub-tab click
		render(d, 5, 5);
		T rates = find("Rates");
		click(d, rates.x1 + 2, rates.y + 2);
		check(GuidePage.view == 1, "clicking Rates switches the view");

		// Rates for a slayer: pace + magic find boxes; your pace adds a row
		FlipperScreen.openGuide("slayer_revenant");
		GuidePage.view = 1;
		SbFlipperClient.config.myPace.put("slayer_revenant", 25.0);
		SbFlipperClient.config.myMagicFind = 200;
		FlipperScreen rv = screen(FlipperScreen.Tab.MONEY_ALL, 480, 300);
		render(rv, 5, 5);
		Object guide = get(rv, "guide");
		check(get(guide, GuidePage.class, "boxA") != null && get(guide, GuidePage.class, "boxB") != null, "slayer Rates has pace and magic-find boxes");
		check(find("Your stats:") != null && find("Read tab list") != null, "'Your stats' row and Read tab list button");
		check(find("Your stats") != null, "your pace adds a 'Your stats' rate row");
		System.out.println("   Revenant rates:");
		texts.stream().filter(t -> t.y > 80 && t.y < 260).sorted(Comparator.comparingInt((T t) -> t.y).thenComparingInt(t -> t.x1)).map(t -> "      " + t.y + "  " + t.s).forEach(System.out::println);

		// shards: per-shard prices until you enter shards/hr
		FlipperScreen.openGuide("hunting_shards");
		GuidePage.view = 1;
		FlipperScreen sh = screen(FlipperScreen.Tab.MONEY_ALL, 480, 300);
		render(sh, 5, 5);
		check(find("Price") != null, "hunting shows shard prices with no shards/hr set");
		SbFlipperClient.config.myShardsPerHour = 40;
		render(sh, 5, 5);
		texts.stream().filter(t -> t.y > 100 && t.y < 160).forEach(t -> System.out.println("      shard " + t.y + " " + t.s));
		check(find("Coins/hr") != null && texts.stream().anyMatch(t -> t.s.startsWith("9.") || t.s.startsWith("10")), "40 shards/hr x ~250k = ~10M/hr");

		// settings pills toggle
		FlipperScreen.moneyDetail = null;
		FlipperScreen st = screen(FlipperScreen.Tab.SETTINGS, 480, 300);
		render(st, 5, 5);
		check(problems(st).isEmpty(), "settings fit: " + problems(st));
		boolean before = SbFlipperClient.config.hideSpikes;
		T hs = find("Hide price spikes");
		@SuppressWarnings("unchecked") List<Ui.Pill> pills = (List<Ui.Pill>) get(st, "pills");
		Ui.Pill pill = pills.stream().filter(pp -> pp.y == hs.y - 4 && pp.x > hs.x1).findFirst().orElse(null);
		if (pill == null) pill = pills.stream().filter(pp -> Math.abs(pp.y - hs.y) < 8 && pp.x > hs.x1).findFirst().orElse(null);
		click(st, pill.x + 3, pill.y + 3);
		check(SbFlipperClient.config.hideSpikes != before, "clicking a setting pill toggles it");

		// flipping tabs still fit
		int flipBad = 0;
		for (FlipperScreen.Tab tab : FlipperScreen.Tab.values()) {
			if (tab.isMoney()) continue;
			for (int[] sz : sizes) {
				FlipperScreen fs = screen(tab, sz[0], sz[1]);
				if (tab.isFlips()) {
					List<Tables.Row> rows = new ArrayList<>();
					for (int i = 0; i < 30; i++) rows.add(new Tables.Row("Item number " + i, i == 0 ? "SPIKE" : null, Tables.RED,
							List.of(new Tables.Cell("1.2M", 0), new Tables.Cell("2.5M", 0), new Tables.Cell("+1.3M", 0), new Tables.Cell("50%", 0), new Tables.Cell("12/d", 0)), List.of("x"), "bz x"));
					m("setTable", Tables.Table.class).invoke(fs, new Tables.Table(List.of("Item", "Price", "Value", "Profit", "%", "Speed"), rows, "none"));
				}
				render(fs, sz[0] / 2, 120);
				List<String> pr = problems(fs);
				if (!pr.isEmpty()) { flipBad++; System.out.println("!! " + sz[0] + "x" + sz[1] + " " + tab + ": " + pr.subList(0, Math.min(3, pr.size()))); }
			}
		}
		check(flipBad == 0, "flipping tabs and settings fit at every size");

		// auction filters
		FlipConfig fc = SbFlipperClient.config;
		for (int[] sz : new int[][]{{480, 300}, {320, 240}}) {
			fc.ahType = "ALL";
			FlipperScreen ah = screen(FlipperScreen.Tab.AUCTIONS, sz[0], sz[1]);
			set(ah, FlipperScreen.class, "scan", new AuctionFlipper.Scan(List.of(), Map.of(AuctionFlipper.Reason.BUDGET, 32, AuctionFlipper.Reason.HIDDEN, 2), Map.of()));
			m("setTable", Tables.Table.class).invoke(ah, new Tables.Table(List.of("Item"), List.of(), "none"));
			render(ah, 5, 5);
			check(problems(ah).isEmpty(), "auction filters fit at " + sz[0] + "x" + sz[1] + " " + problems(ah));
			T special = find("Special");
			if (sz[0] == 480) {
				check(special != null && texts.stream().anyMatch(t -> t.s.startsWith("+32 over")), "kind chips and the hidden note show");
				click(ah, special.x1 + 2, special.y + 2);
				check(fc.ahType.equals("SPECIAL") && Files.readString(SbFlipperClient.configFile).contains("SPECIAL"), "clicking Special picks and saves it");
			} else {
				T type = find("Type: All");
				check(type != null, "narrow window: one Type button");
				click(ah, type.x1 + 2, type.y + 2);
				check(fc.ahType.equals("WEAPONS"), "click: next kind");
				try { ah.mouseClicked(new MouseButtonEvent(type.x1 + 2, type.y + 2, 1), false); } catch (NullPointerException stubHasNoGui) { }
				check(fc.ahType.equals("ALL"), "right-click: previous kind");
			}
		}

		// AI tab: Ollama off, no models, with an answer
		for (int[] sz : new int[][]{{480, 300}, {480, 240}, {320, 240}}) {
			set(svc, FlipperService.class, "aiChecked", true);
			for (List<String> models : Arrays.asList(null, List.<String>of())) {
				set(svc, FlipperService.class, "aiModels", models);
				FlipperScreen c1 = screen(FlipperScreen.Tab.AI, sz[0], sz[1]);
				render(c1, 5, 5);
				check(problems(c1).isEmpty() && find("Check again") != null && find("Analyse market") == null && texts.stream().anyMatch(t -> t.s.contains(models == null ? "Needs Ollama" : "no model")), "says what's missing, models " + models + " " + problems(c1));
			}
			set(svc, FlipperService.class, "aiModels", List.of("llama3.1:8b", "a-model-with-a-really-long-name:14b-instruct-q4"));
			SbFlipperClient.config.aiModel = "a-model-with-a-really-long-name:14b-instruct-q4";
			MarketAdvisor.Candidate cand = new MarketAdvisor.Candidate("method-1", "method", "Pest farming", Double.NaN, Double.NaN, null, "pest", null);
			set(svc, FlipperService.class, "advice", new MarketAdvisor.Advice("A fairly long summary that has to wrap over more than one line in the window, and even past the second line when it is this long or longer than this.",
					List.of(new MarketAdvisor.Pick(cand, "Because of reasons that are long enough to wrap over two lines in the tooltip")), "a-model-with-a-really-long-name:14b-instruct-q4", System.currentTimeMillis()));
			FlipperScreen c2 = screen(FlipperScreen.Tab.AI, sz[0], sz[1]);
			for (long end = System.currentTimeMillis() + 5000; (get(c2, "table") == null || ((Tables.Table) get(c2, "table")).rows().isEmpty()) && System.currentTimeMillis() < end; ) Thread.sleep(5); // filled from another thread
			render(c2, 5, 5);
			check(problems(c2).isEmpty() && find("Analyse market") != null && texts.stream().anyMatch(t -> t.s.startsWith("Pest")), "AI picks fit at " + sz[0] + "x" + sz[1] + " " + problems(c2) + (find("Analyse market") != null && texts.stream().anyMatch(t -> t.s.startsWith("Pest")) ? "" : " " + texts.stream().map(T::s).toList()));
			FlipperScreen.moneyDetail = null;
			click(c2, 60, (int) get(c2, "listTop") + 4);
			check("pest".equals(FlipperScreen.moneyDetail), "clicking a method pick opens its guide");
			FlipperScreen.moneyDetail = null;
		}

		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}
}
