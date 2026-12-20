package dev.sbflipper.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Decodes the Hypixel API's item_bytes (base64 -> gzip -> NBT) with a tiny self-contained NBT reader,
 * so it does not depend on Minecraft's NBT classes (which change between versions), and builds a
 * "price key": items with the same key are treated as interchangeable when comparing prices.
 */
public final class ItemNbt {
	private static final Pattern PET_LEVEL = Pattern.compile("\\[Lvl (\\d+)]");

	/** Collectibles that share an item id but sell at very different prices (cake year, hat colour, phone model...). */
	private static final List<String> VARIANT_FIELDS = List.of("new_years_cake", "yearObtained", "year",
			"party_hat_color", "party_hat_emoji", "model", "handles_found");

	private ItemNbt() {}

	// ------------------------------------------------------------------ NBT reader

	public static Map<String, Object> readGzippedBase64(String b64) throws IOException {
		byte[] raw = Base64.getDecoder().decode(b64.trim());
		try (DataInputStream in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(raw)))) {
			int type = in.readUnsignedByte();
			if (type != 10) throw new IOException("Root tag is not a compound: " + type);
			in.readUTF(); // root name, usually empty
			return readCompound(in, 0);
		}
	}

	private static Map<String, Object> readCompound(DataInputStream in, int depth) throws IOException {
		Map<String, Object> map = new LinkedHashMap<>();
		while (true) {
			int type = in.readUnsignedByte();
			if (type == 0) return map;
			String name = in.readUTF();
			map.put(name, readPayload(in, type, depth + 1));
		}
	}

	private static Object readPayload(DataInputStream in, int type, int depth) throws IOException {
		if (depth > 64) throw new IOException("NBT nested too deep");
		switch (type) {
			case 1: return in.readByte();
			case 2: return in.readShort();
			case 3: return in.readInt();
			case 4: return in.readLong();
			case 5: return in.readFloat();
			case 6: return in.readDouble();
			case 7: {
				byte[] b = new byte[checkLen(in.readInt())];
				in.readFully(b);
				return b;
			}
			case 8: return in.readUTF();
			case 9: {
				int elemType = in.readUnsignedByte();
				int len = checkLen(in.readInt());
				List<Object> list = new ArrayList<>(len);
				for (int i = 0; i < len; i++) list.add(readPayload(in, elemType, depth + 1));
				return list;
			}
			case 10: return readCompound(in, depth);
			case 11: {
				int[] a = new int[checkLen(in.readInt())];
				for (int i = 0; i < a.length; i++) a[i] = in.readInt();
				return a;
			}
			case 12: {
				long[] a = new long[checkLen(in.readInt())];
				for (int i = 0; i < a.length; i++) a[i] = in.readLong();
				return a;
			}
			default: throw new IOException("Unknown NBT tag type " + type);
		}
	}

	private static int checkLen(int len) throws IOException {
		if (len < 0 || len > 1_000_000) throw new IOException("Bad NBT length " + len);
		return len;
	}

	// ------------------------------------------------------------------ item info

	/** What the flippers need to know about one listed item. {@code key} is the "clean" identity. */
	public record ItemInfo(String key, String id, int count, List<Upgrade> upgrades) {}

	/**
	 * @param itemBytes the auction's item_bytes string
	 * @param itemName  the auction's item_name (used for pet levels); null to read it from the NBT
	 * @return info, or null if the item can't be priced reliably (e.g. multi-enchant books)
	 */
	public static ItemInfo describe(String itemBytes, String itemName) {
		try {
			Map<String, Object> root = readGzippedBase64(itemBytes);
			Map<String, Object> item = firstItem(root);
			if (item == null) return null;
			Map<String, Object> extra = customData(item);
			if (extra == null) return null;
			Object idObj = extra.get("id");
			if (!(idObj instanceof String id)) return null;
			int count = intOf(item.get("Count"), intOf(item.get("count"), 1));
			if (itemName == null) itemName = displayName(item);
			JsonObject petInfo = null;
			if (extra.get("petInfo") instanceof String json) petInfo = JsonParser.parseString(json).getAsJsonObject();
			String key = buildKey(id, extra, petInfo, itemName, count);
			if (key == null) return null;
			return new ItemInfo(key, id, count, upgrades(id, extra, petInfo));
		} catch (Exception e) {
			return null;
		}
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> firstItem(Map<String, Object> root) {
		Object i = root.get("i");
		if (i instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map) {
			return (Map<String, Object>) list.get(0);
		}
		// Some payloads may be a single item compound
		if (root.containsKey("tag") || root.containsKey("components")) return root;
		return null;
	}

	/** Legacy tag.display.Name (ended auctions have no item_name field, but pet levels live in the name). */
	private static String displayName(Map<String, Object> item) {
		if (item.get("tag") instanceof Map<?, ?> t && t.get("display") instanceof Map<?, ?> d && d.get("Name") instanceof String n) {
			return Fmt.stripColor(n);
		}
		return null;
	}

	/** Hypixel's custom data: legacy tag.ExtraAttributes, or modern components."minecraft:custom_data". */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> customData(Map<String, Object> item) {
		Object tag = item.get("tag");
		if (tag instanceof Map<?, ?> t && t.get("ExtraAttributes") instanceof Map<?, ?> ea) {
			return (Map<String, Object>) ea;
		}
		Object comps = item.get("components");
		if (comps instanceof Map<?, ?> c) {
			Object cd = c.get("minecraft:custom_data");
			if (cd == null) cd = c.get("custom_data");
			if (cd instanceof Map<?, ?> m) return (Map<String, Object>) m;
		}
		return null;
	}

	/**
	 * The clean identity of an item: things that make it a different market (pet level, attributes, skins,
	 * shiny, stack size). Removable/priceable upgrades (stars, enchants, books, gems...) are NOT part of
	 * the key; they're valued separately and added on top of the clean base price.
	 */
	static String buildKey(String id, Map<String, Object> extra, JsonObject petInfo, String itemName, int count) {
		StringBuilder key = new StringBuilder(id);
		switch (id) {
			case "PET" -> {
				if (petInfo == null) return null;
				String type = str(petInfo.get("type"));
				String tier = str(petInfo.get("tier"));
				if (type == null || tier == null) return null;
				int level = 1;
				if (itemName != null) {
					Matcher m = PET_LEVEL.matcher(itemName);
					if (m.find()) level = Integer.parseInt(m.group(1));
				}
				// Price mostly depends on max level vs not, so bucket the level.
				String bucket = level >= 200 ? "200" : level >= 100 ? "100" : "low";
				key.setLength(0);
				key.append("PET:").append(type).append(':').append(tier).append(':').append(bucket);
				JsonElement candy = petInfo.get("candyUsed");
				if (candy != null && !candy.isJsonNull() && candy.getAsInt() > 0) key.append(":candied");
				String skin = str(petInfo.get("skin"));
				if (skin != null) key.append(":skin=").append(skin);
				return key.toString();
			}
			case "ENCHANTED_BOOK" -> {
				Map<?, ?> ench = mapOf(extra.get("enchantments"));
				if (ench == null || ench.size() != 1) return null; // multi-enchant books are priced per enchant, skip
				Map.Entry<?, ?> e = ench.entrySet().iterator().next();
				return "ENCHANTED_BOOK:" + e.getKey() + ":" + intOf(e.getValue(), 0);
			}
			case "RUNE", "UNIQUE_RUNE" -> {
				Map<?, ?> runes = mapOf(extra.get("runes"));
				if (runes == null || runes.size() != 1) return null;
				Map.Entry<?, ?> e = runes.entrySet().iterator().next();
				return id + ":" + e.getKey() + ":" + intOf(e.getValue(), 0);
			}
			default -> { }
		}
		Map<?, ?> attrs = mapOf(extra.get("attributes"));
		if (attrs != null && !attrs.isEmpty()) {
			key.append(":attr=");
			new TreeMap<>(attrs).forEach((k, v) -> key.append(k).append(intOf(v, 0)).append(','));
		}
		if (intOf(extra.get("is_shiny"), 0) > 0) key.append(":shiny");
		Object skin = extra.get("skin");
		if (skin instanceof String s) key.append(":skin=").append(s);
		for (String f : VARIANT_FIELDS) {
			Object v = extra.get(f);
			if (v instanceof Number || v instanceof String) key.append(':').append(f).append('=').append(v);
		}
		if (id.contains("MIDAS")) { // damage grows with the winning bid, so cheap and expensive bids are different markets
			long bid = extra.get("winning_bid") instanceof Number n ? n.longValue() + intOf(extra.get("additional_coins"), 0) : 0;
			String band = bid >= 250_000_000 ? "250M" : bid >= 100_000_000 ? "100M" : bid >= 50_000_000 ? "50M" : null;
			if (band != null) key.append(":bid=").append(band);
		}
		Object potLvl = extra.get("potion_level");
		if (potLvl != null) key.append(":pot=").append(extra.get("potion")).append(intOf(potLvl, 0));
		if (count > 1) key.append(":x").append(count);
		return key.toString();
	}

	// ------------------------------------------------------------------ upgrades

	private static final Map<String, Set<String>> BLOCKED_ENCHANTS = Map.of(
			"BONE_BOOMERANG", Set.of("OVERLOAD", "POWER", "ULTIMATE_SOUL_EATER"),
			"DEATH_BOW", Set.of("OVERLOAD", "POWER", "ULTIMATE_SOUL_EATER"),
			"GARDENING_AXE", Set.of("REPLENISH"),
			"GARDENING_HOE", Set.of("REPLENISH"),
			"ADVANCED_GARDENING_AXE", Set.of("REPLENISH"),
			"ADVANCED_GARDENING_HOE", Set.of("REPLENISH"));
	/** Enchants that grow by use: only the level-1 book was ever applied. */
	private static final Set<String> STACKING_ENCHANTS = Set.of("EXPERTISE", "COMPACT", "ABSORB", "CULTIVATING", "CHAMPION", "HECATOMB", "TOXOPHILITE");
	/** Enchants whose resale value is much lower than their book price. */
	private static final Map<String, Double> ENCHANT_WORTH = Map.of(
			"COUNTER_STRIKE", 0.2, "BIG_BRAIN", 0.35, "ULTIMATE_INFERNO", 0.35, "OVERLOAD", 0.35,
			"ULTIMATE_SOUL_EATER", 0.35, "ULTIMATE_FATAL_TEMPO", 0.65);
	private static final Set<String> IGNORE_SILEX = Set.of("PROMISING_SPADE", "PROMISING_AXE");
	/** Gem slots whose gem type is stored separately in "<slot>_gem". */
	private static final Set<String> UNIVERSAL_GEM_SLOTS = Set.of("COMBAT", "OFFENSIVE", "DEFENSIVE", "MINING", "UNIVERSAL", "CHISEL");

	static List<Upgrade> upgrades(String id, Map<String, Object> extra, JsonObject petInfo) {
		List<Upgrade> ups = new ArrayList<>();

		if (!id.equals("ENCHANTED_BOOK") && extra.get("enchantments") instanceof Map<?, ?> ench) {
			Set<String> blocked = BLOCKED_ENCHANTS.getOrDefault(id, Set.of());
			for (Map.Entry<?, ?> e : ench.entrySet()) {
				String name = String.valueOf(e.getKey()).toUpperCase(Locale.ROOT);
				int lvl = intOf(e.getValue(), 0);
				if (lvl <= 0 || blocked.contains(name) || (name.equals("SCAVENGER") && lvl == 5)) continue;
				if (STACKING_ENCHANTS.contains(name)) lvl = 1;
				if (name.equals("EFFICIENCY") && lvl >= 6 && !IGNORE_SILEX.contains(id)) {
					int silex = lvl - (id.equals("STONK_PICKAXE") ? 6 : 5);
					if (silex > 0) ups.add(Upgrade.of(Upgrade.Kind.SILEX, "SIL_EX", silex, silex + "x Sil Ex"));
				}
				ups.add(new Upgrade(Upgrade.Kind.ENCHANT, "ENCHANTMENT_" + name + "_" + lvl, 1,
						Fmt.prettyId(name) + " " + lvl, ENCHANT_WORTH.getOrDefault(name, Upgrade.Kind.ENCHANT.worth)));
			}
		}

		int stars = Math.max(intOf(extra.get("upgrade_level"), 0), intOf(extra.get("dungeon_item_level"), 0));
		if (stars > 0) ups.add(Upgrade.of(Upgrade.Kind.STARS, null, stars, stars + " stars"));

		int potato = intOf(extra.get("hot_potato_count"), 0);
		if (potato > 0) ups.add(Upgrade.of(Upgrade.Kind.HOT_POTATO_BOOK, "HOT_POTATO_BOOK", Math.min(potato, 10), Math.min(potato, 10) + "x Hot Potato Book"));
		if (potato > 10) ups.add(Upgrade.of(Upgrade.Kind.FUMING_POTATO_BOOK, "FUMING_POTATO_BOOK", potato - 10, (potato - 10) + "x Fuming Potato Book"));

		if (intOf(extra.get("rarity_upgrades"), 0) > 0) ups.add(Upgrade.of(Upgrade.Kind.RECOMBOBULATOR, "RECOMBOBULATOR_3000", 1, "Recombobulator"));

		count(ups, extra, "art_of_war_count", Upgrade.Kind.ART_OF_WAR, "THE_ART_OF_WAR", "Art of War");
		count(ups, extra, "artOfPeaceApplied", Upgrade.Kind.ART_OF_PEACE, "THE_ART_OF_PEACE", "Art of Peace");
		count(ups, extra, "farming_for_dummies_count", Upgrade.Kind.FARMING_FOR_DUMMIES, "FARMING_FOR_DUMMIES", "Farming for Dummies");
		count(ups, extra, "wood_singularity_count", Upgrade.Kind.WOOD_SINGULARITY, "WOOD_SINGULARITY", "Wood Singularity");
		count(ups, extra, "tuned_transmission", Upgrade.Kind.TRANSMISSION_TUNER, "TRANSMISSION_TUNER", "Transmission Tuner");
		count(ups, extra, "mana_disintegrator_count", Upgrade.Kind.MANA_DISINTEGRATOR, "MANA_DISINTEGRATOR", "Mana Disintegrator");
		count(ups, extra, "jalapeno_count", Upgrade.Kind.JALAPENO_BOOK, "JALAPENO_BOOK", "Jalapeno Book");
		count(ups, extra, "polarvoid", Upgrade.Kind.POLARVOID_BOOK, "POLARVOID_BOOK", "Polarvoid Book");
		count(ups, extra, "ethermerge", Upgrade.Kind.ETHERWARP, "ETHERWARP_CONDUIT", "Etherwarp Conduit");
		count(ups, extra, "divan_powder_coating", Upgrade.Kind.DIVAN_COATING, "DIVAN_POWDER_COATING", "Divan Powder Coating");
		count(ups, extra, "levelable_overclocks", Upgrade.Kind.OVERCLOCKER, "OVERCLOCKER_3000", "Overclocker 3000");
		if (intOf(extra.get("thunder_charge"), 0) >= 5_000_000) { // a full charge = one Thunder in a Bottle
			int bottles = intOf(extra.get("thunder_charge"), 0) / 5_000_000;
			ups.add(Upgrade.of(Upgrade.Kind.THUNDER, "THUNDER_IN_A_BOTTLE", bottles, bottles + "x Thunder in a Bottle"));
		}

		if (extra.get("ability_scroll") instanceof List<?> scrolls) {
			for (Object o : scrolls) {
				if (o instanceof String sc) ups.add(Upgrade.of(Upgrade.Kind.ABILITY_SCROLL, sc.toUpperCase(Locale.ROOT), 1, Fmt.prettyId(sc)));
			}
		}
		item(ups, extra, "power_ability_scroll", Upgrade.Kind.POWER_SCROLL);
		item(ups, extra, "drill_part_upgrade_module", Upgrade.Kind.DRILL_PART);
		item(ups, extra, "drill_part_fuel_tank", Upgrade.Kind.DRILL_PART);
		item(ups, extra, "drill_part_engine", Upgrade.Kind.DRILL_PART);
		item(ups, extra, "dye_item", Upgrade.Kind.DYE);
		for (String part : new String[]{"line", "hook", "sinker"}) {
			if (extra.get(part) instanceof Map<?, ?> m && m.get("part") instanceof String p) {
				ups.add(Upgrade.of(Upgrade.Kind.ROD_PART, p.toUpperCase(Locale.ROOT), 1, Fmt.prettyId(p)));
			}
		}
		if (extra.get("talisman_enrichment") instanceof String en) {
			ups.add(Upgrade.of(Upgrade.Kind.ENRICHMENT, "TALISMAN_ENRICHMENT_" + en.toUpperCase(Locale.ROOT), 1, Fmt.prettyId(en) + " Enrichment"));
		}
		if (extra.get("modifier") instanceof String reforge) {
			// priceId is the reforge name; the valuator maps it to its reforge stone (if it has one)
			ups.add(Upgrade.of(Upgrade.Kind.REFORGE, reforge.toLowerCase(Locale.ROOT), 1, Fmt.prettyId(reforge) + " reforge"));
		}
		if (!id.startsWith("RUNE") && !id.equals("UNIQUE_RUNE") && extra.get("runes") instanceof Map<?, ?> runes && !runes.isEmpty()) {
			Map.Entry<?, ?> e = runes.entrySet().iterator().next();
			ups.add(Upgrade.of(Upgrade.Kind.RUNE, "RUNE:" + e.getKey() + ":" + intOf(e.getValue(), 0), 1,
					Fmt.prettyId(String.valueOf(e.getKey())) + " Rune " + intOf(e.getValue(), 0)));
		}
		if (extra.get("gems") instanceof Map<?, ?> gems) gems(ups, gems);

		if (petInfo != null) {
			String held = str(petInfo.get("heldItem"));
			if (held != null) ups.add(Upgrade.of(Upgrade.Kind.PET_ITEM, held, 1, Fmt.prettyId(held.replace("PET_ITEM_", ""))));
		}
		return ups;
	}

	private static void gems(List<Upgrade> ups, Map<?, ?> gems) {
		for (Map.Entry<?, ?> e : gems.entrySet()) {
			String slot = String.valueOf(e.getKey());
			if (slot.endsWith("_gem") || slot.equals("unlocked_slots") || slot.equals("formatted")) continue;
			Object v = e.getValue();
			String quality = v instanceof String s ? s : v instanceof Map<?, ?> m && m.get("quality") instanceof String q ? q : null;
			if (quality == null) continue;
			int us = slot.lastIndexOf('_');
			String slotType = us > 0 ? slot.substring(0, us) : slot;
			String type = UNIVERSAL_GEM_SLOTS.contains(slotType) ? (gems.get(slot + "_gem") instanceof String g ? g : null) : slotType;
			if (type == null) continue;
			String gemId = quality.toUpperCase(Locale.ROOT) + "_" + type.toUpperCase(Locale.ROOT) + "_GEM";
			ups.add(Upgrade.of(Upgrade.Kind.GEMSTONE, gemId, 1, Fmt.prettyId(gemId)));
		}
	}

	private static void count(List<Upgrade> ups, Map<String, Object> extra, String field, Upgrade.Kind kind, String priceId, String label) {
		int n = intOf(extra.get(field), 0);
		if (n > 0) ups.add(Upgrade.of(kind, priceId, n, (n > 1 ? n + "x " : "") + label));
	}

	private static void item(List<Upgrade> ups, Map<String, Object> extra, String field, Upgrade.Kind kind) {
		if (extra.get(field) instanceof String s && !s.isBlank()) {
			ups.add(Upgrade.of(kind, s.toUpperCase(Locale.ROOT), 1, Fmt.prettyId(s)));
		}
	}

	private static Map<?, ?> mapOf(Object o) {
		return o instanceof Map<?, ?> m ? m : null;
	}

	private static String str(JsonElement e) {
		return e == null || e.isJsonNull() ? null : e.getAsString();
	}

	static int intOf(Object o, int fallback) {
		if (o instanceof Number n) return n.intValue();
		if (o instanceof String s) {
			try {
				return Integer.parseInt(s.trim().replaceAll("\\D", ""));
			} catch (NumberFormatException ignored) {
			}
		}
		return fallback;
	}
}
