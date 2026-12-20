package dev.sbflipper.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * /v2/resources/skyblock/items: NPC sell prices, display names, categories and per-star upgrade costs,
 * keyed by Hypixel item id.
 */
public final class HypixelItems {
	/** One cost of one star: essence (essenceType set) or an item (itemId set). */
	public record StarCost(String essenceType, String itemId, double amount) {}

	public final Map<String, Double> npcSell;
	public final Map<String, String> names;
	public final Map<String, String> categories;
	/** id -> list per star (index 0 = first star) of that star's costs. */
	public final Map<String, List<List<StarCost>>> starCosts;
	/** How to draw an item (for those the NEU repo lacks, and for the model in Hypixel's own pack). */
	public final Map<String, Recipes.Icon> icons = new HashMap<>();

	public HypixelItems(Map<String, Double> npcSell, Map<String, String> names,
						Map<String, String> categories, Map<String, List<List<StarCost>>> starCosts) {
		this.npcSell = npcSell;
		this.names = names;
		this.categories = categories;
		this.starCosts = starCosts;
	}

	public static HypixelItems parse(JsonObject root) {
		Map<String, Double> npc = new HashMap<>();
		Map<String, String> names = new HashMap<>();
		Map<String, String> categories = new HashMap<>();
		Map<String, List<List<StarCost>>> stars = new HashMap<>();
		Map<String, Recipes.Icon> icons = new HashMap<>();
		for (JsonElement el : root.getAsJsonArray("items")) {
			JsonObject o = el.getAsJsonObject();
			if (!o.has("id")) continue;
			String id = o.get("id").getAsString();
			if (o.has("name")) names.put(id, Fmt.stripColor(o.get("name").getAsString()));
			if (o.has("category")) categories.put(id, o.get("category").getAsString());
			try {
				Recipes.Icon icon = icon(o);
				if (icon != null) icons.put(id, icon);
			} catch (RuntimeException ignored) {
			}
			if (o.has("npc_sell_price")) {
				double p = o.get("npc_sell_price").getAsDouble();
				if (p > 0) npc.put(id, p);
			}
			if (o.has("upgrade_costs") && o.get("upgrade_costs").isJsonArray()) {
				List<List<StarCost>> perStar = new ArrayList<>();
				for (JsonElement star : o.getAsJsonArray("upgrade_costs")) {
					List<StarCost> costs = new ArrayList<>();
					JsonArray arr = star.isJsonArray() ? star.getAsJsonArray() : new JsonArray();
					if (star.isJsonObject()) arr.add(star);
					for (JsonElement c : arr) {
						JsonObject co = c.getAsJsonObject();
						double amount = co.has("amount") ? co.get("amount").getAsDouble() : 0;
						String ess = co.has("essence_type") ? co.get("essence_type").getAsString() : null;
						String item = co.has("item_id") ? co.get("item_id").getAsString() : null;
						if (amount > 0 && (ess != null || item != null)) costs.add(new StarCost(ess, item, amount));
					}
					perStar.add(costs);
				}
				if (!perStar.isEmpty()) stars.put(id, perStar);
			}
		}
		HypixelItems out = new HypixelItems(npc, names, categories, stars);
		out.icons.putAll(icons);
		return out;
	}

	private static Recipes.Icon icon(JsonObject o) {
		if (!o.has("material")) return null;
		String own = o.has("item_model") ? o.get("item_model").getAsString() : null;
		String model = own != null && own.startsWith("minecraft:") ? own
				: LegacyItems.modern(o.get("material").getAsString(), o.has("durability") ? o.get("durability").getAsInt() : 0);
		String texture = null;
		if (o.has("skin")) {
			JsonElement s = o.get("skin");
			texture = s.isJsonObject() ? s.getAsJsonObject().get("value").getAsString() : s.getAsString();
		}
		int color = -1;
		if (o.has("color")) {
			String[] rgb = o.get("color").getAsString().split(",");
			if (rgb.length == 3) color = Integer.parseInt(rgb[0].trim()) << 16 | Integer.parseInt(rgb[1].trim()) << 8 | Integer.parseInt(rgb[2].trim());
		}
		return new Recipes.Icon(model, own != null && !own.startsWith("minecraft:") ? own : null, texture, color, o.has("glowing") && o.get("glowing").getAsBoolean());
	}
}
