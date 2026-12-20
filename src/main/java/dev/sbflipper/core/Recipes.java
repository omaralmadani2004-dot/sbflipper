package dev.sbflipper.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Crafting, forge and NPC-shop recipes read from the NotEnoughUpdates item repo
 * (github.com/NotEnoughUpdates/NotEnoughUpdates-REPO, items/*.json). Ids are in NEU format.
 */
public final class Recipes {
	public static final String COINS = "SKYBLOCK_COIN";
	private static final String[] GRID = {"A1", "A2", "A3", "B1", "B2", "B3", "C1", "C2", "C3"};

	public enum Type { CRAFT, FORGE, NPC }

	public record Recipe(
			Type type,
			String output,
			double outputCount,
			Map<String, Double> inputs, // merged; NPC recipes may include SKYBLOCK_COIN
			long durationSeconds,       // forge only
			String requirement,         // e.g. "Requires: Diamond III" (crafting), NPC name (npc)
			String sourceFile) {}

	/** Reforge names whose NBT "modifier" differs from the reforge's display name (from SkyHelper-Networth, MIT). */
	private static final Map<String, String> REFORGE_OVERRIDES = Map.of(
			"aote_stone", "AOTE_STONE", "warped", "ENDSTONE_GEODE", "coldfusion", "ENTROPY_SUPPRESSOR",
			"jerry_stone", "JERRY_STONE", "blood_soaked", "PRESUMED_GALLON_OF_RED_PAINT", "blood_shot", "SHRIVELED_CORNEA");

	public final List<Recipe> recipes;
	/** NEU id -> display name without color codes. */
	public final Map<String, String> names;
	/** NBT reforge "modifier" (lowercase) -> reforge stone item id. Basic (blacksmith) reforges aren't here. */
	public final Map<String, String> reforgeStones;
	/** Mob / boss / sea creature id -> its loot table (NEU "drops" recipes). */
	public final Map<String, MobDrops> mobDrops;
	/** Item id -> how to draw it (vanilla model, head texture, leather colour, glint). */
	public final Map<String, Icon> icons;

	/** One drop: average amount when it drops, and the drop chance (0-1). */
	public record Drop(String id, double min, double max, double chance) {
		public double avgCount() {
			return (min + max) / 2;
		}
	}

	public record MobDrops(String id, String name, List<Drop> drops) {}

	/**
	 * model is a modern item id like "minecraft:player_head"; packModel is the item's model in Hypixel's own resource pack
	 * ("hypixel_skyblock:item/...") or null; texture is the skin's base64 value or null.
	 */
	public record Icon(String model, String packModel, String texture, int color, boolean glint) {}

	/** The shard that levels an attribute: "Sprawl" for Animal Ruler. color is the rarity's code, like '6'. */
	public record Shard(String id, String name, String attribute, char color) {}

	/** attribute name in lower case to its shard. */
	public final Map<String, Shard> shards = new HashMap<>();

	public Recipes(List<Recipe> recipes, Map<String, String> names, Map<String, String> reforgeStones) {
		this(recipes, names, reforgeStones, new HashMap<>(), new HashMap<>());
	}

	public Recipes(List<Recipe> recipes, Map<String, String> names, Map<String, String> reforgeStones,
				   Map<String, MobDrops> mobDrops, Map<String, Icon> icons) {
		this.recipes = Collections.unmodifiableList(recipes);
		this.names = names;
		this.reforgeStones = reforgeStones;
		this.mobDrops = mobDrops;
		this.icons = icons;
	}

	/** Reforge display name -> the NBT modifier Hypixel stores ("Blood-Soaked" -> "blood_soaked"). */
	static String modifierOf(String reforgeName) {
		return reforgeName.toLowerCase(java.util.Locale.ROOT).replace("'", "").replace(' ', '_').replace('-', '_');
	}

	public static Recipes parseZip(byte[] zip) throws IOException {
		List<Recipe> recipes = new ArrayList<>();
		Map<String, String> names = new HashMap<>();
		Map<String, String> reforges = new HashMap<>();
		Map<String, MobDrops> mobs = new HashMap<>();
		Map<String, Icon> icons = new HashMap<>();
		Map<String, Shard> shards = new HashMap<>();
		try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zip))) {
			ZipEntry e;
			while ((e = zin.getNextEntry()) != null) {
				String n = e.getName();
				if (n.endsWith("/constants/reforgestones.json")) {
					try {
						JsonObject stones = JsonParser.parseString(new String(readAll(zin), StandardCharsets.UTF_8)).getAsJsonObject();
						for (Map.Entry<String, JsonElement> st : stones.entrySet()) {
							JsonObject o = st.getValue().getAsJsonObject();
							if (o.has("reforgeName")) reforges.putIfAbsent(modifierOf(o.get("reforgeName").getAsString()), st.getKey());
						}
					} catch (Exception ignored) {
					}
					continue;
				}
				// entries look like "NotEnoughUpdates-REPO-master/items/ENCHANTED_DIAMOND.json"
				if (e.isDirectory() || !n.endsWith(".json") || !n.contains("/items/")) continue;
				String json = new String(readAll(zin), StandardCharsets.UTF_8);
				try {
					JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
					parseItem(obj, n.substring(n.lastIndexOf('/') + 1), recipes, names);
					parseExtras(obj, mobs, icons);
					parseShard(obj, shards);
				} catch (Exception ignored) {
					// one malformed file shouldn't kill the whole repo
				}
			}
		}
		reforges.putAll(REFORGE_OVERRIDES);
		Recipes out = new Recipes(dedupe(recipes), names, reforges, mobs, icons);
		out.shards.putAll(shards);
		return out;
	}

	/** NEU lists each shard as ATTRIBUTE_SHARD_X;1, named "Sprawl Shard", with "Animal Ruler I" as its first lore line. */
	static void parseShard(JsonObject item, Map<String, Shard> shards) {
		String id = str(item, "internalname"), name = str(item, "displayname");
		if (id == null || name == null || !id.startsWith("ATTRIBUTE_SHARD_") || !item.has("lore") || item.getAsJsonArray("lore").isEmpty()) return;
		String attribute = Fmt.stripColor(item.getAsJsonArray("lore").get(0).getAsString()).trim().replaceAll(" [IVX]+$", "");
		char color = name.length() > 2 && name.charAt(0) == '\u00a7' ? name.charAt(1) : 'f';
		shards.put(attribute.toLowerCase(java.util.Locale.ROOT), new Shard(id, Fmt.stripColor(name).replaceAll(" Shard$", "").trim(), attribute, color));
	}

	private static final java.util.regex.Pattern MODEL = java.util.regex.Pattern.compile("ItemModel:\\\"([a-z0-9_:/.-]+)\\\"");
	private static final java.util.regex.Pattern TEXTURE = java.util.regex.Pattern.compile("Value:\\\"([A-Za-z0-9+/=]{20,})\\\"");
	private static final java.util.regex.Pattern COLOR = java.util.regex.Pattern.compile("[{,]color:(-?\\d+)");
	private static final java.util.regex.Pattern ENCH = java.util.regex.Pattern.compile("ench:\\[[^\\]]");
	private static final java.util.regex.Pattern COUNT = java.util.regex.Pattern.compile("x(\\d+)(?:\\s*-\\s*(\\d+))?");
	/** Loot tables and icons. Bad entries are skipped. */
	static void parseExtras(JsonObject item, Map<String, MobDrops> mobs, Map<String, Icon> icons) {
		String id = str(item, "internalname");
		if (id == null) return;
		try {
			String nbt = item.has("nbttag") ? item.get("nbttag").getAsString() : "";
			java.util.regex.Matcher m = MODEL.matcher(nbt);
			String model = m.find() ? m.group(1) : null, packModel = null;
			if (model != null && !model.startsWith("minecraft:")) {
				packModel = model;
				model = null;
			}
			if (model == null) model = LegacyItems.modern(str(item, "itemid"), item.has("damage") ? item.get("damage").getAsInt() : 0);
			java.util.regex.Matcher t = TEXTURE.matcher(nbt);
			java.util.regex.Matcher c = COLOR.matcher(nbt);
			if (model != null) icons.put(id, new Icon(model, packModel, t.find() ? t.group(1) : null, c.find() ? Integer.parseInt(c.group(1)) : -1, ENCH.matcher(nbt).find()));
		} catch (RuntimeException ignored) {
		}
		if (!item.has("recipes") || !item.get("recipes").isJsonArray()) return;
		for (JsonElement el : item.getAsJsonArray("recipes")) {
			if (!el.isJsonObject()) continue;
			JsonObject r = el.getAsJsonObject();
			if (!"drops".equals(str(r, "type")) || !r.has("drops")) continue;
			List<Drop> drops = new ArrayList<>();
			for (JsonElement de : r.getAsJsonArray("drops")) {
				JsonObject d = de.getAsJsonObject();
				String chance = str(d, "chance");
				String tok = str(d, "id");
				if (chance == null || tok == null || !chance.trim().endsWith("%")) continue;
				double p;
				try {
					p = Double.parseDouble(chance.trim().replace("%", "")) / 100.0;
				} catch (NumberFormatException e) {
					continue;
				}
				Map<String, Double> one = new LinkedHashMap<>();
				addToken(one, tok);
				if (one.isEmpty()) continue;
				Map.Entry<String, Double> e = one.entrySet().iterator().next();
				double min = e.getValue(), max = e.getValue();
				if (d.has("extra")) {
					for (JsonElement x : d.getAsJsonArray("extra")) {
						String line = Fmt.stripColor(x.getAsString());
						if (!line.contains("Drop Count")) continue;
						java.util.regex.Matcher cm = COUNT.matcher(line);
						if (cm.find()) {
							min = Double.parseDouble(cm.group(1));
							max = cm.group(2) != null ? Double.parseDouble(cm.group(2)) : min;
						}
					}
				}
				drops.add(new Drop(e.getKey(), min, max, p));
			}
			if (!drops.isEmpty()) mobs.put(id, new MobDrops(id, Fmt.stripColor(str(r, "name") == null ? id : str(r, "name")), drops));
			break;
		}
	}

	/** Many items list the same crafting grid under both "recipe" and "recipes"; keep one of each. */
	static List<Recipe> dedupe(List<Recipe> in) {
		Map<String, Recipe> seen = new LinkedHashMap<>();
		for (Recipe r : in) seen.putIfAbsent(r.type() + "|" + r.output() + "|" + r.outputCount() + "|" + new java.util.TreeMap<>(r.inputs()), r);
		return new ArrayList<>(seen.values());
	}

	private static byte[] readAll(InputStream in) throws IOException {
		return in.readAllBytes();
	}

	static void parseItem(JsonObject item, String fileName, List<Recipe> out, Map<String, String> names) {
		String internal = str(item, "internalname");
		if (internal == null) return;
		String display = str(item, "displayname");
		if (display != null) names.put(internal, Fmt.stripColor(display));
		String craftText = str(item, "crafttext");

		// Old style: a single 3x3 grid under "recipe"
		if (item.has("recipe") && item.get("recipe").isJsonObject()) {
			Recipe r = crafting(item.getAsJsonObject("recipe"), internal, craftText, fileName);
			if (r != null) out.add(r);
		}
		if (item.has("recipes") && item.get("recipes").isJsonArray()) {
			for (JsonElement el : item.getAsJsonArray("recipes")) {
				if (!el.isJsonObject()) continue;
				JsonObject r = el.getAsJsonObject();
				String type = str(r, "type");
				Recipe parsed = null;
				if (type == null || type.equals("crafting")) parsed = crafting(r, internal, craftText, fileName);
				else if (type.equals("forge")) parsed = forge(r, internal, fileName);
				else if (type.equals("npc_shop")) parsed = npcShop(r, display, fileName);
				if (parsed != null) out.add(parsed);
			}
		}
	}

	private static Recipe crafting(JsonObject r, String internal, String craftText, String file) {
		Map<String, Double> inputs = new LinkedHashMap<>();
		for (String slot : GRID) {
			String tok = str(r, slot);
			if (tok == null || tok.isBlank()) continue;
			addToken(inputs, tok);
		}
		if (inputs.isEmpty()) return null;
		String output = str(r, "overrideOutputId");
		if (output == null) output = internal;
		double count = r.has("count") ? r.get("count").getAsDouble() : 1;
		if (count <= 0) count = 1;
		return new Recipe(Type.CRAFT, output, count, inputs, 0, craftText, file);
	}

	private static Recipe forge(JsonObject r, String internal, String file) {
		Map<String, Double> inputs = new LinkedHashMap<>();
		JsonArray arr = r.getAsJsonArray("inputs");
		if (arr == null) return null;
		for (JsonElement el : arr) addToken(inputs, el.getAsString());
		if (inputs.isEmpty()) return null;
		String output = str(r, "overrideOutputId");
		if (output == null) output = internal;
		double count = r.has("count") ? r.get("count").getAsDouble() : 1;
		long duration = r.has("duration") ? r.get("duration").getAsLong() : 0;
		return new Recipe(Type.FORGE, output, count <= 0 ? 1 : count, inputs, duration, null, file);
	}

	private static Recipe npcShop(JsonObject r, String npcDisplay, String file) {
		String result = str(r, "result");
		JsonArray cost = r.getAsJsonArray("cost");
		if (result == null || cost == null) return null;
		Map<String, Double> inputs = new LinkedHashMap<>();
		for (JsonElement el : cost) addToken(inputs, el.getAsString());
		Map<String, Double> res = new LinkedHashMap<>();
		addToken(res, result);
		Map.Entry<String, Double> out = res.entrySet().iterator().next();
		String npc = npcDisplay == null ? file : Fmt.stripColor(npcDisplay);
		return new Recipe(Type.NPC, out.getKey(), out.getValue(), inputs, 0, npc, file);
	}

	/** "DIAMOND:32" / "DIAMOND:32.0" / "DIAMOND" (=1). NEU uses '-' and ';' inside ids, never ':'. */
	static void addToken(Map<String, Double> into, String token) {
		token = token.trim();
		String id = token;
		double qty = 1;
		int c = token.lastIndexOf(':');
		if (c > 0) {
			try {
				qty = Double.parseDouble(token.substring(c + 1));
				id = token.substring(0, c);
			} catch (NumberFormatException ignored) {
				id = token;
			}
		}
		if (id.isEmpty() || qty <= 0) return;
		into.merge(id, qty, Double::sum);
	}

	private static String str(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e == null || e.isJsonNull() ? null : e.getAsString();
	}
}
