package dev.sbflipper.client;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.sbflipper.core.FlipConfig;
import dev.sbflipper.core.Fmt;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

import java.util.Locale;
import java.util.function.DoubleConsumer;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/** /flips ... client commands. */
final class FlipCommands {
	private FlipCommands() {}

	private static final String[][] HELP = {
			{"/flips", "Open the flipper window (or press its key, B by default)"},
			{"/flips bz | ah | craft | forge | npc | orders | profit", "Open on that tab"},
			{"/flips search <item>", "Search prices (right-click to watch)"},
			{"/flips money [farming|mining|combat|hunting|fishing]", "Money Making: coins/hr per method, with a gear guide for each"},
			{"/flips watch 600m Hyperion", "Alert when it's at or below a price"},
			{"/flips hide <item>  /flips unhide <item>", "Hide an item from all lists"},
			{"/flips profit export", "Save your flips as CSV"},
			{"/flips debug <item>", "Write that item's listings and price breakdown to debug.txt"},
			{"/flips set snipeprofit 500k", "Only alert for snipes making at least this"},
			{"/flips set snipetitle &6&lSNIPE &a+{profit}", "Custom title ({item} {profit} {price} {value} {pct} {key}, & colours, reset)"},
			{"/flips set snipesound bell", "pling, bell, chime, levelup, orb, amethyst, anvil, off"},
			{"/flips profit reset", "Start session profit and money/hr from zero"},
			{"/flips settings", "Open the settings tab"},
			{"/flips refresh", "Refresh prices now"},
			{"/flips status", "What's loaded"},
			{"/flips set budget 10m", "Change a setting from chat"},
			{"/flips alerts off", "Turn snipe pop-ups off"},
			{"/flips off", "Pause all polling"},
	};

