package dev.sbflipper.core;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What is on your copy of an item, read from its name and description (in a menu, or from SkyCrypt): enchants, reforge,
 * stars and recombobulator. Potato books and gems aren't readable there, so they are never counted for or against you.
 *
 * @param enchants name in lower case to level
 */
public record Kit(String name, Map<String, Integer> enchants, int stars, boolean recombobulated) {
	/** A copy straight from the auction house or crafting table. */
	public static final Kit PLAIN = new Kit("", Map.of(), 0, false);
	private static final List<String> ROMAN = List.of("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X");
	private static final Pattern ENCHANT = Pattern.compile("([A-Z][A-Za-z' -]+) (I|II|III|IV|V|VI|VII|VIII|IX|X)(?: [\\d,.]+[kM]?)?");
	private static final Pattern STARS = Pattern.compile("(\\d+) stars"), MASTER = Pattern.compile("(\\d+) master stars");

	public static Kit of(String displayName, List<String> lore, boolean recombobulated) {
		String name = Fmt.stripColor(displayName).trim();
		Map<String, Integer> enchants = new TreeMap<>();
		for (String raw : lore) {
			String line = Fmt.stripColor(raw).trim();
			if (line.matches("a .*(COMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL).* a")) recombobulated = true; // the scrambled letters around the rarity
			for (String part : line.split(",\\s*")) {
				Matcher m = ENCHANT.matcher(part.trim());
				if (m.matches()) enchants.merge(m.group(1).toLowerCase(Locale.ROOT), ROMAN.indexOf(m.group(2)) + 1, Math::max);
			}
		}
		int stars = (int) name.chars().filter(c -> c == '\u272A').count(); // ✪
		for (int i = 0; i < name.length(); i++) if (name.charAt(i) >= '\u278A' && name.charAt(i) <= '\u278E') stars += name.charAt(i) - '\u278A' + 1; // ➊ to ➎
		return new Kit(name, enchants, stars, recombobulated);
	}

	/** Of two copies, the one with more on it. */
	static Kit better(Kit a, Kit b) {
		return b.worth() > a.worth() ? b : a;
	}

	private int worth() {
		return enchants.values().stream().mapToInt(Integer::intValue).sum() + stars + (recombobulated ? 5 : 0);
	}

	/** How much of an enchant is there ("Growth VI" with Growth V: 5/6). */
	public double enchant(String want) {
		Matcher m = ENCHANT.matcher(want);
		if (!m.matches()) return 0;
		return Math.min(1, enchants.getOrDefault(m.group(1).toLowerCase(Locale.ROOT), 0) / (ROMAN.indexOf(m.group(2)) + 1.0));
	}

	/** How much of an upgrade is there, NaN if the description doesn't tell. */
	private double upgrade(String want) {
		if (want.equals("Recombobulated")) return recombobulated ? 1 : 0;
		if (want.endsWith(" reforge")) return (" " + name.toLowerCase(Locale.ROOT) + " ").contains(" " + want.substring(0, want.length() - 8).toLowerCase(Locale.ROOT) + " ") ? 1 : 0;
		Matcher s = STARS.matcher(want), ms = MASTER.matcher(want);
		if (ms.matches()) return Math.max(0, Math.min(1, (stars - 5) / Double.parseDouble(ms.group(1))));
		if (!s.matches()) return Double.NaN;
		int n = Integer.parseInt(s.group(1));
		return n > 5 && stars == 5 ? Double.NaN : Math.min(1, stars / (double) n); // stars 6 to 10 only change the colour
	}

	/** 0 to 1: how much of what the guide puts on this item is on yours. 1 if the guide asks for nothing readable. */
	public double quality(MoneyMethods.GearItem it) {
		double sum = 0;
		int n = 0;
		for (String e : it.enchants() == null ? List.<String>of() : it.enchants()) {
			sum += enchant(e);
			n++;
		}
		for (String u : it.upgrades() == null ? List.<String>of() : it.upgrades()) {
			double v = upgrade(u);
			if (Double.isNaN(v)) continue;
			sum += v;
			n++;
		}
		return n == 0 ? 1 : sum / n;
	}

	public List<String> missingEnchants(MoneyMethods.GearItem it) {
		return it.enchants() == null ? List.of() : it.enchants().stream().filter(e -> enchant(e) < 1).toList();
	}

	Kit with(List<String> more) {
		Map<String, Integer> m = new TreeMap<>(enchants);
		for (String e : more) {
			Matcher x = ENCHANT.matcher(e);
			if (x.matches()) m.merge(x.group(1).toLowerCase(Locale.ROOT), ROMAN.indexOf(x.group(2)) + 1, Math::max);
		}
		return new Kit(name, m, stars, recombobulated);
	}

	/** Bazaar ids the book of "Legion V" can have: plain, or ultimate. */
	public static List<String> books(String enchant) {
		Matcher m = ENCHANT.matcher(enchant);
		if (!m.matches()) return List.of();
		String key = m.group(1).toUpperCase(Locale.ROOT).replace("'", "").replaceAll("[ -]+", "_");
		int n = ROMAN.indexOf(m.group(2)) + 1;
		return List.of("ENCHANTMENT_" + key + "_" + n, "ENCHANTMENT_ULTIMATE_" + key.replaceFirst("^ULTIMATE_", "") + "_" + n);
	}
}
