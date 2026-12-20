package dev.sbflipper.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Owns all background work. Nothing here touches Minecraft: results go out through {@link Listener},
 * and the client layer moves them onto the game thread.
 */
public final class FlipperService {
	public interface Listener {
		void onAhFlip(AuctionFlipper.Flip flip);

		void onNotice(String message, boolean error);

		/** One of your bazaar orders lost the top spot. */
		default void onOrderAlert(OrderTracker.Alert alert) {}

		/** A watched item hit its target price. {@code command} opens it (no slash). */
		default void onWatchHit(String title, String message, String command, String itemName, double price) {}
	}

	/** One search result: bazaar prices, or AH cheapest / clean price. */
	public record SearchResult(String id, String name, boolean bazaar, double buy, double sell, double avg24,
							   double salesPerDay, int listings) {}

	/** Where and at what price to sell something you hold. */
	public record SellHint(String market, double listAt, double net, String note) {}

	private static final long REPO_MAX_AGE_MS = TimeUnit.HOURS.toMillis(24);
	private static final long ITEMS_MAX_AGE_MS = TimeUnit.HOURS.toMillis(6);

	private final FlipConfig cfg;
	private final Path dir;
	private final Listener listener;
	private final AuctionIndex ah = new AuctionIndex();
	private final PriceHistory history = new PriceHistory();
	private final OrderTracker orders = new OrderTracker();
	private final Cofl cofl = new Cofl();
	private final Map<String, Long> watchAlerted = new ConcurrentHashMap<>();
	private volatile String mayor = "";
	private volatile long nextElection, nextHistorySave;

	private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(daemon("SBFlipper-sched"));
	private final ExecutorService fetchers = Executors.newFixedThreadPool(3, daemon("SBFlipper-fetch"));
	private final ExecutorService compute = Executors.newSingleThreadExecutor(daemon("SBFlipper-compute"));

	private volatile Bazaar bazaar;
	private volatile Recipes recipes;
	private volatile HypixelItems items;
	private volatile boolean active;

	/** Hypixel replaces the ended-auctions list every 60s; checking at this pace never skips one. */
	private static final long ENDED_POLL_MS = 25_000L;
	private volatile long nextBazaar, nextAhPoll, nextAhFull, nextAhEnded, nextRepo, nextItems;
	private final AtomicBoolean bzBusy = new AtomicBoolean(), ahBusy = new AtomicBoolean(),
			repoBusy = new AtomicBoolean(), itemsBusy = new AtomicBoolean();
	private final Map<String, Long> lastNotice = new ConcurrentHashMap<>();

	public FlipperService(FlipConfig cfg, Path dir, Listener listener) {
		this.cfg = cfg;
		this.dir = dir;
		this.listener = listener;
	}

	public void start() {
		history.load(dir.resolve("history.json.gz"));
		orders.load(dir.resolve("orders.json"));
		nextHistorySave = System.currentTimeMillis() + 600_000;
		if (cfg.useCofl) cofl.readTasks(dir.resolve("skycofl-methods.json"));
		scheduler.scheduleWithFixedDelay(this::tick, 1, 2, TimeUnit.SECONDS);
	}

	public PriceHistory history() {
		return history;
	}

	public OrderTracker orders() {
		return orders;
	}

	public String mayor() {
		return mayor;
	}

	/** Saves history and orders now (game closing). */
	public void saveAll() {
		history.saveIfDirty(dir.resolve("history.json.gz"));
		orders.saveIfDirty(dir.resolve("orders.json"));
	}

	public void saveConfig() {
		cfg.save(dir.resolve("config.json"));
	}

	/** Feed chat messages for the order tracker. */
	public void onChat(String text) {
		if (orders.onChat(text, cfg.bazaarTax(), System.currentTimeMillis())) {
			fetchers.execute(() -> orders.saveIfDirty(dir.resolve("orders.json")));
		}
	}

	public void stop() {
		scheduler.shutdownNow();
		fetchers.shutdownNow();
		compute.shutdownNow();
	}

	/** Called every client tick; polling only happens while active. */
	public void setActive(boolean active) {
		this.active = active;
	}

	public boolean isActive() {
		return active;
	}

	public boolean auctionsReady() {
		return ah.ready();
	}

	/** Refreshes bazaar data and checks for new auctions right away (cheap). */
	public void refreshNow() {
		nextBazaar = 0;
		nextAhPoll = 0;
		if (recipes == null) nextRepo = 0;
		if (items == null) nextItems = 0;
	}

	/** Forces a full auction rescan (~60+ requests). */
	public void rescanAuctionsNow() {
		nextAhFull = 0;
	}

	private void tick() {
		if (!active) return;
		long now = System.currentTimeMillis();
		if (now >= nextItems) runOnce(itemsBusy, this::refreshItems);
		if (now >= nextRepo) runOnce(repoBusy, this::refreshRepo);
		if (now >= nextBazaar) runOnce(bzBusy, this::refreshBazaar);
		if (now >= nextAhPoll || now >= nextAhFull) runOnce(ahBusy, this::refreshAuctions);
		else if (ah.ready() && now >= nextAhEnded) runOnce(ahBusy, this::refreshEndedOnly);
		if (now >= nextElection) {
			nextElection = now + 3_600_000L;
			fetchers.execute(this::refreshElection);
		}
		if (useCofl() && !cofl.paused()) {
			if (now >= nextCofl) runOnce(coflBusy, this::refreshCofl);
			else if (verifyWanted && ah.ready() && now >= nextVerify) runOnce(coflBusy, this::verifyFlips);
		}
		if (now >= nextHistorySave) {
			nextHistorySave = now + 600_000L;
			fetchers.execute(this::saveAll);
		}
	}

