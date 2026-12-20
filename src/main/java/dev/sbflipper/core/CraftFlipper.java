package dev.sbflipper.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Craft flips, forge flips and NPC-shop flips, all priced through a {@link PriceBook}. */
public final class CraftFlipper {
	private CraftFlipper() {}

	public record Flip(
			Recipes.Recipe recipe,
			double cost,           // all inputs for one craft
			double revenue,        // output after tax/fees
			double profit,
			double margin,
			PriceBook.Source sellTo,
			int batch,             // crafts your budget + market volume allow (crafts/NPC); 1 for forge
			double batchProfit,
			double profitPerHour,  // forge: per forge slot. crafts/NPC: profit x crafts per hour (NaN if unknown)
			double craftsPerHour,  // crafts/NPC: how many an hour the market and your budget allow
			boolean speedGuessed,  // AH output with no sales data yet: assumes 1 sale an hour
			int ingredients,       // distinct input items (coins not counted)
			List<String> breakdown) {}

	/** Profit per hour first; unknown (NaN) last. */
	private static final Comparator<Flip> BY_HOUR = Comparator.comparingDouble(
			(Flip f) -> Double.isNaN(f.profitPerHour()) ? Double.NEGATIVE_INFINITY : f.profitPerHour()).reversed();

	public static List<Flip> crafts(Recipes recipes, PriceBook book, FlipConfig cfg) {
		return crafts(recipes, book, cfg, null);
	}

	public static List<Flip> crafts(Recipes recipes, PriceBook book, FlipConfig cfg, PriceHistory history) {
		return run(recipes, book, cfg, history, Recipes.Type.CRAFT, BY_HOUR);
	}

	public static List<Flip> forges(Recipes recipes, PriceBook book, FlipConfig cfg) {
		return run(recipes, book, cfg, null, Recipes.Type.FORGE, BY_HOUR);
	}

	public static List<Flip> npcShops(Recipes recipes, PriceBook book, FlipConfig cfg) {
		return npcShops(recipes, book, cfg, null);
	}

	public static List<Flip> npcShops(Recipes recipes, PriceBook book, FlipConfig cfg, PriceHistory history) {
		return run(recipes, book, cfg, history, Recipes.Type.NPC, Comparator.comparingDouble(Flip::batchProfit).reversed());
	}

	private static List<Flip> run(Recipes recipes, PriceBook book, FlipConfig cfg, PriceHistory history,
								  Recipes.Type type, Comparator<Flip> order) {
		List<Flip> out = new ArrayList<>();
		if (recipes == null) return out;
		Function<String, String> name = id -> recipes.names.getOrDefault(id, Fmt.prettyId(id));
		long now = System.currentTimeMillis();
		for (Recipes.Recipe r : recipes.recipes) {
			if (r.type() != type) continue;
			try {
				Flip f = evaluate(r, book, cfg, name, history, now);
				if (f != null) out.add(f);
			} catch (RuntimeException e) {
				Errors.once("recipe " + r.output(), e); // one odd recipe shouldn't empty the tab
			}
		}
		out.sort(order);
		return out;
	}

	static Flip evaluate(Recipes.Recipe r, PriceBook book, FlipConfig cfg, Function<String, String> name) {
		return evaluate(r, book, cfg, name, null, System.currentTimeMillis());
	}

	static Flip evaluate(Recipes.Recipe r, PriceBook book, FlipConfig cfg, Function<String, String> name,
						 PriceHistory history, long now) {
		if (r.inputs().containsKey(r.output())) return null;
		double minVol = cfg.minWeeklyVolume / 20.0; // ingredients/outputs need *some* bazaar liquidity
		double cost = 0;
		double supplyPerHour = Double.POSITIVE_INFINITY; // crafts an hour the bazaar can supply ingredients for
		int ingredients = 0;
		List<String> lines = new ArrayList<>();
		for (Map.Entry<String, Double> in : r.inputs().entrySet()) {
			String id = in.getKey();
			double qty = in.getValue();
			if (id.equals(Recipes.COINS)) {
				cost += qty;
				lines.add(Fmt.coins(qty) + " coins");
				continue;
			}
			if (id.startsWith("SKYBLOCK_")) return null; // copper, bits, motes, pelts... not coin-priced
			PriceBook.Price p = book.cost(id);
			if (!p.ok()) return null;
			if (p.source() == PriceBook.Source.BZ && p.weeklyVolume() < minVol) return null;
			if (p.source() == PriceBook.Source.BZ) supplyPerHour = Math.min(supplyPerHour, p.weeklyVolume() / 168.0 / qty);
			ingredients++;
			cost += qty * p.value();
			lines.add(fmtQty(qty) + "x " + name.apply(id) + " = " + Fmt.coins(qty * p.value()) + " (" + p.source() + ")");
		}
		if (cost <= 0 || cost > cfg.effectiveBudget()) return null;
		if (!cfg.allowed(Bazaar.neuToBazaar(r.output()), name.apply(r.output()))) return null;

		PriceBook.Price out = book.value(r.output());
		if (!out.ok()) return null;
		if (out.source() == PriceBook.Source.BZ && out.weeklyVolume() < minVol) return null;
		double revenue = r.outputCount() * out.value();
		double profit = revenue - cost;
		if (profit <= 0) return null;

		int batch = 1;
		double perHour = 0, craftsPerHour = Double.NaN;
		boolean guessed = false;
		if (r.type() == Recipes.Type.FORGE) {
			if (profit < cfg.minProfit) return null;
			double hours = Math.max(r.durationSeconds(), 1) / 3600.0;
			perHour = profit / hours;
			craftsPerHour = 1 / hours;
		} else {
			// Crafting is instant, so profit/hr is capped by how fast you can sell the output, how fast the
			// bazaar can supply the ingredients and how many your budget covers (coins come back each sale).
			double affordable = Math.floor(cfg.effectiveBudget() / cost);
			double sellPerHour;
			if (out.source() == PriceBook.Source.BZ) sellPerHour = out.weeklyVolume() / 168.0 / r.outputCount();
			else if (out.source() == PriceBook.Source.NPC) sellPerHour = Double.POSITIVE_INFINITY;
			else {
				double perDay = history == null ? Double.NaN : history.salesPerDay(book.ahKey(r.output()), now);
				if (Double.isNaN(perDay)) perDay = book.salesPerDay(r.output());
				if (Double.isNaN(perDay)) {
					perDay = 24; // no AH sales data yet: assume 1 an hour until the mod has watched a while
					guessed = true;
				}
				sellPerHour = perDay / 24.0;
			}
			craftsPerHour = Math.min(Math.min(sellPerHour, supplyPerHour), affordable);
			perHour = profit * craftsPerHour;
			double marketCap;
			if (out.source() == PriceBook.Source.BZ) marketCap = Math.floor(out.weeklyVolume() / 7.0 / r.outputCount()); // ~1 day of volume
			else if (out.source() == PriceBook.Source.NPC) marketCap = affordable;
			else marketCap = 1; // AH: one at a time
			batch = (int) Math.max(1, Math.min(affordable, marketCap));
			if (profit * batch < cfg.minProfit) return null;
		}
		lines.add("\u2192 " + fmtQty(r.outputCount()) + "x " + name.apply(r.output()) + " = " + Fmt.coins(revenue) + " (" + out.source() + ")");
		return new Flip(r, cost, revenue, profit, profit / cost, out.source(), batch, profit * batch, perHour,
				craftsPerHour, guessed, ingredients, lines);
	}

	private static String fmtQty(double q) {
		return q == Math.rint(q) ? String.valueOf((long) q) : String.valueOf(q);
	}
}