	static void register(CommandDispatcher<FabricClientCommandSource> d) {
		LiteralArgumentBuilder<FabricClientCommandSource> root = literal("flips").executes(c -> open(FlipperScreen::home));
		root.then(literal("menu").executes(c -> open(MenuScreen::new)));

		root.then(literal("bz").executes(c -> open(FlipperScreen.Tab.BAZAAR)));
		root.then(literal("ah").executes(c -> open(FlipperScreen.Tab.AUCTIONS)));
		root.then(literal("craft").executes(c -> open(FlipperScreen.Tab.CRAFT)));
		root.then(literal("forge").executes(c -> open(FlipperScreen.Tab.FORGE)));
		root.then(literal("npc").executes(c -> open(FlipperScreen.Tab.NPC)));
		root.then(literal("profit").executes(c -> open(FlipperScreen.Tab.PROFIT))
				.then(literal("reset").executes(c -> {
					SbFlipperClient.tracker.resetSession();
					return reply("Session profit reset. All-time totals are kept.");
				}))
				.then(literal("export").executes(c -> {
					try {
						SbFlipperClient.tracker.exportCsv(SbFlipperClient.configDir().resolve("profits.csv"));
						return reply("Saved config/sbflipper/profits.csv");
					} catch (Exception e) {
						send(ChatOut.notice("Export failed: " + e.getMessage(), true));
						return 0;
					}
				})));
		root.then(literal("orders").executes(c -> open(FlipperScreen.Tab.ORDERS)));
		root.then(literal("money").executes(c -> open(FlipperScreen.Tab.MONEY_ALL))
				.then(literal("farming").executes(c -> open(FlipperScreen.Tab.MONEY_FARMING)))
				.then(literal("mining").executes(c -> open(FlipperScreen.Tab.MONEY_MINING)))
				.then(literal("combat").executes(c -> open(FlipperScreen.Tab.MONEY_COMBAT)))
				.then(literal("slayer").executes(c -> open(FlipperScreen.Tab.MONEY_COMBAT)))
				.then(literal("hunting").executes(c -> open(FlipperScreen.Tab.MONEY_HUNTING)))
				.then(literal("fishing").executes(c -> open(FlipperScreen.Tab.MONEY_OTHER)))
				.then(literal("other").executes(c -> open(FlipperScreen.Tab.MONEY_OTHER))));
		root.then(literal("debug").then(argument("item", StringArgumentType.greedyString()).executes(c -> {
			String item = StringArgumentType.getString(c, "item");
			java.nio.file.Path file = SbFlipperClient.configDir().resolve("debug.txt");
			SbFlipperClient.service.debugDump(item, file).whenComplete((n, err) -> SbFlipperClient.runOnClient(mc -> send(err != null
					? ChatOut.notice("Debug failed: " + dev.sbflipper.core.Errors.describe(err), true)
					: ChatOut.notice("Wrote " + n + " " + item + " listings to config/sbflipper/debug.txt", false))));
			return reply("Collecting " + item + " listings...");
		})));
		root.then(literal("search").executes(c -> open(FlipperScreen.Tab.SEARCH))
				.then(argument("query", StringArgumentType.greedyString()).executes(c -> {
					FlipperScreen.lastQuery = StringArgumentType.getString(c, "query");
					return open(FlipperScreen.Tab.SEARCH);
				})));
		root.then(literal("watch").then(argument("price", StringArgumentType.word()).then(argument("item", StringArgumentType.greedyString()).executes(c -> {
			String raw = StringArgumentType.getString(c, "price");
			String item = StringArgumentType.getString(c, "item");
			try {
				double target = Fmt.parseCoins(raw);
				var svc = SbFlipperClient.service;
				String id = svc.idForName(item);
				boolean bazaar = id != null && svc.search(item).join().stream().anyMatch(r -> r.bazaar() && r.id().equals(id));
				svc.addWatch(item, id, bazaar, target);
				return reply("Watching " + item + " at " + Fmt.coins(target) + " or less (" + (bazaar ? "bazaar" : "AH") + ")");
			} catch (NumberFormatException e) {
				send(ChatOut.notice("Not a price: " + raw + " (try 600m)", true));
				return 0;
			}
		}))));
		root.then(literal("unwatch").then(argument("item", StringArgumentType.greedyString()).executes(c -> {
			String item = StringArgumentType.getString(c, "item");
			return reply(SbFlipperClient.service.removeWatch(item) ? "Stopped watching " + item : "Not watching " + item);
		})));
		root.then(literal("hide").then(argument("item", StringArgumentType.greedyString()).executes(c -> {
			String item = StringArgumentType.getString(c, "item").toLowerCase(Locale.ROOT);
			if (!SbFlipperClient.config.hidden.contains(item)) SbFlipperClient.config.hidden.add(item);
			return saved("hidden", item);
		})));
		root.then(literal("unhide").then(argument("item", StringArgumentType.greedyString()).executes(c -> {
			String item = StringArgumentType.getString(c, "item").toLowerCase(Locale.ROOT);
			SbFlipperClient.config.hidden.remove(item);
			return saved("unhidden", item);
		})));
		root.then(literal("hidden").executes(c -> reply(SbFlipperClient.config.hidden.isEmpty() ? "Nothing hidden."
				: "Hidden: " + String.join(", ", SbFlipperClient.config.hidden))));
		root.then(literal("ai").executes(c -> open(FlipperScreen.Tab.AI)));
		root.then(literal("settings").executes(c -> open(FlipperScreen.Tab.SETTINGS)));
		root.then(literal("help").executes(c -> help()));

		root.then(literal("refresh").executes(c -> {
			SbFlipperClient.service.refreshNow();
			return reply("Refreshing bazaar prices and new auctions...");
		}));
		root.then(literal("rescan").executes(c -> {
			SbFlipperClient.service.rescanAuctionsNow();
			return reply("Full auction rescan queued (~60 requests, ~30s).");
		}));
		root.then(literal("status").executes(c -> {
			send(ChatOut.info("Status"));
			for (String s : SbFlipperClient.service.status()) send(Component.literal("   " + s).withStyle(ChatFormatting.GRAY));
			return 1;
		}));
		root.then(literal("config").executes(c -> open(FlipperScreen.Tab.SETTINGS)));
		root.then(literal("on").executes(c -> toggle(true)));
		root.then(literal("off").executes(c -> toggle(false)));
		root.then(literal("alerts")
				.then(literal("on").executes(c -> alerts(true)))
				.then(literal("off").executes(c -> alerts(false))));

		FlipConfig cfg = SbFlipperClient.config;
		root.then(literal("set")
				.then(coins("budget", v -> cfg.budget = v))
				.then(coins("minprofit", v -> cfg.minProfit = v))
				.then(coins("ahminprofit", v -> cfg.ahMinProfit = Math.max(0, v)))
				.then(coins("minvolume", v -> cfg.minWeeklyVolume = v))
				.then(number("tax", 0, 10, v -> cfg.bazaarTaxPercent = v))
				.then(number("minpercent", 0, 1000, v -> cfg.minAhProfitPercent = v))
				.then(number("maxmargin", 1, 10_000, v -> cfg.maxMarginPercent = v))
				.then(number("upgradefactor", 0.1, 2.0, v -> cfg.upgradeValueFactor = v))
				.then(number("upgradecap", 0, 5, v -> cfg.upgradeCap = v))
				.then(literal("snipeprofit").then(argument("value", StringArgumentType.word()).executes(c -> {
					try {
						cfg.snipeMinProfit = Fmt.parseCoins(StringArgumentType.getString(c, "value"));
						return saved("snipeprofit", Fmt.coins(cfg.snipeMinProfit));
					} catch (NumberFormatException e) {
						send(ChatOut.notice("Not a number (try 250k or 1m)", true));
						return 0;
					}
				})))
				.then(literal("snipetitle").then(argument("text", StringArgumentType.greedyString()).executes(c -> {
					String t = StringArgumentType.getString(c, "text");
					cfg.snipeTitleText = t.equalsIgnoreCase("reset") ? dev.sbflipper.core.FlipConfig.DEFAULT_TITLE : t;
					return saved("snipe title", cfg.snipeTitleText);
				})))
				.then(literal("snipesubtitle").then(argument("text", StringArgumentType.greedyString()).executes(c -> {
					String t = StringArgumentType.getString(c, "text");
					cfg.snipeSubtitleText = t.equalsIgnoreCase("reset") ? dev.sbflipper.core.FlipConfig.DEFAULT_SUBTITLE : t.equalsIgnoreCase("none") ? "" : t;
					return saved("snipe subtitle", cfg.snipeSubtitleText);
				})))
				.then(literal("snipesound").then(argument("sound", StringArgumentType.word()).executes(c -> {
					String snd = StringArgumentType.getString(c, "sound").toLowerCase(Locale.ROOT);
					if (!java.util.Arrays.asList(AlertSound.NAMES).contains(snd)) {
						send(ChatOut.notice("Sounds: " + String.join(", ", AlertSound.NAMES), true));
						return 0;
					}
					cfg.snipeSound = snd;
					return saved("snipe sound", snd);
				})))
				.then(literal("skycryptkey").then(argument("key", StringArgumentType.word()).executes(c -> {
					String k = StringArgumentType.getString(c, "key");
					cfg.skyCryptKey = k.equalsIgnoreCase("none") ? "" : k;
					return saved("SkyCrypt key", cfg.skyCryptKey.isEmpty() ? "removed" : "set"); // the key itself is never shown
				})))
				.then(literal("minlistings").then(argument("n", IntegerArgumentType.integer(1, 100)).executes(c -> {
					cfg.minListings = IntegerArgumentType.getInteger(c, "n");
					return saved("minlistings", String.valueOf(cfg.minListings));
				})))
				.then(literal("lines").then(argument("n", IntegerArgumentType.integer(1, 30)).executes(c -> {
					cfg.listSize = IntegerArgumentType.getInteger(c, "n");
					return saved("lines", String.valueOf(cfg.listSize));
				})))
				.then(literal("onlyhypixel")
						.then(literal("on").executes(c -> { cfg.onlyOnHypixel = true; return saved("onlyhypixel", "on"); }))
						.then(literal("off").executes(c -> { cfg.onlyOnHypixel = false; return saved("onlyhypixel", "off"); })))
				.then(literal("mode")
						.then(literal("order").executes(c -> { cfg.priceMode = "order"; return saved("mode", "order (buy orders + sell offers)"); }))
						.then(literal("insta").executes(c -> { cfg.priceMode = "insta"; return saved("mode", "insta (instant buy/sell)"); }))));

		d.register(root);
	}

