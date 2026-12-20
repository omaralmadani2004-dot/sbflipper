package dev.sbflipper.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/**
 * Looks up your own profile with SkyCrypt's API (api.shiiyu.moe). It needs a key you ask SkyCrypt for yourself, and
 * only knows profiles that were opened on their site. The key goes to that address only and is never logged.
 */
public final class SkyCrypt {
	/** Overridable so tests can use a local server. */
	public static volatile String base = "https://api.shiiyu.moe";
	public static final String SITE = "https://sky.shiiyu.moe";

	/**
	 * @param items names of everything you own, without reforges and stars
	 * @param kits the same names to what is on them
	 * @param pets "GRIFFIN;4": type and rarity
	 * @param attributes attribute name in lower case to its level
	 * @param levels "skill_level:mining", "skyblock_level", "magical_power"
	 */
	public record Profile(String name, Set<String> items, Set<String> pets, Map<String, Integer> attributes, Map<String, Double> levels, long at, Map<String, Kit> kits) {
		public Profile(String name, Set<String> items, Set<String> pets, Map<String, Integer> attributes, Map<String, Double> levels, long at) {
			this(name, items, pets, attributes, levels, at, Map.of());
		}
	}

	/** A failure with a message for the player. */
	public static final class LookupException extends IOException {
		LookupException(String message) {
			super(message);
		}
	}

	private static final List<String> TIERS = List.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC");
	/** Parts of the answer that list things you don't have, or things that aren't items. */
	private static final Set<String> SKIP = Set.of("missing", "upgrades", "bestiary", "collections", "minions", "hotm", "hotf", "loadouts", "museum", "crimsonIsle", "rift");

	private SkyCrypt() {}

	/** @param profile the profile's name ("Blueberry"), or "" for the selected one. */
	public static Profile lookup(String uuid, String profile, String key) throws IOException, InterruptedException {
		if (!uuid.matches("[0-9a-fA-F-]{32,36}")) throw new LookupException("Join a server first, so the mod knows who you are");
		String id = uuid.replace("-", "");
		JsonObject stats = get("/api/stats/" + id + (profile.matches("[A-Za-z]+") ? "/" + profile : ""), key);
		String pid = str(stats, "profile_id"), name = str(stats, "profile_cute_name");
		if (pid == null || !pid.matches("[0-9a-fA-F-]+")) throw new LookupException("SkyCrypt's answer had no profile in it");
		Set<String> items = new LinkedHashSet<>(), pets = new HashSet<>();
		Map<String, Integer> attributes = new TreeMap<>();
		Map<String, Kit> kits = new TreeMap<>();
		JsonObject combined = get("/api/combined/" + id + "/" + pid, key);
		walk(combined, items, pets, attributes, kits);
		walk(call("/api/inventory/" + id + "/" + pid, key), items, pets, attributes, kits);
		Map<String, Double> levels = new TreeMap<>();
		if (stats.has("skills") && stats.get("skills").isJsonObject() && stats.getAsJsonObject("skills").has("skills") && stats.getAsJsonObject("skills").get("skills").isJsonObject()) {
			for (Map.Entry<String, JsonElement> e : stats.getAsJsonObject("skills").getAsJsonObject("skills").entrySet()) level(levels, "skill_level:" + e.getKey().toLowerCase(Locale.ROOT), e.getValue());
		}
		level(levels, "skyblock_level", stats.get("skyblock_level"));
		if (combined.get("accessories") instanceof JsonObject a && a.get("magicalPower") instanceof JsonObject m && m.has("total")) levels.put("magical_power", m.get("total").getAsDouble());
		return new Profile(name == null ? "" : name, items, pets, attributes, levels, System.currentTimeMillis(), kits);
	}

	private static void level(Map<String, Double> into, String key, JsonElement e) {
		if (e != null && e.isJsonObject() && e.getAsJsonObject().has("level")) into.put(key, e.getAsJsonObject().get("level").getAsDouble());
	}

	private static JsonObject get(String path, String key) throws IOException, InterruptedException {
		JsonElement e = call(path, key);
		if (!e.isJsonObject()) throw new LookupException("SkyCrypt sent something unexpected");
		return e.getAsJsonObject();
	}