	private void refreshElection() {
		try {
			var root = Http.getJson(Http.hypixelBase + "/v2/resources/skyblock/election");
			var m = root.has("mayor") && root.get("mayor").isJsonObject() ? root.getAsJsonObject("mayor") : null;
			String name = m == null ? "" : m.has("name") ? m.get("name").getAsString() : m.has("key") ? m.get("key").getAsString() : "";
			boolean derpy = name.toLowerCase(java.util.Locale.ROOT).contains("derpy");
			boolean changed = derpy != (AuctionFlipper.claimTaxMultiplier > 1);
			AuctionFlipper.claimTaxMultiplier = derpy ? 4 : 1;
			mayor = name;
			if (changed && derpy) listener.onNotice("Derpy is mayor: AH claim tax is 4x, flips account for it.", false);
		} catch (Exception e) {
			nextElection = System.currentTimeMillis() + 600_000L;
		}
	}

	// ------------------------------------------------------------------ SkyCofl

	private final AtomicBoolean coflBusy = new AtomicBoolean();
	private volatile long nextCofl, nextVerify;
	private volatile long nextTasks, nextMarkets;
	private volatile boolean verifyWanted = true;
	/** The Auctions list shows about this many flips before anyone scrolls far. */
	private static final int VERIFY_TOP = 120;
	private static final long ESTIMATE_AGE_MS = 45 * 60_000L;

	public Cofl cofl() {
		return cofl;
	}

	public boolean useCofl() {
		return cfg.useCofl && cofl.enabled();
	}

	private void refreshCofl() {
		long now = System.currentTimeMillis();
		nextCofl = now + 10 * 60_000L;
		try {
			if (now >= nextTasks) {
				cofl.loadTasks(dir.resolve("skycofl-methods.json"));
				nextTasks = now + 30 * 60_000L;
			}
			if (now >= nextMarkets) {
				cofl.loadMarkets();
				nextMarkets = now + 30 * 60_000L;
			}
			cofl.loadSpreads();
			// the best-looking crafts that aren't in the craft list: asked one by one, so only a few
			List<String> ask = async(() -> {
				PriceBook book = priceBook();
				List<CraftFlipper.Flip> l = new ArrayList<>(CraftFlipper.crafts(recipes, book, cfg, history).stream().limit(40).toList());
				l.addAll(CraftFlipper.forges(recipes, book, cfg).stream().limit(20).toList());
				return l.stream().filter(f -> f.sellTo() == PriceBook.Source.AH).map(f -> f.recipe().output()).filter(id -> cofl.market(id) == null).distinct().limit(25).toList();
			}).join();
			for (String id : ask) cofl.loadMarket(id);
			if (!ah.ready() || recipes == null) nextCofl = now + 60_000L; // nothing to look up yet
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			nextCofl = now + 3 * 60_000L;
			Errors.once("SkyCofl", e); // an extra: prices fall back to the mod's own
		}
	}

