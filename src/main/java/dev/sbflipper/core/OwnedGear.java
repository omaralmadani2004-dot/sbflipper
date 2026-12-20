package dev.sbflipper.core;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What you own outside your inventory, per SkyBlock profile: read from the menus you open yourself (pets, equipment,
 * wardrobe, accessory bag, storage, attributes) and kept in gear.json. Used on the game thread only.
 */
public final class OwnedGear {
	/** An item in an open menu. petInfo is Hypixel's JSON text or "". */
	public record Seen(String id, String petInfo, String name, List<String> lore) {}

	static final class Profile {
		/** menu page ("pets#1") to the item ids on it; a page read again replaces what was on it. */
		Map<String, Set<String>> menus = new TreeMap<>();
		Map<String, Long> readAt = new TreeMap<>();
		/** menu to its number of pages, when the title says so. */
		Map<String, Integer> pages = new TreeMap<>();
		/** attribute name in lower case to its level, 0 to 10. */
		Map<String, Integer> attributes = new TreeMap<>();
		/** levels from SkyCrypt: "skill_level:mining", "skyblock_level". */
		Map<String, Double> levels = new TreeMap<>();
		/** item id to what is on it, as last seen in a menu or on SkyCrypt. */
		Map<String, Kit> kits = new TreeMap<>();
	}

	private static final class Saved {
		Map<String, Profile> profiles = new TreeMap<>();
	}

	public static final int MAX_LEVEL = 10;
	private static final List<String> TIERS = List.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC");
	private static final Pattern PAGE = Pattern.compile("\\((\\d+)/(\\d+)\\)");
	private static final Pattern PETS = Pattern.compile("^(?:\\(\\d+/\\d+\\) )?Pets(?: \\(\\d+/\\d+\\))?$");
	private static final Pattern PROFILE_TAB = Pattern.compile("^Profile: ([A-Za-z]+)"), PROFILE_CHAT = Pattern.compile("^(?:You are playing on profile|Your profile was changed to): ([A-Za-z]+)");
	private static final Pattern SYPHON = Pattern.compile("Syphon (\\d+) shards? to (level up|unlock)!"), LEVEL = Pattern.compile("Level:? (\\d+)");
	private static final Pattern SYPHONED = Pattern.compile("^\\+\\d+ (.+?) Attribute \\(Level (\\d+)\\)");
	private static final Pattern SUFFIX = Pattern.compile("^(.*?) ([IVX]+|\\d+)$");

	private final Path file;
	private Saved saved = new Saved();
	private String profile = "";
	private int version;
	private boolean dirty;

	public OwnedGear(Path file) {
		this.file = file;
		if (file == null || !Files.exists(file)) return;
		try {
			Saved s = new Gson().fromJson(Files.readString(file), Saved.class);
			if (s != null && s.profiles != null) {
				s.profiles.values().removeIf(p -> p == null || p.menus == null || p.readAt == null || p.pages == null || p.attributes == null);
				for (Profile p : s.profiles.values()) { // saved before 1.9
					if (p.levels == null) p.levels = new TreeMap<>();
					if (p.kits == null) p.kits = new TreeMap<>();
					p.kits.values().removeIf(k -> k == null || k.name() == null || k.enchants() == null);
				}
				saved = s;
			}
		} catch (Exception e) {
			Errors.once("gear.json", e);
		}
	}

	/** Which of the menus worth reading a title belongs to, or null. */
	public static String menuOf(String title) {
		String t = Fmt.stripColor(title).trim();
		if (PETS.matcher(t).matches()) return "pets";
		if (t.startsWith("Stats & Equipment") || t.startsWith("Your Equipment")) return "equipment";
		if (t.contains("Attribute Menu")) return "attributes";
		if (t.startsWith("Wardrobe")) return "wardrobe";
		if (t.startsWith("Accessory Bag")) return "accessories";
		if (t.startsWith("Ender Chest (")) return "ender chest";
		if (t.contains("Backpack (Slot #")) return "backpack " + t.replaceAll(".*\\(Slot #(\\d+)\\).*", "$1");
		return null;
	}

