package dev.sbflipper.core;

import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Real NEU recipes + a synthetic bazaar: multi-ingredient crafts must show, duplicates collapse, profit/hr caps. */
public class CraftHourTest {
	static int fails;
	static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }

	public static void main(String[] a) throws Exception {
		Path items = Path.of(a[0]);
		ByteArrayOutputStream bos = new ByteArrayOutputStream();
		try (ZipOutputStream z = new ZipOutputStream(bos); var files = Files.list(items)) {
			for (Path p : (Iterable<Path>) files::iterator) {
				z.putNextEntry(new ZipEntry("repo/items/" + p.getFileName()));
				z.write(Files.readAllBytes(p));
				z.closeEntry();
			}
		}
		Recipes rec = Recipes.parseZip(bos.toByteArray());
		long crafts = rec.recipes.stream().filter(r -> r.type() == Recipes.Type.CRAFT).count();
		long multi = rec.recipes.stream().filter(r -> r.type() == Recipes.Type.CRAFT && r.inputs().size() > 1).count();
		Set<String> sig = new HashSet<>();
		boolean dup = false;
		for (Recipes.Recipe r : rec.recipes) dup |= !sig.add(r.type() + "|" + r.output() + "|" + r.outputCount() + "|" + new TreeMap<>(r.inputs()));
		System.out.println("craft recipes: " + crafts + ", multi-ingredient: " + multi);
		check(crafts > 1000 && multi > crafts / 3, "most craft recipes are loaded, multi-ingredient included");
		check(!dup, "no duplicate recipes");

		// Every craft ingredient/output gets a bazaar price; outputs sell for 1.3x their ingredients.
		Map<String, Double> unit = new HashMap<>();
		for (Recipes.Recipe r : rec.recipes) for (String id : r.inputs().keySet()) unit.putIfAbsent(id, 100.0);
		Map<String, Bazaar.Product> products = new HashMap<>();
		for (String id : unit.keySet()) {
			String bz = Bazaar.neuToBazaar(id);
			products.put(bz, new Bazaar.Product(bz, 100, 100.5, 5_000_000, 5_000_000, 50, 50));
		}
		for (Recipes.Recipe r : rec.recipes) {
			if (r.type() != Recipes.Type.CRAFT) continue;
			double cost = 0;
			for (var e : r.inputs().entrySet()) cost += e.getValue() * 100.6;
			String bz = Bazaar.neuToBazaar(r.output());
			double each = cost * 1.3 / r.outputCount();
			products.putIfAbsent(bz, new Bazaar.Product(bz, each * 0.99, each, 168 * 10, 168 * 10, 50, 50)); // ~10/hr
		}
		FlipConfig cfg = new FlipConfig();
		cfg.minProfit = 1;
		cfg.minWeeklyVolume = 0;
		cfg.hidden = new ArrayList<>();
		PriceBook book = new PriceBook(new Bazaar(products, System.currentTimeMillis()), Map.of(), null, cfg);
		List<CraftFlipper.Flip> flips = CraftFlipper.crafts(rec, book, cfg, new PriceHistory());
		long multiFlips = flips.stream().filter(f -> f.ingredients() > 1).count();
		System.out.println("craft flips: " + flips.size() + ", multi-ingredient: " + multiFlips);
		check(multiFlips > 100, "multi-ingredient crafts show up as flips");
		CraftFlipper.Flip top = flips.get(0);
		check(flips.stream().allMatch(f -> !Double.isNaN(f.profitPerHour())), "every bazaar craft has a profit/hr");
		boolean sorted = true;
		for (int i = 1; i < flips.size(); i++) sorted &= flips.get(i - 1).profitPerHour() >= flips.get(i).profitPerHour();
		check(sorted, "default order is profit/hr, high to low");
		// A bazaar output selling ~10 an hour can't do more than ~10 crafts an hour per output unit
		boolean capped = flips.stream().allMatch(f -> {
			Bazaar.Product p = products.get(Bazaar.neuToBazaar(f.recipe().output()));
			return f.craftsPerHour() <= p.minWeeklyVolume() / 168.0 / f.recipe().outputCount() + 1e-6;
		});
		check(capped, "crafts/hr is capped by how fast the output sells (top: " + top.recipe().output() + " " + Fmt.coins(top.profitPerHour()) + "/hr)");
		CraftFlipper.Flip any = flips.stream().filter(f -> f.ingredients() >= 3).findFirst().orElse(null);
		check(any != null && Math.abs(any.profitPerHour() - any.profit() * any.craftsPerHour()) < 1e-6,
				"profit/hr = profit per craft x crafts/hr" + (any == null ? "" : " (" + any.recipe().output() + ", " + any.ingredients() + " ingredients)"));
		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}
}