	// ------------------------------------------------------------------ helpers

	private static LiteralArgumentBuilder<FabricClientCommandSource> coins(String name, DoubleConsumer set) {
		return literal(name).then(argument("coins", StringArgumentType.word()).executes(c -> {
			String raw = StringArgumentType.getString(c, "coins");
			try {
				double v = Fmt.parseCoins(raw);
				set.accept(v);
				return saved(name, Fmt.coins(v));
			} catch (NumberFormatException e) {
				send(ChatOut.notice("Not a number: " + raw + " (try 10m, 500k, 2500)", true));
				return 0;
			}
		}));
	}

	private static LiteralArgumentBuilder<FabricClientCommandSource> number(String name, double min, double max, DoubleConsumer set) {
		return literal(name).then(argument("value", DoubleArgumentType.doubleArg(min, max)).executes(c -> {
			double v = DoubleArgumentType.getDouble(c, "value");
			set.accept(v);
			return saved(name, String.format(Locale.ROOT, "%s", v));
		}));
	}

	private static int saved(String what, String value) {
		SbFlipperClient.saveConfig();
		return reply(what + " set to " + value);
	}

	private static int reply(String msg) {
		send(ChatOut.info(msg));
		return 1;
	}

	/** Command feedback goes to chat (you typed a command there). */
	private static void send(Component c) {
		SbFlipperClient.runOnClient(mc -> Compat.chat(mc, c));
	}

	private static int toggle(boolean on) {
		SbFlipperClient.config.enabled = on;
		SbFlipperClient.saveConfig();
		return reply(on ? "Polling on." : "Polling paused. /flips on to resume.");
	}

	private static int alerts(boolean on) {
		SbFlipperClient.config.ahAlerts = on;
		SbFlipperClient.saveConfig();
		return reply("Snipe pop-ups " + (on ? "on." : "off."));
	}

	/** Opens the flipper window. Scheduled, because the chat screen closes right after a command runs. */
	private static int open(FlipperScreen.Tab tab) {
		if (tab.isMoney()) FlipperScreen.moneyDetail = null;
		return open(() -> new FlipperScreen(tab));
	}

	private static int open(java.util.function.Supplier<net.minecraft.client.gui.screens.Screen> screen) {
		Minecraft mc = Minecraft.getInstance();
		mc.schedule(() -> Compat.openScreen(mc, screen.get()));
		return 1;
	}

	private static int help() {
		reply("SkyBlock Flipper: info only, you do every click yourself");
		for (String[] h : HELP) {
			send(Component.literal("   " + h[0]).withStyle(style -> style.withColor(ChatFormatting.AQUA)
							.withClickEvent(new ClickEvent.SuggestCommand(h[0]))
							.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to type it"))))
					.append(Component.literal("  " + h[1]).withStyle(ChatFormatting.GRAY)));
		}
		return 1;
	}
}
