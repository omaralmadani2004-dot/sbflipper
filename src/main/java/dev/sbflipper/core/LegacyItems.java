package dev.sbflipper.core;

import java.util.Locale;
import java.util.Map;

/** Old item ids (NEU's 1.8 ids and the material names in Hypixel's item list) to today's. */
final class LegacyItems {
	private LegacyItems() {}

	private static final String[] COLORS = {"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"};
	private static final String[] DYES = {"ink_sac", "red_dye", "green_dye", "cocoa_beans", "lapis_lazuli", "purple_dye", "cyan_dye", "light_gray_dye", "gray_dye", "pink_dye", "lime_dye", "yellow_dye", "light_blue_dye", "magenta_dye", "orange_dye", "bone_meal"};
	private static final String[] WOODS = {"oak", "spruce", "birch", "jungle", "acacia", "dark_oak"};
	private static final String[] FISH = {"cod", "salmon", "tropical_fish", "pufferfish"};
	private static final String[] FLOWERS = {"poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy"};
	private static final String[] TALL = {"sunflower", "lilac", "tall_grass", "large_fern", "rose_bush", "peony"};
	private static final String[] SKULLS = {"skeleton_skull", "wither_skeleton_skull", "zombie_head", "player_head", "creeper_head"};
	private static final String[] STONES = {"stone", "granite", "polished_granite", "diorite", "polished_diorite", "andesite", "polished_andesite"};

	private static final Map<String, String> RENAMED = Map.ofEntries(
			Map.entry("deadbush", "dead_bush"), Map.entry("spawn_egg", "pig_spawn_egg"), Map.entry("monster_egg", "pig_spawn_egg"), Map.entry("monster_eggs", "infested_stone"),
			Map.entry("banner", "white_banner"), Map.entry("boat", "oak_boat"), Map.entry("mob_spawner", "spawner"), Map.entry("noteblock", "note_block"),
			Map.entry("firework_charge", "firework_star"), Map.entry("fireworks", "firework_rocket"), Map.entry("firework", "firework_rocket"),
			Map.entry("yellow_flower", "dandelion"), Map.entry("reeds", "sugar_cane"), Map.entry("melon", "melon_slice"), Map.entry("melon_block", "melon"),
			Map.entry("speckled_melon", "glistering_melon_slice"), Map.entry("cooked_fish", "cooked_cod"), Map.entry("grass", "grass_block"), Map.entry("long_grass", "short_grass"),
			Map.entry("tallgrass", "short_grass"), Map.entry("long_grass_block", "grass_block"), Map.entry("wood_button", "oak_button"), Map.entry("wooden_button", "oak_button"),
			Map.entry("trap_door", "oak_trapdoor"), Map.entry("trapdoor", "oak_trapdoor"), Map.entry("fence", "oak_fence"), Map.entry("fence_gate", "oak_fence_gate"),
			Map.entry("wood_door", "oak_door"), Map.entry("wooden_door", "oak_door"), Map.entry("sign", "oak_sign"), Map.entry("bed", "red_bed"), Map.entry("web", "cobweb"),
			Map.entry("brick_block", "bricks"), Map.entry("brick", "brick"), Map.entry("clay_brick", "brick"), Map.entry("nether_brick_item", "nether_brick"), Map.entry("netherbrick", "nether_brick"),
			Map.entry("nether_stalk", "nether_wart"), Map.entry("ender_stone", "end_stone"), Map.entry("smooth_brick", "stone_bricks"), Map.entry("stonebrick", "stone_bricks"),
			Map.entry("step", "smooth_stone_slab"), Map.entry("stone_slab", "smooth_stone_slab"), Map.entry("double_step", "smooth_stone"), Map.entry("wood_step", "oak_slab"), Map.entry("wooden_slab", "oak_slab"),
			Map.entry("empty_map", "map"), Map.entry("map", "filled_map"), Map.entry("sulphur", "gunpowder"), Map.entry("seeds", "wheat_seeds"), Map.entry("carrot_item", "carrot"), Map.entry("potato_item", "potato"),
			Map.entry("carrot_stick", "carrot_on_a_stick"), Map.entry("pork", "porkchop"), Map.entry("grilled_pork", "cooked_porkchop"), Map.entry("raw_beef", "beef"), Map.entry("raw_chicken", "chicken"),
			Map.entry("redstone_lamp_off", "redstone_lamp"), Map.entry("redstone_torch_on", "redstone_torch"), Map.entry("diode", "repeater"), Map.entry("redstone_comparator", "comparator"),
			Map.entry("piston_base", "piston"), Map.entry("piston_sticky_base", "sticky_piston"), Map.entry("workbench", "crafting_table"), Map.entry("enchantment_table", "enchanting_table"),
			Map.entry("ender_portal_frame", "end_portal_frame"), Map.entry("exp_bottle", "experience_bottle"), Map.entry("eye_of_ender", "ender_eye"), Map.entry("fireball", "fire_charge"), Map.entry("snow_ball", "snowball"),
			Map.entry("leash", "lead"), Map.entry("watch", "clock"), Map.entry("mushroom_soup", "mushroom_stew"), Map.entry("book_and_quill", "writable_book"), Map.entry("lava_bucket", "lava_bucket"),
			Map.entry("water_lily", "lily_pad"), Map.entry("waterlily", "lily_pad"), Map.entry("huge_mushroom_1", "brown_mushroom_block"), Map.entry("huge_mushroom_2", "red_mushroom_block"), Map.entry("mycel", "mycelium"),
			Map.entry("cobble_wall", "cobblestone_wall"), Map.entry("iron_fence", "iron_bars"), Map.entry("thin_glass", "glass_pane"), Map.entry("nether_fence", "nether_brick_fence"), Map.entry("quartz_ore", "nether_quartz_ore"),
			Map.entry("snow", "snow_layer"), Map.entry("snow_layer", "snow"), Map.entry("hard_clay", "terracotta"), Map.entry("hardened_clay", "terracotta"), Map.entry("storage_minecart", "chest_minecart"),
			Map.entry("powered_minecart", "furnace_minecart"), Map.entry("explosive_minecart", "tnt_minecart"), Map.entry("diamond_barding", "diamond_horse_armor"), Map.entry("gold_barding", "golden_horse_armor"),
			Map.entry("iron_barding", "iron_horse_armor"), Map.entry("rails", "rail"), Map.entry("golden_rail", "powered_rail"), Map.entry("gold_plate", "light_weighted_pressure_plate"), Map.entry("iron_plate", "heavy_weighted_pressure_plate"),
			Map.entry("stone_plate", "stone_pressure_plate"), Map.entry("wood_plate", "oak_pressure_plate"), Map.entry("wood_stairs", "oak_stairs"), Map.entry("smooth_stairs", "stone_brick_stairs"),
			Map.entry("cobblestone_stairs", "cobblestone_stairs"), Map.entry("gold_record", "music_disc_13"), Map.entry("green_record", "music_disc_cat"), Map.entry("slime_block", "slime_block"), Map.entry("bukkit_jack", "jack_o_lantern"),
			Map.entry("lit_pumpkin", "jack_o_lantern"), Map.entry("burning_furnace", "furnace"), Map.entry("glowing_redstone_ore", "redstone_ore"), Map.entry("brewing_stand_item", "brewing_stand"),
			Map.entry("cauldron_item", "cauldron"), Map.entry("flower_pot_item", "flower_pot"), Map.entry("soil", "farmland"), Map.entry("command", "command_block"), Map.entry("wood_axe", "wooden_axe"));