	private static JsonElement call(String path, String key) throws IOException, InterruptedException {
		if (key == null || !key.matches("[\\x21-\\x7E]+")) throw new LookupException("That doesn't look like a SkyCrypt key");
		try {
			return Http.getElement(base + path, Map.of("x-api-key", key));
		} catch (Http.StatusException e) {
			String code = "";
			try {
				code = String.valueOf(str(JsonParser.parseString(e.body).getAsJsonObject(), "code"));
			} catch (RuntimeException ignored) {
			}
			throw new LookupException(switch (e.status) {
				case 401, 403 -> "SkyCrypt didn't accept the key. Check it on their developer page";
				case 404 -> code.equals("NOT_CACHED") ? "SkyCrypt hasn't seen this profile lately. Open it on their site once, then try again"
						: "SkyCrypt doesn't know this player or profile";
				case 429 -> "Too many lookups. Try again in a few minutes";
				default -> "SkyCrypt answered with an error (" + e.status + ")";
			});
		}
	}

	/** Finds items, pets and attributes wherever they are: SkyCrypt changes its layout without notice. */
	static void walk(JsonElement e, Set<String> items, Set<String> pets, Map<String, Integer> attributes, Map<String, Kit> kits) {
		if (e == null) return;
		if (e.isJsonArray()) {
			for (JsonElement x : e.getAsJsonArray()) walk(x, items, pets, attributes, kits);
			return;
		}
		if (!e.isJsonObject()) return;
		JsonObject o = e.getAsJsonObject();
		String name = str(o, "display_name"), rarity = str(o, "rarity"), type = str(o, "type");
		if (type != null && rarity != null && name != null && o.has("level") && o.has("maxLevel")) {
			int tier = TIERS.indexOf(rarity.toUpperCase(Locale.ROOT));
			if (tier >= 0) pets.add(type.toUpperCase(Locale.ROOT).replace(' ', '_') + ";" + tier);
		} else if (name != null && !name.isBlank() && o.has("lore")) {
			String plain = Fmt.stripColor(name).trim();
			items.add(plain);
			List<String> lore = new java.util.ArrayList<>();
			if (o.get("lore").isJsonArray()) for (JsonElement l : o.getAsJsonArray("lore")) if (l.isJsonPrimitive()) lore.add(l.getAsString());
			kits.merge(plain, Kit.of(plain, lore, o.has("recombobulated") && o.get("recombobulated").isJsonPrimitive() && o.get("recombobulated").getAsBoolean()), Kit::better);
		}
		String attribute = str(o, "abilityName");
		if (attribute != null && o.has("abilityLevel") && o.get("abilityLevel").isJsonPrimitive()) {
			attributes.merge(Fmt.stripColor(attribute).trim().toLowerCase(Locale.ROOT), Math.max(0, Math.min(OwnedGear.MAX_LEVEL, o.get("abilityLevel").getAsInt())), Math::max);
		}
		for (Map.Entry<String, JsonElement> x : o.entrySet()) if (!SKIP.contains(x.getKey())) walk(x.getValue(), items, pets, attributes, kits);
	}

	/** "⚚ Ancient Hyperion ✪✪✪✪✪➌" to HYPERION: drops symbols, then words from the front until the name is known. */
	static String idOf(String name, UnaryOperator<String> idForName) {
		String n = name.replaceAll("[^\\x20-\\x7E]", "").replaceAll("\\s+", " ").replaceFirst(" x\\d+$", "").trim();
		for (int i = 0; i < 4 && !n.isEmpty(); i++) {
			String id = idForName.apply(n);
			if (id != null) return id;
			int space = n.indexOf(' ');
			if (space < 0) return null;
			n = n.substring(space + 1);
		}
		return null;
	}

	/** The SkyBlock ids of a looked-up profile's items and pets. */
	public static Set<String> ids(Profile p, UnaryOperator<String> idForName) {
		Set<String> out = new HashSet<>(p.pets());
		for (String n : p.items()) {
			String id = idOf(n, idForName);
			if (id != null) out.add(id);
		}
		return out;
	}

	/** What is on each of them, by SkyBlock id; with several copies the best one. */
	public static Map<String, Kit> kits(Profile p, UnaryOperator<String> idForName) {
		Map<String, Kit> out = new TreeMap<>();
		p.kits().forEach((n, k) -> {
			String id = idOf(n, idForName);
			if (id != null) out.merge(id, k, Kit::better);
		});
		return out;
	}

	private static String str(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e == null || !e.isJsonPrimitive() ? null : e.getAsString();
	}
}
