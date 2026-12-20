package dev.sbflipper.core;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Filters for the Auctions list: what kind of item, its rarity, and whether it carries upgrades. */
public final class AhFilter {
	private AhFilter() {}

	/** Item kinds. An item has one kind, and can be SPECIAL as well (a shiny Hyperion is a weapon and special). */
	public enum Type {
		ALL("All", "All", "Every kind of item"),
		WEAPONS("Weapons", "Weapons", "Swords, bows, wands and other weapons"),
		ARMOR("Armor", "Armor", "Helmets, chestplates, leggings and boots"),
		EQUIPMENT("Equipment", "Equip", "Necklaces, cloaks, belts, gloves and bracelets"),
		ACCESSORIES("Accessories", "Talis", "Talismans, rings, artifacts and relics"),
		PETS("Pets", "Pets", "Pets, with or without a skin"),
		TOOLS("Tools", "Tools", "Drills, pickaxes, axes, hoes, rods, vacuums and rod or drill parts"),
		BOOKS("Books", "Books", "Enchanted books"),
		COSMETICS("Cosmetics", "Cosm", "Skins, dyes, runes and other cosmetics (shown even if Hide cosmetics is on)"),
		SPECIAL("Special", "Special", "Shiny, skinned or dyed items, Special rarity, and collectibles: cakes, party hats, Abicases, high Midas bids"),
		OTHER("Other", "Other", "Everything that fits nowhere else");

		public final String label, chip, help;

		/** @param chip short label for the filter row */
		Type(String label, String chip, String help) {
			this.label = label;
			this.chip = chip;
			this.help = help;
		}
	}

	public enum State {
		ANY("Clean + upg", "Clean and upgraded items"),
		CLEAN("Clean", "Only items whose value has no upgrades in it: the easiest to resell"),
		UPGRADED("Upgraded", "Only items with upgrades that count towards the value");

		public final String label, help;

		State(String label, String help) {
			this.label = label;
			this.help = help;
		}
	}

	/** Rarity filter values; "ANY" first. Hypixel's names, as in the auction's tier field. */
	public static final List<String> TIERS = List.of("ANY", "COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE", "SPECIAL", "VERY_SPECIAL");

	private static final Set<String> WEAPON = Set.of("SWORD", "LONGSWORD", "BOW", "WAND", "GAUNTLET"),
			ARMOR = Set.of("HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS"),
			EQUIP = Set.of("NECKLACE", "CLOAK", "BELT", "GLOVES", "BRACELET"),
			TOOL = Set.of("DRILL", "PICKAXE", "AXE", "SPADE", "HOE", "FARMING_TOOL", "FISHING_ROD", "FISHING_ROD_PART", "FISHING_NET", "VACUUM",
					"WATERING_CAN", "SHEARS", "CHISEL", "LASSO", "TRAP", "DEPLOYABLE", "GARDEN_CHIP"),
			COSMETIC = Set.of("COSMETIC", "PORTAL", "CARNIVAL_MASK");

	/** Key parts that make an item a collectible variant (see ItemNbt.buildKey). */
	private static final String[] SPECIAL_KEYS = {":shiny", ":skin=", ":new_years_cake=", ":yearObtained=", ":year=", ":party_hat_color=",
			":party_hat_emoji=", ":model=", ":handles_found=", ":bid="};

	public static Set<Type> typesOf(AuctionIndex.Listing l, Map<String, String> categories) {
		String id = l.id() == null ? "" : l.id().toUpperCase(Locale.ROOT), key = l.key() == null ? "" : l.key();
		Type kind = kind(id, categories == null ? null : categories.get(l.id()));
		EnumSet<Type> out = EnumSet.of(Type.ALL, kind);
		boolean special = "SPECIAL".equals(tier(l)) || "VERY_SPECIAL".equals(tier(l));
		for (String s : SPECIAL_KEYS) special |= key.contains(s);
		if (l.upgrades() != null) for (Upgrade u : l.upgrades()) special |= u.kind() == Upgrade.Kind.DYE;
		if (special && kind != Type.BOOKS) out.add(Type.SPECIAL);
		return out;
	}

	private static Type kind(String id, String category) {
		if (id.equals("PET")) return Type.PETS;
		if (id.startsWith("ENCHANTED_BOOK")) return Type.BOOKS;
		if (id.equals("RUNE") || id.equals("UNIQUE_RUNE") || id.startsWith("PET_SKIN") || id.startsWith("DYE_") || id.contains("_SKIN")) return Type.COSMETICS;
		if (category == null) return Type.OTHER;
		if (category.equals("ACCESSORY")) return Type.ACCESSORIES;
		if (WEAPON.contains(category)) return Type.WEAPONS;
		if (ARMOR.contains(category)) return Type.ARMOR;
		if (EQUIP.contains(category)) return Type.EQUIPMENT;
		if (TOOL.contains(category)) return Type.TOOLS;
		if (COSMETIC.contains(category)) return Type.COSMETICS;
		return Type.OTHER;
	}

	/** The auction's rarity in Hypixel's form ("VERY SPECIAL" and "VERY_SPECIAL" both occur). */
	static String tier(AuctionIndex.Listing l) {
		return l.tier() == null ? "" : l.tier().toUpperCase(Locale.ROOT).replace(' ', '_');
	}

	public static Type type(String saved) {
		try {
			return Type.valueOf(saved);
		} catch (IllegalArgumentException | NullPointerException e) {
			return Type.ALL;
		}
	}

	public static State state(String saved) {
		try {
			return State.valueOf(saved);
		} catch (IllegalArgumentException | NullPointerException e) {
			return State.ANY;
		}
	}
}