	/** "SKULL_ITEM" or "minecraft:skull" with its damage value to "minecraft:player_head". */
	static String modern(String id, int damage) {
		if (id == null) return null;
		String s = id.toLowerCase(Locale.ROOT).replaceFirst("^minecraft:", "");
		String m = switch (s) {
			case "skull", "skull_item" -> pick(SKULLS, damage);
			case "dye", "ink_sack" -> pick(DYES, damage);
			case "wool", "carpet", "stained_glass", "stained_glass_pane" -> pick(COLORS, damage) + "_" + s;
			case "stained_clay", "stained_hardened_clay" -> pick(COLORS, damage) + "_terracotta";
			case "fish", "raw_fish" -> pick(FISH, damage);
			case "red_flower", "red_rose" -> pick(FLOWERS, damage);
			case "double_plant" -> pick(TALL, damage);
			case "log" -> pick(WOODS, damage & 3) + "_log";
			case "log2", "log_2" -> pick(WOODS, 4 + (damage & 1)) + "_log";
			case "leaves" -> pick(WOODS, damage & 3) + "_leaves";
			case "leaves2", "leaves_2" -> pick(WOODS, 4 + (damage & 1)) + "_leaves";
			case "planks", "wood" -> pick(WOODS, damage) + "_planks";
			case "wood_step", "wooden_slab" -> pick(WOODS, damage) + "_slab";
			case "sapling" -> pick(WOODS, damage & 7) + "_sapling";
			case "stone" -> pick(STONES, damage);
			case "coal" -> damage == 1 ? "charcoal" : "coal";
			case "golden_apple" -> damage == 1 ? "enchanted_golden_apple" : "golden_apple";
			case "sponge" -> damage == 1 ? "wet_sponge" : "sponge";
			case "dirt" -> damage == 2 ? "podzol" : damage == 1 ? "coarse_dirt" : "dirt";
			case "sand" -> damage == 1 ? "red_sand" : "sand";
			case "prismarine" -> damage == 1 ? "prismarine_bricks" : damage == 2 ? "dark_prismarine" : "prismarine";
			default -> null;
		};
		if (m == null) m = RENAMED.get(s);
		if (m == null && s.matches("(gold|wood)_(sword|pickaxe|axe|spade|shovel|hoe|helmet|chestplate|leggings|boots)")) m = s.replaceFirst("^gold_", "golden_").replaceFirst("^wood_", "wooden_").replace("spade", "shovel");
		if (m == null) m = s.endsWith("_spade") ? s.replace("_spade", "_shovel") : s;
		return "minecraft:" + m;
	}

	private static String pick(String[] list, int i) {
		return list[i < 0 || i >= list.length ? 0 : i];
	}
}