	/** Asks SkyCofl what the best-looking flips really sell for, until the top of the list has been checked. */
	private void verifyFlips() {
		verifyWanted = false;
		try {
			for (int round = 0; round < 5; round++) {
				long now = System.currentTimeMillis();
				List<AuctionIndex.Listing> ask = async(() -> {
					List<AuctionIndex.Listing> out = new ArrayList<>();
					UpgradeValuator v = valuator();
					HypixelItems it = items;
					for (AuctionFlipper.Flip f : AuctionFlipper.scan(ah, v, cfg, history, it == null ? null : it.categories).flips().stream().limit(VERIFY_TOP).toList()) {
						Cofl.Estimate e = ah.estimate(f.listing().uuid());
						if (f.listing().nbt() != null && (e == null || now - e.at() > ESTIMATE_AGE_MS)) out.add(f.listing());
					}
					return out;
				}).join();
				if (ask.isEmpty()) return;
				estimate(ask);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			verifyWanted = true;
			nextVerify = System.currentTimeMillis() + 60_000;
			Errors.once("SkyCofl prices", e);
		}
	}

	private void estimate(List<AuctionIndex.Listing> ask) throws Exception {
		for (int i = 0; i < ask.size(); i += 50) {
			List<AuctionIndex.Listing> part = ask.subList(i, Math.min(ask.size(), i + 50));
			Map<String, Cofl.Estimate> got = new java.util.HashMap<>();
			long now = System.currentTimeMillis();
			for (AuctionIndex.Listing l : part) got.put(l.uuid(), new Cofl.Estimate(0, 0, 0, now)); // unreadable ones: don't ask again soon
			got.putAll(cofl.estimate(part));
			ah.addEstimates(got);
		}
	}

	/** Median sale of a plain item (SkyCofl), by AH key; null if unknown or turned off. */
	private Cofl.Market market(String key) {
		return useCofl() ? cofl.market(key) : null;
	}

	private void runOnce(AtomicBoolean busy, Runnable job) {
		if (!busy.compareAndSet(false, true)) return;
		fetchers.execute(() -> {
			try {
				job.run();
			} finally {
				busy.set(false);
			}
		});
	}

	// ------------------------------------------------------------------ jobs

	private void refreshBazaar() {
		long now = System.currentTimeMillis();
		try {
			boolean first = bazaar == null;
			Bazaar bz = Bazaar.parse(Http.getJson(Http.hypixelBase + "/v2/skyblock/bazaar"));
			bazaar = bz;
			history.recordBazaar(bz, now);
			if (first) revalueAuctions();
			for (OrderTracker.Alert a : orders.check(bz, this::idForName)) if (cfg.orderAlerts) listener.onOrderAlert(a);
			checkBazaarWatches(bz, now);
			nextBazaar = now + Math.max(20, cfg.bazaarPollSeconds) * 1000L;
		} catch (Exception e) {
			nextBazaar = now + 30_000;
			Errors.once("bazaar", e);
			error("bazaar", "Bazaar fetch failed: " + Errors.describe(e));
		}
	}

	private void refreshItems() {
		long now = System.currentTimeMillis();
		try {
			items = HypixelItems.parse(Http.getJson(Http.hypixelBase + "/v2/resources/skyblock/items"));
			revalueAuctions();
			nextItems = now + ITEMS_MAX_AGE_MS;
		} catch (Exception e) {
			nextItems = now + 120_000;
			Errors.once("items", e);
			error("items", "Item list fetch failed: " + Errors.describe(e));
		}
	}

	private void refreshRepo() {
		long now = System.currentTimeMillis();
		Path zip = dir.resolve("neu-repo.zip");
		try {
			boolean fresh = Files.exists(zip) && now - Files.getLastModifiedTime(zip).toMillis() < REPO_MAX_AGE_MS;
			if (!fresh) {
				try {
					byte[] data = Http.getBytes(Http.neuRepoZip);
					Files.createDirectories(dir);
					Files.write(zip, data);
				} catch (Exception e) {
					if (!Files.exists(zip)) throw e;
					Errors.once("repo-dl", e);
			error("repo-dl", "Recipe download failed, using cached copy: " + Errors.describe(e));
				}
			}
			recipes = Recipes.parseZip(Files.readAllBytes(zip));
			revalueAuctions();
			nextRepo = now + REPO_MAX_AGE_MS;
		} catch (Exception e) {
			nextRepo = now + 300_000;
			Errors.once("repo", e);
			error("repo", "Recipe data unavailable (craft/forge/NPC flips off): " + Errors.describe(e));
		}
	}

	/** Drops sold auctions and records their prices. */
	private void refreshEnded(long now) throws Exception {
		nextAhEnded = now + ENDED_POLL_MS;
		for (AuctionIndex.Sold sold : ah.pollEnded(valuator())) {
			history.recordSale(sold.key(), now);
			history.recordSalePrice(sold.key(), sold.cleanPrice(), now);
		}
	}

	private void refreshEndedOnly() {
		try {
			refreshEnded(System.currentTimeMillis());
		} catch (Exception e) {
			Errors.once("ah-ended", e); // the next poll retries in 25s and reports lasting failures
		}
	}

	private void refreshAuctions() {
		long now = System.currentTimeMillis();
		try {
			if (!ah.ready() || now >= nextAhFull) {
				boolean first = !ah.ready();
				int n = ah.fullScan();
				// two passes: the first prices clean items, the second can then value AH-only upgrades
				ah.recomputeStats(valuator());
				ah.recomputeStats(valuator());
				history.recordAuctions(ah.stats(), cfg.minListings, System.currentTimeMillis());
				nextAhFull = System.currentTimeMillis() + Math.max(5, cfg.ahFullScanMinutes) * 60_000L;
				nextAhPoll = System.currentTimeMillis() + Math.max(20, cfg.ahPollSeconds) * 1000L;
				verifyWanted = true;
				if (first) listener.onNotice("Auction index ready: " + n + " BIN listings. Snipe alerts are " + (cfg.ahAlerts ? "on." : "off."), false);
				return;
			}
			refreshEnded(now);
			history.recordPoll(now);
			ah.expire(now);
			List<AuctionIndex.Listing> fresh = ah.pollNew();
			UpgradeValuator valuator = valuator();
			ah.recomputeStats(valuator);
			history.recordAuctions(ah.stats(), cfg.minListings, now);
			nextAhPoll = now + Math.max(20, cfg.ahPollSeconds) * 1000L;
			if (cfg.ahAlerts) {
				Map<String, AuctionIndex.KeyStats> stats = ah.stats();
				java.util.function.Function<AuctionIndex.Listing, AuctionFlipper.Flip> judge = l -> AuctionFlipper.evaluate(l, stats.get(l.key()), ah.recentMedian(l.key()),
						ah.upgradeValue(l), valuator, cfg, history, now, Math.max(0, cfg.snipeMinProfit), ah.estimate(l.uuid()));
				List<AuctionIndex.Listing> hits = fresh.stream().filter(l -> judge.apply(l) != null).toList();
				if (!hits.isEmpty() && useCofl() && !cofl.paused()) {
					try {
						estimate(hits.subList(0, Math.min(50, hits.size()))); // checked before the alert, not after
					} catch (InterruptedException e) {
						throw e;
					} catch (Exception e) {
						Errors.once("SkyCofl prices", e); // alert on our own price
					}
				}
				for (AuctionIndex.Listing l : hits) {
					AuctionFlipper.Flip f = judge.apply(l);
					if (f != null && ah.markAlerted(l.uuid())) listener.onAhFlip(f);
				}
			}
			verifyWanted = true;
			checkAuctionWatches(fresh);
		} catch (Exception e) {
			nextAhPoll = now + 60_000;
			if (!ah.ready()) nextAhFull = now + 120_000;
			Errors.once("ah", e);
			error("ah", "Auction fetch failed: " + Errors.describe(e));
		}
	}

	// ------------------------------------------------------------------ watchlist

	public synchronized void addWatch(String name, String id, boolean bazaarItem, double target) {
		removeWatch(name);
		FlipConfig.Watch w = new FlipConfig.Watch();
		w.name = name;
		w.id = id;
		w.bazaar = bazaarItem;
		w.target = target;
		cfg.watchlist.add(w);
		saveConfig();
	}

	public synchronized boolean removeWatch(String name) {
		boolean removed = cfg.watchlist.removeIf(w -> w.name.equalsIgnoreCase(name));
		if (removed) saveConfig();
		return removed;
	}

	/** Current price of a watched item: bazaar lowest sell offer, or cheapest matching BIN (NaN if unknown). */
	public double currentPrice(FlipConfig.Watch w) {
		if (w.bazaar) {
			Bazaar bz = bazaar;
			Bazaar.Product p = bz == null || w.id == null ? null : bz.get(w.id);
			return p == null ? Double.NaN : p.topSellOffer();
		}
		double best = Double.NaN;
		for (AuctionIndex.Listing l : ah.listings()) {
			boolean match = (w.id != null && l.key().equals(w.id)) || (l.name() != null && l.name().equalsIgnoreCase(w.name));
			if (match && (Double.isNaN(best) || l.price() < best)) best = l.price();
		}
		return best;
	}

	public FlipConfig.Watch findWatch(String name) {
		for (FlipConfig.Watch w : new ArrayList<>(cfg.watchlist)) if (w.name.equalsIgnoreCase(name)) return w;
		return null;
	}

	private void checkBazaarWatches(Bazaar bz, long now) {
		for (FlipConfig.Watch w : new ArrayList<>(cfg.watchlist)) {
			if (!w.bazaar || w.id == null) continue;
			Bazaar.Product p = bz.get(w.id);
			if (p == null || Double.isNaN(p.topSellOffer())) continue;
			String k = "bz:" + w.name;
			if (p.topSellOffer() <= w.target) {
				Long last = watchAlerted.get(k);
				if (last == null || now - last > 30 * 60_000L) {
					watchAlerted.put(k, now);
					if (cfg.watchAlerts) listener.onWatchHit("Watch: " + w.name, Fmt.coins(p.topSellOffer()) + " (target " + Fmt.coins(w.target) + ")",
							"bz " + w.name, w.name, p.topSellOffer());
				}
			} else if (p.topSellOffer() > w.target * 1.02) {
				watchAlerted.remove(k);
			}
		}
	}

	private void checkAuctionWatches(List<AuctionIndex.Listing> fresh) {
		if (cfg.watchlist.isEmpty()) return;
		for (AuctionIndex.Listing l : fresh) {
			for (FlipConfig.Watch w : new ArrayList<>(cfg.watchlist)) {
				if (w.bazaar) continue;
				boolean match = (w.id != null && l.key().equals(w.id)) || (l.name() != null && l.name().equalsIgnoreCase(w.name));
				if (!match || l.price() > w.target) continue;
				if (watchAlerted.putIfAbsent("ah:" + l.uuid(), System.currentTimeMillis()) != null) continue;
				if (cfg.watchAlerts) listener.onWatchHit("Watch: " + (l.name() == null ? w.name : l.name()),
						Fmt.coins(l.price()) + " (target " + Fmt.coins(w.target) + ")", "viewauction " + l.uuid(), l.name(), l.price());
			}
		}
		long now = System.currentTimeMillis();
		watchAlerted.values().removeIf(t -> now - t > 6 * 3_600_000L);
	}

	// ------------------------------------------------------------------ search and sell hints

	public CompletableFuture<List<SearchResult>> search(String query) {
		return async(() -> {
			List<SearchResult> out = new ArrayList<>();
			String q = query.trim().toLowerCase(java.util.Locale.ROOT);
			if (q.length() < 2) return out;
			HypixelItems it = items;
			Bazaar bz = bazaar;
			Map<String, AuctionIndex.KeyStats> stats = ah.stats();
			long now = System.currentTimeMillis();
			Map<String, String> candidates = new java.util.LinkedHashMap<>();
			if (it != null) it.names.forEach((id, n) -> { if (n.toLowerCase(java.util.Locale.ROOT).contains(q)) candidates.put(id, n); });
			if (bz != null) for (String id : bz.products.keySet()) {
				String n = name(id);
				if (n.toLowerCase(java.util.Locale.ROOT).contains(q)) candidates.putIfAbsent(id, n);
			}
			for (Map.Entry<String, String> c : candidates.entrySet()) {
				String id = c.getKey();
				Bazaar.Product p = bz == null ? null : bz.get(id);
				if (p != null && p.hasBoth()) {
					out.add(new SearchResult(id, c.getValue(), true, p.topSellOffer(), p.topBuyOrder(),
							history.bzSellAvg(id, 24, now), Double.NaN, 0));
				} else {
					AuctionIndex.KeyStats s = stats.get(id);
					if (s == null) continue;
					out.add(new SearchResult(id, c.getValue(), false, s.cheapest().price(), Math.min(s.baseLow(), s.cheapest().price()),
							history.ahAvg(id, 24, now), history.salesPerDay(id, now), s.count()));
				}
			}
			out.sort((a, b) -> {
				boolean as = a.name().toLowerCase(java.util.Locale.ROOT).startsWith(q), bs = b.name().toLowerCase(java.util.Locale.ROOT).startsWith(q);
				if (as != bs) return as ? -1 : 1;
				return Integer.compare(a.name().length(), b.name().length());
			});
			return out.size() > 60 ? new ArrayList<>(out.subList(0, 60)) : out;
		});
	}

	/** Suggested listing for an item you hold: bazaar sell offer, or lowest BIN of the same name minus 1. */
	public SellHint sellHint(String itemName) {
		String id = idForName(itemName);
		Bazaar bz = bazaar;
		if (id != null && bz != null) {
			Bazaar.Product p = bz.get(id);
			if (p != null && !Double.isNaN(p.topSellOffer()) && p.topSellOffer() > Bazaar.STEP) {
				double at = p.topSellOffer() - Bazaar.STEP;
				return new SellHint("BZ", at, at * (1 - cfg.bazaarTax()), "sell offer just under the lowest");
			}
		}
		double lowest = Double.MAX_VALUE;
		int count = 0;
		for (AuctionIndex.Listing l : ah.listings()) {
			if (l.name() != null && l.name().equalsIgnoreCase(itemName)) {
				count++;
				lowest = Math.min(lowest, l.price());
			}
		}
		if (count == 0 && id != null) {
			AuctionIndex.KeyStats s = ah.stats().get(id);
			if (s != null) {
				lowest = s.cheapest().price();
				count = s.count();
			}
		}
		if (count == 0) return null;
		double at = Math.max(1, lowest - 1);
		return new SellHint("AH", at, at * (1 - AuctionFlipper.ahFee(at)), "lowest BIN minus 1 (" + count + " listed)");
	}

	/** Re-values AH upgrades when price/item/reforge data arrives after the auction scan. */
	private void revalueAuctions() {
		if (ah.ready()) ah.recomputeStats(valuator());
	}

	private void error(String key, String msg) {
		long now = System.currentTimeMillis();
		Long last = lastNotice.get(key);
		if (last != null && now - last < 300_000) return; // at most once per 5 min per source
		lastNotice.put(key, now);
		listener.onNotice(msg, true);
	}

	// ------------------------------------------------------------------ queries (run off-thread)

	private <T> CompletableFuture<T> async(Supplier<T> s) {
		return CompletableFuture.supplyAsync(s, compute);
	}

	/** Upgrade prices from the current bazaar, AH, item data and reforge table. */
	public UpgradeValuator valuator() {
		Recipes r = recipes;
		double factor = Math.max(0.1, Math.min(2.0, cfg.upgradeValueFactor));
		ah.upgradeCap = Math.max(0, Math.min(5, cfg.upgradeCap));
		return new UpgradeValuator(bazaar, ah.stats(), items, r == null ? null : r.reforgeStones, factor);
	}

	/** Writes every listing matching {@code query} with its price breakdown, for checking odd estimates. */
	public CompletableFuture<Integer> debugDump(String query, java.nio.file.Path file) {
		return async(() -> {
			String q = query.trim().toLowerCase(java.util.Locale.ROOT);
			UpgradeValuator v = valuator();
			ah.recomputeStats(v);
			long now = System.currentTimeMillis();
			List<AuctionIndex.Listing> found = new ArrayList<>();
			for (AuctionIndex.Listing l : ah.listings()) {
				String n = l.name() == null ? "" : l.name().toLowerCase(java.util.Locale.ROOT);
				if (n.contains(q) || (l.id() != null && l.id().toLowerCase(java.util.Locale.ROOT).contains(q.replace(' ', '_')))) found.add(l);
			}
			found.sort(java.util.Comparator.comparingDouble(AuctionIndex.Listing::price));
			StringBuilder sb = new StringBuilder();
			sb.append("SkyBlock Flipper debug: \"").append(query).append("\"  ").append(new java.util.Date(now)).append('\n');
			sb.append("matches: ").append(found.size()).append(" BIN listings (cheapest 60 shown)  upgrade factor ")
					.append(cfg.upgradeValueFactor).append("  upgrade cap ").append(ah.upgradeCap).append("x cheapest  mayor ").append(mayor).append("\n\n");
			java.util.Set<String> keys = new java.util.LinkedHashSet<>();
			for (AuctionIndex.Listing l : found) keys.add(l.key());
			Map<String, AuctionIndex.KeyStats> stats = ah.stats();
			for (String k : keys) {
				AuctionIndex.KeyStats s = stats.get(k);
				if (s == null) continue;
				sb.append("KEY ").append(k).append("  listings ").append(s.count()).append("  cheapest ").append(Fmt.coins(s.cheapest().price()))
						.append("  clean low ").append(Fmt.coins(s.baseLow())).append("  clean 2nd ").append(Fmt.coins(s.baseSecond()))
						.append("  recent sales median ").append(Fmt.coins(ah.recentMedian(k))).append(" (").append(ah.salesCount(k)).append(" sales)")
						.append("  sales/day ").append(Fmt.coins(history.salesPerDay(k, now))).append('\n');
			}
			sb.append('\n');
			int shown = 0;
			for (AuctionIndex.Listing l : found) {
				if (shown++ >= 60) break;
				double raw = ah.rawUpgradeValue(l), counted = ah.upgradeValue(l);
				sb.append(Fmt.coins(l.price())).append("  ").append(l.name()).append("  [").append(l.tier()).append("]  key ").append(l.key())
						.append("  /viewauction ").append(l.uuid()).append('\n');
				sb.append("    upgrades on paper ").append(Fmt.coins(raw)).append("  counted ").append(Fmt.coins(counted)).append('\n');
				for (UpgradeValuator.Line line : v.breakdown(l.id(), l.upgrades())) {
					sb.append("      ").append(line.label()).append(": ").append(Fmt.coins(line.value())).append('\n');
				}
				for (Upgrade u : l.upgrades()) {
					sb.append("      raw ").append(u.kind()).append(' ').append(u.priceId()).append(" x").append(u.count()).append('\n');
				}
				AuctionFlipper.Flip f = AuctionFlipper.evaluate(l, stats.get(l.key()), ah.recentMedian(l.key()), counted, v, cfg, history, now);
				sb.append(f == null ? "    not a flip with your filters\n" : "    FLIP value " + Fmt.coins(f.value()) + " (clean " + Fmt.coins(f.base())
						+ " + upgrades " + Fmt.coins(f.upgradeValue()) + ")  profit " + Fmt.coins(f.profit()) + "\n");
			}
			try {
				java.nio.file.Files.createDirectories(file.getParent());
				java.nio.file.Files.writeString(file, sb.toString());
			} catch (java.io.IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
			return found.size();
		});
	}

	private volatile MoneyMethods money;

	/** Money-making methods priced with the current bazaar, NPC prices and recipes. */
	public CompletableFuture<List<MoneyMethods.Result>> moneyMethods() {
		return async(() -> {
			Recipes r = recipes;
			return withTracked(money().compute(moneyPricer(), r == null ? null : r.mobDrops, mayor));
		});
	}

	private List<MoneyMethods.Result> withTracked(List<MoneyMethods.Result> own) {
		return useCofl() ? TrackedMethods.merge(own, cofl.tasks(), cofl::setups, money(), this::neuId) : own;
	}

	/** Loads a method's gear levels from SkyCofl; completes with true when there is something new to show. */
	public CompletableFuture<Boolean> loadSetups(String slug) {
		if (slug == null || !useCofl() || cofl.paused() || cofl.setups(slug) != null) return CompletableFuture.completedFuture(false);
		return CompletableFuture.supplyAsync(() -> {
			try {
				cofl.loadSetups(slug);
				return true;
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (Exception e) {
				Errors.once("SkyCofl gear", e);
			}
			return false;
		}, scheduler);
	}

	private final AtomicBoolean skyCryptBusy = new AtomicBoolean();

	public boolean skyCryptBusy() {
		return skyCryptBusy.get();
	}

	/** Your profile from SkyCrypt, with the ids of everything you own. Only on your click or when you open the tab. */
	public CompletableFuture<SkyCryptGear> lookupProfile(String uuid, String profile) {
		if (!skyCryptBusy.compareAndSet(false, true)) return CompletableFuture.failedFuture(new java.io.IOException("Already looking it up"));
		String key = cfg.skyCryptKey == null ? "" : cfg.skyCryptKey.trim();
		return CompletableFuture.supplyAsync(() -> {
			try {
				SkyCrypt.Profile p = SkyCrypt.lookup(uuid, profile, key);
				return new SkyCryptGear(p, SkyCrypt.ids(p, this::idForName), SkyCrypt.kits(p, this::idForName));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new java.util.concurrent.CompletionException(e);
			} catch (java.io.IOException e) {
				throw new java.util.concurrent.CompletionException(e);
			} finally {
				skyCryptBusy.set(false);
			}
		}, scheduler);
	}

	public record SkyCryptGear(SkyCrypt.Profile profile, java.util.Set<String> ids, Map<String, Kit> kits) {}

	public Map<String, Recipes.MobDrops> mobDrops() {
		Recipes r = recipes;
		return r == null ? null : r.mobDrops;
	}

	/** Icon data for an item id (NEU's, or a bazaar id) from the NEU repo and Hypixel's item list, or null. */
	public Recipes.Icon icon(String id) {
		Recipes r = recipes;
		HypixelItems it = items;
		if (id == null) return null;
		String neu = neuId(id);
		Recipes.Icon a = r == null ? null : r.icons.get(neu), b = it == null ? null : it.icons.get(Bazaar.neuToBazaar(neu));
		if (a == null) a = r == null ? null : r.icons.get(id);
		if (a == null || b == null) return a == null ? b : a;
		return a.packModel() == null && b.packModel() != null ? new Recipes.Icon(a.model(), b.packModel(), a.texture(), a.color(), a.glint()) : a;
	}

	/** Both item lists are loaded: an icon that is still missing won't turn up later. */
	public boolean iconsReady() {
		return recipes != null && items != null;
	}

	/** Bazaar and SkyCofl ids to NEU ids: ENCHANTMENT_SHARPNESS_5, SHARD_GHOST, INK_SACK:3, PET_BAL. */
	public String neuId(String id) {
		if (id.startsWith("ENCHANTMENT_")) return id.substring(12).replaceFirst("_(\\d+)$", ";$1");
		if (id.startsWith("SHARD_")) {
			String mob = id.substring(6).replace('_', ' ');
			for (Recipes.Shard s : shards().values()) if (s.name().equalsIgnoreCase(mob)) return s.id();
			return id;
		}
		if (id.startsWith("PET_") && !id.startsWith("PET_ITEM_") && recipes != null) {
			for (int tier = 5; tier >= 0; tier--) if (recipes.icons.containsKey(id.substring(4) + ";" + tier)) return id.substring(4) + ";" + tier;
		}
		return Bazaar.bazaarToNeu(id);
	}

	/** Attribute names (lower case) to their shards; empty until the NEU repo is loaded. */
	public Map<String, Recipes.Shard> shards() {
		Recipes r = recipes;
		return r == null ? Map.of() : r.shards;
	}


	public MoneyMethods money() {
		MoneyMethods m = money;
		if (m == null) money = m = MoneyMethods.load();
		return m;
	}

	public MoneyMethods.Pricer moneyPricer() {
		long now = System.currentTimeMillis();
		return new MoneyMethods.Pricer(bazaar, items, recipes, cfg.bazaarTax(), ah.stats(), cfg.minListings, key -> {
			double v = history.saleMedian(key, now);
			Cofl.Market m = Double.isNaN(v) ? market(key) : null;
			if (m != null) v = m.median();
			if (Double.isNaN(v) && useCofl()) v = cofl.dropPrice(key);
			return v;
		});
	}

	public boolean pricesReady() {
		return bazaar != null;
	}

	public PriceBook priceBook() {
		return new PriceBook(bazaar, ah.stats(), items, cfg, this::market);
	}

	public CompletableFuture<List<BazaarFlipper.Flip>> bazaarFlips() {
		return async(() -> BazaarFlipper.find(bazaar, cfg, history, this::name, useCofl() ? cofl.manipulated() : java.util.Set.of()));
	}

	/** The Auctions list, through your settings and that tab's filters. */
	public CompletableFuture<AuctionFlipper.Scan> auctionFlips() {
		return async(() -> {
			if (!ah.ready()) return AuctionFlipper.Scan.EMPTY;
			UpgradeValuator v = valuator();
			ah.recomputeStats(v); // ~0.1s; picks up the latest prices and settings
			HypixelItems it = items;
			AuctionFlipper.Scan scan = AuctionFlipper.scan(ah, v, cfg, history, it == null ? null : it.categories);
			for (AuctionFlipper.Flip f : scan.flips().subList(0, Math.min(VERIFY_TOP, scan.flips().size()))) {
				if (f.listing().nbt() != null && ah.estimate(f.listing().uuid()) == null) verifyWanted = true; // new filters bring up new flips
			}
			return scan;
		});
	}

	// ------------------------------------------------------------------ AI helper (optional, runs on this PC in Ollama)

	private volatile List<String> aiModels;
	private volatile boolean aiChecked;
	private volatile boolean aiAsking;
	private volatile MarketAdvisor.Advice advice;
	private volatile String aiError;

	/** Looks for Ollama and its models in the background. */
	public CompletableFuture<Void> checkAi() {
		return CompletableFuture.runAsync(() -> {
			try {
				aiModels = MarketAdvisor.models();
				aiChecked = true;
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}, fetchers);
	}

	/** False until the first check has finished. */
	public boolean aiChecked() {
		return aiChecked;
	}

	/** Ollama answered the last check (it may still have no models). */
	public boolean aiRunning() {
		return aiModels != null;
	}

	/** The model that will be used, or null if there is none. */
	public String aiModel() {
		return MarketAdvisor.choose(aiModels, cfg.aiModel);
	}

	/** Moves to the next ({@code by} 1) or previous (-1) installed model. */
	public void nextAiModel(int by) {
		List<String> l = aiModels;
		if (l == null || l.isEmpty()) return;
		cfg.aiModel = l.get(Math.floorMod(l.indexOf(aiModel()) + by, l.size()));
		saveConfig();
	}

	public boolean aiAsking() {
		return aiAsking;
	}

	public MarketAdvisor.Advice advice() {
		return advice;
	}

	public String aiError() {
		return aiError;
	}

	/** Gives the current market list to the AI once. Only ever called from the button. */
	public synchronized void askAi() {
		String model = aiModel();
		if (model == null || aiAsking) return;
		if (!pricesReady()) {
			aiError = "Prices are still loading. Try again in a moment.";
			return;
		}
		aiAsking = true;
		aiError = null;
		async(this::market).thenAcceptAsync(m -> {
			try {
				advice = MarketAdvisor.ask(model, m.json(cfg.effectiveBudget(), mayor), m.candidates);
			} catch (MarketAdvisor.AdvisorException e) {
				aiError = e.getMessage();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}, fetchers).whenComplete((x, err) -> {
			if (err != null) {
				Errors.once("ask-ai", err);
				aiError = "Couldn't prepare the market data (details in the game log)";
			}
			aiAsking = false;
		});
	}

	/** Top flips, bazaar movers and money methods, as the list the AI picks from. Kept short: small models lose track of long lists. */
	MarketAdvisor.Market market() {
		MarketAdvisor.Market m = new MarketAdvisor.Market();
		long now = System.currentTimeMillis();
		if (ah.ready()) {
			UpgradeValuator v = valuator();
			ah.recomputeStats(v);
			AuctionFlipper.find(ah, v, cfg, history).stream().limit(15).forEach(f -> m.add("auction",
					f.listing().name() == null ? Fmt.prettyId(f.listing().id()) : f.listing().name(), f.listing().price(), f.profit(),
					"viewauction " + f.listing().uuid(), null, "value", f.value(), "upgrades_value", f.upgradeValue(), "sales_per_day", f.salesPerDay(),
					"avg7", f.avg7(), "evidence", f.evidence(), "listings", f.listings(), "spike", f.spike()));
		}
		BazaarFlipper.find(bazaar, cfg, history, this::name, useCofl() ? cofl.manipulated() : java.util.Set.of()).stream().limit(15).forEach(f -> m.add("bazaar", name(f.id()), f.buyAt(), f.profitPerItem(),
				"bz " + name(f.id()), null, "sell_at", f.sellAt(), "items_per_hour", f.hourlyVolume(), "per_hour", f.coinsPerHour(), "avg7", f.avg7Sell(),
				"competing_orders", f.buyOrders() + f.sellOffers(), "spike", f.spike()));
		PriceBook book = priceBook();
		crafts(m, "craft", CraftFlipper.crafts(recipes, book, cfg, history), 8);
		crafts(m, "forge", CraftFlipper.forges(recipes, book, cfg), 8);
		record Move(Bazaar.Product p, double avg7, double pct) {}
		Bazaar bz = bazaar;
		List<Move> moves = new ArrayList<>();
		if (bz != null) for (Bazaar.Product p : bz.products.values()) {
			if (!p.hasBoth() || p.minWeeklyVolume() < cfg.minWeeklyVolume || history.bzCoverage(p.id(), now) < 24) continue;
			double avg = history.bzSellAvg(p.id(), 168, now), pct = (p.topSellOffer() / avg - 1) * 100;
			if (Math.abs(pct) >= 5) moves.add(new Move(p, avg, pct));
		}
		moves.sort(java.util.Comparator.comparingDouble((Move x) -> Math.abs(x.pct())).reversed());
		for (Move x : moves.subList(0, Math.min(8, moves.size()))) m.add("mover", name(x.p().id()), x.p().topSellOffer(), Double.NaN,
				"bz " + name(x.p().id()), null, "avg7", x.avg7(), "change7_pct", x.pct(), "items_per_week", x.p().minWeeklyVolume());
		Recipes r = recipes;
		List<MoneyMethods.Result> methods = new ArrayList<>(withTracked(money().compute(moneyPricer(), r == null ? null : r.mobDrops, mayor)));
		methods.removeIf(x -> x.note() != null && x.note().startsWith("Only while"));
		methods.removeIf(x -> x.tracked() != null && x.tracked().few() || x.main() == null);
		methods.sort(java.util.Comparator.comparingDouble((MoneyMethods.Result x) -> -x.main().coinsPerHour()));
		Map<String, Integer> perCategory = new java.util.HashMap<>(); // else 12 gemstones crowd out the rest
		for (MoneyMethods.Result x : methods) {
			if (perCategory.merge(x.category(), 1, Integer::sum) > 3) continue;
			MoneyMethods.TierResult mid = x.tier("Mid"), late = x.tier("Late"), avg = x.tier(TrackedMethods.AVERAGE);
			if (mid == null && late == null && avg == null) continue;
			m.add("method", x.name(), Double.NaN, Double.NaN, null, x.id(), "needs", x.requirements(), "per_hour_mid_gear", mid == null ? null : mid.coinsPerHour(),
					"per_hour_late_gear", late == null ? null : late.coinsPerHour(), "per_hour_average_player", avg == null ? null : avg.coinsPerHour(), "estimate", (late != null ? late : mid != null ? mid : avg).estimate());
		}
		return m;
	}

	private void crafts(MarketAdvisor.Market m, String kind, List<CraftFlipper.Flip> flips, int max) {
		for (CraftFlipper.Flip f : flips.subList(0, Math.min(max, flips.size()))) {
			String n = name(f.recipe().output());
			boolean forge = kind.equals("forge");
			String id = f.recipe().output();
			m.add(kind, n, f.cost(), f.profit(), "viewrecipe " + (id.indexOf(';') >= 0 ? id : Bazaar.neuToBazaar(id)), null,
					"per_hour", f.profitPerHour(), "sell_on", f.sellTo(), "hours", forge ? f.recipe().durationSeconds() / 3600.0 : null,
					"daily_batch", forge ? null : f.batch(), "daily_batch_profit", forge ? null : f.batchProfit());
		}
	}

	public CompletableFuture<List<CraftFlipper.Flip>> craftFlips() {
		return async(() -> CraftFlipper.crafts(recipes, priceBook(), cfg, history));
	}

	public CompletableFuture<List<CraftFlipper.Flip>> forgeFlips() {
		return async(() -> CraftFlipper.forges(recipes, priceBook(), cfg));
	}

	public CompletableFuture<List<CraftFlipper.Flip>> npcShopFlips() {
		return async(() -> CraftFlipper.npcShops(recipes, priceBook(), cfg, history));
	}

	/** Bazaar -> NPC: buy on the bazaar, sell to any NPC. No tax on NPC sales. */
	public CompletableFuture<List<NpcFlip>> bazaarToNpcFlips() {
		return async(() -> {
			List<NpcFlip> out = new ArrayList<>();
			Bazaar bz = bazaar;
			HypixelItems it = items;
			if (bz == null || it == null) return out;
			for (Bazaar.Product p : bz.products.values()) {
				Double npc = it.npcSell.get(p.id());
				if (npc == null) continue;
				double buy = p.buyCost(cfg.orderMode());
				if (Double.isNaN(buy) || buy <= 0 || buy > cfg.effectiveBudget()) continue;
				if (!cfg.allowed(p.id(), name(p.id()))) continue;
				double profit = npc - buy;
				if (profit <= 0) continue;
				double weekly = cfg.orderMode() ? p.instaSellWeek() : p.instaBuyWeek();
				double perDay = Math.min(Math.floor(cfg.effectiveBudget() / buy), weekly / 7.0);
				if (profit * perDay < cfg.minProfit) continue;
				out.add(new NpcFlip(p.id(), buy, npc, profit, profit / buy, perDay, profit * perDay));
			}
			out.sort((a, b) -> Double.compare(b.dailyProfit(), a.dailyProfit()));
			return out;
		});
	}

	public record NpcFlip(String bazaarId, double buyAt, double npcPrice, double profit, double margin,
						  double unitsPerDay, double dailyProfit) {}

	// ------------------------------------------------------------------ info

	private volatile Map<String, String> nameToId = Map.of();
	private volatile HypixelItems nameMapSource;

	/** Hypixel item id for a display name ("Enchanted Diamond" -> ENCHANTED_DIAMOND), or null. */
	public String idForName(String name) {
		HypixelItems it = items;
		if (it == null || name == null) return null;
		if (it != nameMapSource) {
			Map<String, String> m = new java.util.HashMap<>();
			it.names.forEach((id, n) -> m.putIfAbsent(n.toLowerCase(java.util.Locale.ROOT), id));
			nameToId = m;
			nameMapSource = it;
		}
		return nameToId.get(Fmt.stripColor(name).trim().toLowerCase(java.util.Locale.ROOT));
	}

	/** What one of this item sells for right now, after tax (0 if unknown). Used for items you're holding. */
	public double estimateValueByName(String name) {
		String id = idForName(name);
		if (id == null) return 0;
		PriceBook.Price p = priceBook().value(Bazaar.bazaarToNeu(id));
		return p.ok() ? p.value() : 0;
	}

	/** Display name for a bazaar/Hypixel id or a NEU id. */
	public String name(String id) {
		HypixelItems it = items;
		if (it != null) {
			String n = it.names.get(id);
			if (n == null) n = it.names.get(Bazaar.neuToBazaar(id));
			if (n != null) return n;
		}
		Recipes r = recipes;
		if (r != null) {
			String n = r.names.get(Bazaar.bazaarToNeu(id));
			if (n == null) n = r.names.get(id);
			if (n != null) return MoneyMethods.cleanName(n, id);
		}
		return Fmt.prettyId(id.replaceAll(";\\d+$", ""));
	}

	public List<String> status() {
		long now = System.currentTimeMillis();
		List<String> s = new ArrayList<>();
		s.add("Polling: " + (active ? "on" : "paused (not on Hypixel, or /flips off)"));
		Bazaar bz = bazaar;
		s.add("Bazaar: " + (bz == null ? "not loaded" : bz.products.size() + " products, " + age(now - bz.fetchedAt)));
		s.add("Auctions: " + (ah.ready() ? ah.size() + " BIN listings, full scan " + age(now - ah.lastFullScan()) : "first scan pending (takes ~30s)"));
		Recipes r = recipes;
		if (r == null) {
			s.add("Recipes: not loaded");
		} else {
			AtomicInteger craft = new AtomicInteger(), forge = new AtomicInteger(), npc = new AtomicInteger();
			r.recipes.forEach(x -> (x.type() == Recipes.Type.CRAFT ? craft : x.type() == Recipes.Type.FORGE ? forge : npc).incrementAndGet());
			s.add("Recipes: " + craft + " craft, " + forge + " forge, " + npc + " NPC shop; " + r.reforgeStones.size() + " reforge stones");
		}
		s.add("Item data: " + (items == null ? "not loaded" : items.npcSell.size() + " NPC prices, " + items.starCosts.size() + " star-cost tables"));
		s.add("SkyCofl: " + (!useCofl() ? "off" : cofl.paused() ? "pausing (too many requests)" : cofl.problem() != null ? cofl.problem() : cofl.tasks().size() + " money methods, flip prices checked"));
		s.add("Mayor: " + (mayor.isEmpty() ? "unknown" : mayor) + (AuctionFlipper.claimTaxMultiplier > 1 ? " (AH claim tax x4)" : ""));
		s.add(String.format(java.util.Locale.ROOT, "History: %.1fh of sales watched today; open orders: %d", history.watchedHours(now), orders.orders().size()));
		return s;
	}

	/** One-line status for the screen footer. */
	public String shortStatus() {
		if (!active) return "Paused: not on Hypixel, or polling is off";
		long now = System.currentTimeMillis();
		Bazaar bz = bazaar;
		String b = bz == null ? "bazaar loading" : "bazaar " + Fmt.duration(Math.max(0, (now - bz.fetchedAt) / 1000)) + " ago";
		String a = ah.ready() ? String.format(java.util.Locale.ROOT, "%,d BINs", ah.size()) : "AH scanning";
		return b + " \u00b7 " + a + (recipes == null ? " \u00b7 recipes loading" : "");
	}

	private static String age(long ms) {
		return Fmt.duration(Math.max(0, ms / 1000)) + " ago";
	}

	private static ThreadFactory daemon(String name) {
		AtomicInteger n = new AtomicInteger();
		return r -> {
			Thread t = new Thread(r, name + "-" + n.incrementAndGet());
			t.setDaemon(true);
			return t;
		};
	}

	// test access
	AuctionIndex auctionIndex() {
		return ah;
	}
}
