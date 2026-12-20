package dev.sbflipper.core;

import java.util.*;

/** Regression: real AH data has items with no category in Hypixel's item list. A recombobulated,
 *  un-enchanted one used to throw a message-less NullPointerException from Set.of(...).contains(null). */
public class NullSafetyTest {
	static int fails;
	static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }

	public static void main(String[] a) {
		HypixelItems items = new HypixelItems(new HashMap<>(), new HashMap<>(), new HashMap<>(Map.of("DIVAN_HELMET", "HELMET")), new HashMap<>());
		UpgradeValuator v = new UpgradeValuator(null, null, items, null, 1.0);
		List<Upgrade> recombOnly = List.of(Upgrade.of(Upgrade.Kind.RECOMBOBULATOR, "RECOMBOBULATOR_3000", 1, "Recombobulated"));
		double val = Double.NaN;
		try { val = v.value("SOME_ITEM_WITHOUT_CATEGORY", recombOnly); } catch (RuntimeException e) { e.printStackTrace(); }
		check(val == 0, "recomb on an item with no category is skipped, no crash");
		try { val = v.value("DIVAN_HELMET", recombOnly); } catch (RuntimeException e) { val = Double.NaN; }
		check(val == 0, "recomb on a listed id with no prices is 0, no crash");
		List<Upgrade> reforge = List.of(Upgrade.of(Upgrade.Kind.REFORGE, null, 1, "Unknown"));
		try { val = v.value("X", reforge); } catch (RuntimeException e) { val = Double.NaN; }
		check(val == 0, "reforge with no stone id and empty stone map, no crash");
		List<Upgrade> ench = List.of(Upgrade.of(Upgrade.Kind.ENCHANT, "ENCHANTMENT_SHARPNESS_6", 1, "Sharpness 6"));
		try { val = v.value(null, ench); } catch (RuntimeException e) { val = Double.NaN; }
		check(val == 0, "null item id, no crash");
		List<Upgrade> withNull = new ArrayList<>(); withNull.add(null); withNull.addAll(recombOnly);
		try { val = v.value("X", withNull); } catch (RuntimeException e) { val = Double.NaN; }
		check(val == 0, "null upgrade entry skipped");

		String d = Errors.describe(new java.util.concurrent.CompletionException(new NullPointerException()));
		check(d.startsWith("NullPointerException"), "error text unwraps: " + d);
		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}
}
