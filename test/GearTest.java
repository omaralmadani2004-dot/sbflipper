package dev.sbflipper.core;

import java.nio.file.*;
import java.util.*;

/** Menus read into gear.json: pets, equipment, pages, attributes, profiles. Arg: the NEU repo zip (optional). */
public class GearTest {
	static int passed, failed;
	static void check(boolean ok, String what) { if (ok) passed++; else { failed++; System.out.println("FAIL " + what); } }
	static OwnedGear.Seen item(String id) { return new OwnedGear.Seen(id, "", id, List.of()); }
	static OwnedGear.Seen pet(String type, String tier, String held) { return new OwnedGear.Seen("PET", "{\"type\":\"" + type + "\",\"tier\":\"" + tier + "\"" + (held == null ? "" : ",\"heldItem\":\"" + held + "\"") + "}", "x", List.of()); }
	static OwnedGear.Seen attr(String name, String... lore) { return new OwnedGear.Seen("", "", name, List.of(lore)); }

	public static void main(String[] a) throws Exception {
		Path f = Files.createTempDirectory("gear").resolve("gear.json");
		OwnedGear g = new OwnedGear(f);
		Set<String> none = Set.of(), known = Set.of("animal ruler", "nature elemental", "speed", "attack speed");
		check("pets".equals(OwnedGear.menuOf("(1/2) Pets")) && "pets".equals(OwnedGear.menuOf("Pets")) && OwnedGear.menuOf("Petshop") == null, "pets titles");
		check("equipment".equals(OwnedGear.menuOf("Your Equipment and Stats")) && "attributes".equals(OwnedGear.menuOf("(3/12) Attribute Menu")), "other titles");
		check("backpack 4".equals(OwnedGear.menuOf("Jumbo Backpack (Slot #4)")) && OwnedGear.menuOf("Auction House") == null && OwnedGear.menuOf("BIN Auction View") == null, "never the auction house");
		check(!g.checked("pets"), "nothing read yet");
		g.read("(1/2) Pets", List.of(), none, 1);
		check(g.pagesRead("pets") == 0, "an empty menu (still loading) doesn't count");
		g.read("(1/2) Pets", List.of(pet("GRIFFIN", "LEGENDARY", "FOUR_EYED_FISH")), none, 1);
		check(!g.checked("pets") && g.owns("GRIFFIN;4") && g.owns("GRIFFIN;2") && !g.owns("GRIFFIN;5") && g.owns("FOUR_EYED_FISH"), "page 1 of 2: pet, lower rarity and held item owned, not a higher rarity");
		g.read("(2/2) Pets", List.of(pet("BEE", "EPIC", null)), none, 2);
		check(g.checked("pets") && g.owns("BEE;3") && g.owns("GRIFFIN;4") && g.readAt("pets") == 2, "both pages read");
		g.read("(2/2) Pets", List.of(pet("RAT", "EPIC", null)), none, 3);
		check(!g.owns("BEE;3") && g.owns("GRIFFIN;4"), "a sold pet goes away when its page is read again");
		g.read("Pets", List.of(pet("RAT", "EPIC", null)), none, 4);
		check(!g.owns("GRIFFIN;4") && g.checked("pets"), "fewer pages: the old ones are dropped");
		g.read("Auction House", List.of(item("HYPERION")), none, 5);
		check(!g.owns("HYPERION"), "items in shops aren't yours");
		g.read("Your Equipment and Stats", List.of(item(""), item("MYTHOS_NECKLACE")), none, 5);
		check(g.owns("MYTHOS_NECKLACE") && g.checked("equipment"), "equipment");
		g.read("(1/12) Attribute Menu", List.of(attr("\u00a76Animal Ruler IV", "Syphon 3 shards to level up!"), attr("Nature Elemental", "Syphon 1 shard to unlock!"), attr("Attack Speed X", "MAX LEVEL"), attr("Next Page")), known, 6);
		check(g.attribute("Animal Ruler") == 4 && g.attribute("Nature Elemental") == 0 && g.attribute("attack speed") == 10 && g.attribute("Speed") == -1, "attribute levels");
		check(g.pagesRead("attributes") == 1 && g.pageCount("attributes") == 12 && !g.checked("attributes"), "1 of 12 pages");
		g.onChat("+2 Animal Ruler Attribute (Level 5) - 5 more to upgrade!");
		check(g.attribute("Animal Ruler") == 5, "syphon line in chat");
		int v = g.version();
		g.onTabList(List.of("Area: Hub", "Profile: Blueberry \u267b"));
		check(g.profile().equals("Blueberry") && g.owns("MYTHOS_NECKLACE") && g.version() > v, "read before the profile was known: kept for it");
		g.onChat("Your profile was changed to: Apple");
		check(g.profile().equals("Apple") && !g.owns("MYTHOS_NECKLACE") && g.attribute("Animal Ruler") == -1, "another profile starts empty");
		g.write(g.takeChanges());
		check(g.takeChanges() == null, "saved once");
		OwnedGear h = new OwnedGear(f);
		h.onTabList(List.of("Profile: Blueberry"));
		check(h.owns("MYTHOS_NECKLACE") && h.attribute("Animal Ruler") == 5, "kept after a restart");
		Files.writeString(f, "{\"profiles\":{\"X\":null}}");
		check(!new OwnedGear(f).owns("A"), "a broken file doesn't crash");
		check(OwnedGear.wanted("Undead Ruler (Zombie Soldier), Warrior or Elite (Power Dragon), all maxed").equals(List.of(new OwnedGear.Wanted("Undead Ruler", true), new OwnedGear.Wanted("Warrior", true), new OwnedGear.Wanted("Elite", true))), "guide text to attributes");
		if (a.length > 0) {
			Recipes r = Recipes.parseZip(Files.readAllBytes(Path.of(a[0])));
			Set<String> missing = new TreeSet<>();
			int n = 0;
			for (var setup : MoneyMethods.load().compute(new MoneyMethods.Pricer(null, null, null, 1.25, null, 1, k -> Double.NaN), null, null)) for (var st : setup.guide().steps()) for (var e : st.extras())
				if (e.label().equals("Attributes")) for (var w : OwnedGear.wanted(e.text())) { n++; if (!r.shards.containsKey(w.attribute().toLowerCase(Locale.ROOT))) missing.add(w.attribute()); }
			check(r.shards.size() > 150 && r.shards.get("animal ruler").name().equals("Sprawl"), "shards from the repo " + r.shards.size());
			check(missing.isEmpty(), "every attribute in the guides has a shard (" + n + "), missing " + missing);
		}
		System.out.println(passed + " passed, " + failed + " failed");
		System.exit(failed == 0 ? 0 : 1);
	}
}