	/** Takes in an open menu (its own items, without your inventory). known: attribute names in lower case. */
	public void read(String title, List<Seen> items, Set<String> known, long now) {
		String menu = menuOf(title);
		if (menu == null || items.isEmpty()) return; // items arrive a moment after the menu opens
		Matcher pm = PAGE.matcher(title);
		int page = 1, total = 1;
		if (pm.find()) {
			page = Integer.parseInt(pm.group(1));
			total = Integer.parseInt(pm.group(2));
		}
		Profile p = current();
		String key = menu + "#" + page;
		boolean changed = false;
		if (!Integer.valueOf(total).equals(p.pages.put(menu, total))) {
			changed = true;
			int last = total;
			p.menus.keySet().removeIf(k -> k.startsWith(menu + "#") && Integer.parseInt(k.substring(menu.length() + 1)) > last);
			p.readAt.keySet().removeIf(k -> k.startsWith(menu + "#") && Integer.parseInt(k.substring(menu.length() + 1)) > last);
		}
		if (menu.equals("attributes")) {
			for (Seen s : items) changed |= attribute(p, s, known);
		} else {
			Set<String> ids = new TreeSet<>();
			Map<String, Kit> kits = new TreeMap<>();
			for (Seen s : items) {
				addIds(ids, s);
				if (s.id() != null && !s.id().isEmpty() && !s.id().equals("PET") && !s.lore().isEmpty()) kits.merge(s.id(), Kit.of(s.name(), s.lore(), false), Kit::better);
			}
			for (Map.Entry<String, Kit> k : kits.entrySet()) changed |= !k.getValue().equals(p.kits.put(k.getKey(), k.getValue()));
			changed |= !ids.equals(p.menus.put(key, ids));
		}
		Long before = p.readAt.put(key, now);
		if (changed) version++;
		if (changed || before == null || now - before > 60_000) dirty = true;
	}

	/** Takes in a profile looked up on SkyCrypt: kept as one more menu page of that profile. */
	public void readSkyCrypt(SkyCrypt.Profile from, Set<String> ids) {
		readSkyCrypt(from, ids, Map.of());
	}

	public void readSkyCrypt(SkyCrypt.Profile from, Set<String> ids, Map<String, Kit> kits) {
		if (profile.isEmpty() && !from.name().isEmpty()) setProfile(from.name());
		Profile p = from.name().isEmpty() ? current() : saved.profiles.computeIfAbsent(from.name(), k -> new Profile());
		p.menus.put("skycrypt#1", new TreeSet<>(ids));
		p.readAt.put("skycrypt#1", from.at());
		from.attributes().forEach((k, v) -> p.attributes.merge(k, v, Math::max)); // levels never go down
		p.levels.clear();
		p.levels.putAll(from.levels());
		p.kits.putAll(kits);
		version++;
		dirty = true;
	}

	/** Your skill levels and such, as last looked up on SkyCrypt. */
	public Map<String, Double> levels() {
		return current().levels;
	}

	/** What is on your copy, or null if it hasn't been seen. */
	public Kit kit(String id) {
		Kit k = current().kits.get(id);
		return k != null ? k : current().kits.get("STARRED_" + id);
	}

	private static void addIds(Set<String> ids, Seen s) {
		if (s.id() != null && !s.id().isEmpty() && !s.id().equals("PET")) ids.add(s.id());
		if (s.petInfo() == null || s.petInfo().isEmpty()) return;
		try {
			JsonObject o = JsonParser.parseString(s.petInfo()).getAsJsonObject();
			int tier = o.has("tier") ? TIERS.indexOf(o.get("tier").getAsString()) : 0;
			ids.add(o.get("type").getAsString() + ";" + Math.max(0, tier));
			if (o.has("heldItem") && !o.get("heldItem").isJsonNull()) ids.add(o.get("heldItem").getAsString());
		} catch (RuntimeException ignored) {
		}
	}

	private static boolean attribute(Profile p, Seen s, Set<String> known) {
		String name = Fmt.stripColor(s.name()).trim();
		String base = name;
		Integer level = null;
		Matcher m = SUFFIX.matcher(name);
		if (m.matches() && !known.contains(name.toLowerCase(Locale.ROOT))) {
			base = m.group(1);
			level = number(m.group(2));
		}
		base = base.toLowerCase(Locale.ROOT);
		if (!known.contains(base)) return false;
		boolean syphon = false, max = false;
		for (String raw : s.lore()) {
			String line = Fmt.stripColor(raw).trim();
			Matcher sy = SYPHON.matcher(line), lv = LEVEL.matcher(line);
			if (sy.find()) {
				syphon = true;
				if (sy.group(2).equals("unlock")) level = 0;
			} else if (level == null && lv.find()) level = Integer.parseInt(lv.group(1));
			if (line.contains("MAX")) max = true;
		}
		if (level == null && max && !syphon) level = MAX_LEVEL;
		if (level == null) return false;
		level = Math.max(0, Math.min(MAX_LEVEL, level));
		return !level.equals(p.attributes.put(base, level));
	}

	private static int number(String s) {
		if (Character.isDigit(s.charAt(0))) return Integer.parseInt(s);
		int total = 0;
		for (int i = 0; i < s.length(); i++) {
			int v = roman(s.charAt(i)), next = i + 1 < s.length() ? roman(s.charAt(i + 1)) : 0;
			total += v < next ? -v : v;
		}
		return total;
	}

