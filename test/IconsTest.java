package dev.sbflipper.core;

import com.google.gson.JsonParser;

/** Which picture an item gets: the NEU repo's data, Hypixel's item list and the old ids both still use. */
public class IconsTest {
	static int failed;

	static void check(String what, Object got, Object want) {
		boolean ok = java.util.Objects.equals(got, want);
		System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got " + got + ", want " + want));
		if (!ok) failed++;
	}

	public static void main(String[] a) throws Exception {
		check("head", LegacyItems.modern("minecraft:skull", 3), "minecraft:player_head");
		check("wither skull", LegacyItems.modern("minecraft:skull", 1), "minecraft:wither_skeleton_skull");
		check("Hypixel's head material", LegacyItems.modern("SKULL_ITEM", 3), "minecraft:player_head");
		check("lapis", LegacyItems.modern("INK_SACK", 4), "minecraft:lapis_lazuli");
		check("glass pane colour", LegacyItems.modern("STAINED_GLASS_PANE", 15), "minecraft:black_stained_glass_pane");
		check("gold sword", LegacyItems.modern("GOLD_SWORD", 0), "minecraft:golden_sword");
		check("wood spade", LegacyItems.modern("WOOD_SPADE", 0), "minecraft:wooden_shovel");
		check("iron spade", LegacyItems.modern("IRON_SPADE", 0), "minecraft:iron_shovel");
		check("unknown damage", LegacyItems.modern("INK_SACK", 99), "minecraft:ink_sac");
		check("unchanged", LegacyItems.modern("minecraft:paper", 0), "minecraft:paper");

		HypixelItems it = HypixelItems.parse(JsonParser.parseString("""
				{"items":[
				{"id":"MANDRAA","name":"Mandraa","material":"PAPER","item_model":"hypixel_skyblock:item/power_stones/mandraa"},
				{"id":"A_HEAD","name":"A Head","material":"SKULL_ITEM","durability":3,"skin":{"value":"abc","signature":"x"}},
				{"id":"RED_BOOTS","name":"Red Boots","material":"LEATHER_BOOTS","color":"139,0,16","glowing":true},
				{"id":"ODD","name":"Odd","material":"LEATHER_BOOTS","color":"a,b,c"}]}""").getAsJsonObject());
		check("official model", it.icons.get("MANDRAA").packModel(), "hypixel_skyblock:item/power_stones/mandraa");
		check("its plain item without the pack", it.icons.get("MANDRAA").model(), "minecraft:paper");
		check("head texture", it.icons.get("A_HEAD").texture(), "abc");
		check("leather colour", it.icons.get("RED_BOOTS").color(), 0x8B0010);
		check("a bad colour skips the icon only", it.names.get("ODD"), "Odd");

		java.util.Map<String, Recipes.Icon> icons = new java.util.HashMap<>();
		Recipes.parseExtras(JsonParser.parseString("""
				{"internalname":"X","itemid":"minecraft:skull","damage":3,"nbttag":"{ItemModel:\\"hypixel_skyblock:item/a/x\\",SkullOwner:{}}"}""").getAsJsonObject(), new java.util.HashMap<>(), icons);
		check("NEU official model", icons.get("X").packModel(), "hypixel_skyblock:item/a/x");
		check("NEU fallback item", icons.get("X").model(), "minecraft:player_head");
		if (a.length > 2) { // every real item against the game's item list: args = neu zip, Hypixel items json, file with vanilla ids
			java.util.Set<String> vanilla = new java.util.HashSet<>(java.nio.file.Files.readAllLines(java.nio.file.Path.of(a[2])));
			java.util.Map<String, Recipes.Icon> all = new java.util.TreeMap<>(HypixelItems.parse(JsonParser.parseString(java.nio.file.Files.readString(java.nio.file.Path.of(a[1]))).getAsJsonObject()).icons);
			all.putAll(Recipes.parseZip(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(a[0]))).icons);
			java.util.Map<String, String> bad = new java.util.TreeMap<>();
			all.forEach((id, i) -> { if (!vanilla.contains(i.model())) bad.put(i.model(), id); });
			System.out.println(all.size() + " items, not in the game: " + bad);
			check("every item has a real base item", bad.size(), 0);
		}
		System.exit(failed == 0 ? 0 : 1);
	}
}