	private static int roman(char c) {
		return c == 'I' ? 1 : c == 'V' ? 5 : 10;
	}

	/** Syphoned shards and profile switches, from chat. */
	public void onChat(String message) {
		String t = Fmt.stripColor(message).trim();
		Matcher p = PROFILE_CHAT.matcher(t);
		if (p.find()) setProfile(p.group(1));
		Matcher m = SYPHONED.matcher(t);
		if (!m.find()) return;
		int level = Math.min(MAX_LEVEL, Integer.parseInt(m.group(2)));
		if (!Integer.valueOf(level).equals(current().attributes.put(m.group(1).toLowerCase(Locale.ROOT), level))) {
			version++;
			dirty = true;
		}
	}

	/** Finds "Profile: Blueberry" in the tab list. */
	public void onTabList(Collection<String> lines) {
		for (String l : lines) {
			Matcher m = PROFILE_TAB.matcher(Fmt.stripColor(l).trim());
			if (m.find()) {
				setProfile(m.group(1));
				return;
			}
		}
	}

	void setProfile(String name) {
		if (name.equals(profile)) return;
		// read before the profile was known: it belongs to this one
		Profile early = profile.isEmpty() ? saved.profiles.remove("") : null;
		if (early != null) {
			Profile p = saved.profiles.computeIfAbsent(name, k -> new Profile());
			p.menus.putAll(early.menus);
			p.readAt.putAll(early.readAt);
			p.pages.putAll(early.pages);
			p.attributes.putAll(early.attributes);
			p.levels.putAll(early.levels);
			p.kits.putAll(early.kits);
			dirty = true;
		}
		profile = name;
		version++;
	}

	/** The SkyBlock profile's name ("" until the tab list or chat shows it). */
	public String profile() {
		return profile;
	}

	private Profile current() {
		return saved.profiles.computeIfAbsent(profile, k -> new Profile());
	}

	/** Seen in a menu. "GRIFFIN;4" is a pet with its rarity: a higher rarity counts too. */
	public boolean owns(String id) {
		if (id == null) return false;
		int semi = id.indexOf(';');
		for (Set<String> page : current().menus.values()) {
			if (page.contains(id) || page.contains("STARRED_" + id)) return true;
			if (semi < 0 || !id.substring(semi + 1).matches("\\d")) continue;
			String type = id.substring(0, semi + 1);
			for (int tier = id.charAt(semi + 1) - '0' + 1; tier < TIERS.size(); tier++) if (page.contains(type + tier)) return true;
		}
		return false;
	}

	/** Every page of this menu has been read. */
	public boolean checked(String menu) {
		return pagesRead(menu) > 0 && pagesRead(menu) >= pageCount(menu);
	}

	public int pagesRead(String menu) {
		int n = 0;
		for (String k : current().readAt.keySet()) if (k.startsWith(menu + "#")) n++;
		return n;
	}

	public int pageCount(String menu) {
		return current().pages.getOrDefault(menu, 1);
	}

	/** When the menu was read last, 0 if never. */
	public long readAt(String menu) {
		long at = 0;
		for (Map.Entry<String, Long> e : current().readAt.entrySet()) if (e.getKey().startsWith(menu + "#")) at = Math.max(at, e.getValue());
		return at;
	}

	/** Level of an attribute, or -1 if the Attribute Menu page with it hasn't been read. */
	public int attribute(String name) {
		return current().attributes.getOrDefault(name.toLowerCase(Locale.ROOT), -1);
	}

	/** Goes up with every change. */
	public int version() {
		return version;
	}

	/** The text to save, or null if nothing changed since the last call. */
	public String takeChanges() {
		if (!dirty || file == null) return null;
		dirty = false;
		return new Gson().toJson(saved);
	}

	public void write(String json) {
		try {
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, json);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (Exception e) {
			Errors.once("saving gear.json", e);
		}
	}

	// ------------------------------------------------------------------ attributes in guides

	/** An attribute a guide asks for. maxed: the guide wants level 10. */
	public record Wanted(String attribute, boolean maxed) {}

	/** "Undead Ruler (Zombie Soldier), Warrior or Elite, all maxed" to its attributes. */
	public static List<Wanted> wanted(String text) {
		boolean maxed = text.matches(".*, (?:all )?maxed$");
		List<Wanted> out = new java.util.ArrayList<>();
		for (String part : text.replaceAll(", (?:all )?maxed$", "").replaceAll(", with .*$", "").split(", | or ")) {
			String name = part.replaceAll("\\s*\\(.*?\\)", "").trim();
			if (!name.isEmpty()) out.add(new Wanted(name, maxed));
		}
		return out;
	}
}
