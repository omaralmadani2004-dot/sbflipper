package dev.sbflipper.client;

import dev.sbflipper.core.AuctionFlipper;
import dev.sbflipper.core.FlipConfig;
import dev.sbflipper.core.FlipperService;
import dev.sbflipper.core.Fmt;
import dev.sbflipper.core.OwnedGear;
import dev.sbflipper.core.ProfitTracker;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * Client entrypoint. All network work happens in {@link FlipperService} on background threads;
 * this class decides when polling is allowed, handles the keybinds and shows pop-ups on the game thread.
 */
public final class SbFlipperClient implements ClientModInitializer {
	private static final int KEY_B = 66, KEY_J = 74; // GLFW key codes
	private static final SystemToast.SystemToastId SNIPE_TOAST = new SystemToast.SystemToastId(8000L);
	private static final SystemToast.SystemToastId NOTICE_TOAST = new SystemToast.SystemToastId(5000L);
	private static final SystemToast.SystemToastId PROFIT_TOAST = new SystemToast.SystemToastId(5000L);
	private static final SystemToast.SystemToastId ORDER_TOAST = new SystemToast.SystemToastId(6000L);
	private static final SystemToast.SystemToastId WATCH_TOAST = new SystemToast.SystemToastId(8000L);
	private static final java.util.regex.Pattern PURSE = java.util.regex.Pattern.compile("(?:Purse|Piggy): ([\\d,]+(?:\\.\\d+)?)");

	/** UI work queued from background threads, run on the next client tick. */
	private static final Queue<Consumer<Minecraft>> PENDING = new ConcurrentLinkedQueue<>();
	private static final Map<String, Long> RECENT_SNIPES = new ConcurrentHashMap<>();
	/** The last snipe or watch alert: what the "last alert" key opens and the HUD shows. */
	private static volatile String lastAlertCommand, lastAlertText;
	private static volatile long lastAlertTime;
	private static Path configDir;

	static FlipConfig config;
	static Path configFile;
	static FlipperService service;
	static KeyMapping openKey;
	static KeyMapping snipeKey;
	static final ProfitTracker tracker = new ProfitTracker();
	/** What you own outside your inventory, read from menus you open. */
	static OwnedGear gear = new OwnedGear(null);
	private static Path profitFile;
	private static int ticks;

	@Override
	public void onInitializeClient() {
		Path dir = FabricLoader.getInstance().getConfigDir().resolve("sbflipper");
		configDir = dir;
		configFile = dir.resolve("config.json");
		config = FlipConfig.load(configFile);
		profitFile = dir.resolve("profits.json");
		tracker.load(profitFile);
		gear = new OwnedGear(dir.resolve("gear.json"));
		service = new FlipperService(config, dir, new FlipperService.Listener() {
			@Override
			public void onAhFlip(AuctionFlipper.Flip flip) {
				snipe(flip);
			}

			@Override
			public void onNotice(String message, boolean error) {
				notice(message, error);
			}

			@Override
			public void onOrderAlert(dev.sbflipper.core.OrderTracker.Alert alert) {
				PENDING.add(client -> {
					if (!alertsAllowed()) return;
					Compat.toast(client, ORDER_TOAST, Component.literal(alert.title()).withStyle(ChatFormatting.RED), Component.literal(alert.message()));
					if (config.alertSounds) client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, 0.8f));
					if (config.chatAlerts) Compat.chat(client, ChatOut.notice(alert.title() + " (" + alert.message() + ")", true));
				});
			}

			@Override
			public void onWatchHit(String title, String message, String command, String itemName, double price) {
				setLastAlert(command, title.replace("Watch: ", "Watch ") + " " + Fmt.coins(price));
				tracker.noteIntent(itemName, price, System.currentTimeMillis());
				PENDING.add(client -> {
					if (!alertsAllowed()) return;
					Compat.toast(client, WATCH_TOAST, Component.literal(title).withStyle(ChatFormatting.AQUA),
							Component.literal(message + "  [" + keyName(snipeKey) + "] to open"));
					if (config.alertSounds) client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, 1.2f));
					if (config.chatAlerts) Compat.chat(client, ChatOut.notice(title + ": " + message, false));
				});
			}
		});
		service.start();

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("sbflipper", "main"));
		openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.sbflipper.open", KEY_B, category));
		snipeKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.sbflipper.last_snipe", KEY_J, category));
		Hud.register();
		SnipeTitle.register();

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> FlipCommands.register(dispatcher));
		ClientTickEvents.END_CLIENT_TICK.register(SbFlipperClient::tick);
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			String json = gear.takeChanges();
			if (json != null) gear.write(json);
			tracker.saveIfDirty(profitFile);
			service.saveAll();
		});
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (overlay) return;
			String text = message.getString();
			onTradeMessage(text);
			service.onChat(text);
			gear.onChat(text);
		});
	}

	private static void tick(Minecraft client) {
		AlertSound.tick(client);
		boolean inWorld = client.level != null && client.player != null;
		boolean onHypixel = false;
		ServerData server = client.getCurrentServer();
		if (server != null && server.ip != null) onHypixel = server.ip.toLowerCase(Locale.ROOT).contains("hypixel");
		service.setActive(config.enabled && inWorld && (!config.onlyOnHypixel || onHypixel));
		if (inWorld && onHypixel) tracker.tickActive(50); // one client tick = 50 ms; counts toward money/hr
		if (++ticks % 200 == 0) java.util.concurrent.CompletableFuture.runAsync(() -> tracker.saveIfDirty(profitFile));
		if (ticks % 40 == 0 && inWorld) readPurse(client);
		if (ticks % 200 == 0) {
			String json = gear.takeChanges();
			if (json != null) java.util.concurrent.CompletableFuture.runAsync(() -> gear.write(json));
		}
		if (inWorld && (onHypixel || !config.onlyOnHypixel)) MenuReader.tick(client);
		if (ticks % 20 == 0) {
			if (inWorld) readArea();
			else area = null;
		}

		if (!inWorld) return; // keep pop-ups until there's a game to show them in
		while (openKey.consumeClick()) Compat.openScreen(client, FlipperScreen.home());
		while (snipeKey.consumeClick()) openLastSnipe(client);

		Consumer<Minecraft> job;
		int done = 0;
		while (done++ < 8 && (job = PENDING.poll()) != null) job.accept(client);
	}

	// ------------------------------------------------------------------ alerts

	private static void snipe(AuctionFlipper.Flip f) {
		long now = System.currentTimeMillis();
		RECENT_SNIPES.values().removeIf(t -> now - t > 10 * 60_000L);
		RECENT_SNIPES.put(f.listing().uuid(), now);
		String name = f.listing().name() == null ? Fmt.prettyId(f.listing().id()) : f.listing().name();
		setLastAlert("viewauction " + f.listing().uuid(), "Snipe " + name + " +" + Fmt.coins(f.profit()));
		tracker.noteIntent(name, f.listing().price(), now);
		PENDING.add(client -> {
			if (!alertsAllowed()) return; // still saved as the last alert, so J opens it later
			if (config.snipeToast) {
				Component title = Component.literal("Snipe: " + name).withStyle(ChatFormatting.LIGHT_PURPLE);
				Component msg = Component.literal(Fmt.coins(f.listing().price()) + " \u2192 " + Fmt.coins(f.value())
						+ "  +" + Fmt.coins(f.profit()) + "  [" + keyName(snipeKey) + "] to open");
				Compat.toast(client, SNIPE_TOAST, title, msg);
			}
			if (config.snipeTitle) SnipeTitle.show(f, name);
			AlertSound.snipe(client); // does nothing when the sound is Off
			if (config.chatAlerts) Compat.chat(client, ChatOut.alert(f));
		});
	}

	/** Settings "Test" button: a made-up snipe through your current title, sound and pop-up settings. */
	static void testSnipe() {
		PENDING.add(client -> {
			if (config.snipeToast) {
				Compat.toast(client, SNIPE_TOAST, Component.literal("Snipe: Aspect of the End (test)").withStyle(ChatFormatting.LIGHT_PURPLE),
						Component.literal("200k \u2192 300k  +97.0k  [" + keyName(snipeKey) + "] to open"));
			}
			if (config.snipeTitle) SnipeTitle.show("Aspect of the End", 200_000, 300_000, 97_000, 0.485);
			AlertSound.snipe(client);
		});
	}

	private static void notice(String message, boolean error) {
		PENDING.add(client -> {
			if (!alertsAllowed()) return;
			if (config.chatAlerts) Compat.chat(client, ChatOut.notice(message, error));
			if (!config.noticeToasts) return;
			String shortMsg = message.length() > 70 ? message.substring(0, 67) + "..." : message;
			Compat.toast(client, NOTICE_TOAST, Component.literal("SkyBlock Flipper").withStyle(error ? ChatFormatting.RED : ChatFormatting.GOLD),
					Component.literal(shortMsg));
		});
	}

	/** Hypixel trade messages feed the profit tracker. Runs on the game thread. */
	private static void onTradeMessage(String text) {
		ProfitTracker.Event e = tracker.onChat(text, System.currentTimeMillis());
		if (e == null || e.completed() == null || !config.profitToasts || !alertsAllowed()) return;
		ProfitTracker.Flip f = e.completed();
		Minecraft client = Minecraft.getInstance();
		boolean up = f.profit >= 0;
		Component title = Component.literal("Flip done: " + (up ? "+" : "-") + Fmt.coins(Math.abs(f.profit)))
				.withStyle(up ? ChatFormatting.GREEN : ChatFormatting.RED);
		ProfitTracker.Summary s = tracker.summary(System.currentTimeMillis());
		Component msg = Component.literal(f.item + "  \u00b7  session " + (s.sessionProfit() >= 0 ? "+" : "-") + Fmt.coins(Math.abs(s.sessionProfit())));
		Compat.toast(client, PROFIT_TOAST, title, msg);
	}

	private static void openLastSnipe(Minecraft client) {
		String cmd = lastAlertCommand;
		if (cmd == null) {
			Compat.toast(client, NOTICE_TOAST, Component.literal("SkyBlock Flipper").withStyle(ChatFormatting.GOLD),
					Component.literal("No snipes or watch alerts yet this session."));
			return;
		}
		client.player.connection.sendCommand(cmd);
	}

	private static void setLastAlert(String command, String text) {
		lastAlertCommand = command;
		lastAlertText = text;
		lastAlertTime = System.currentTimeMillis();
	}

	/** HUD text for the last alert if it's under 2 minutes old. */
	static String lastAlertText(long now) {
		return lastAlertText != null && now - lastAlertTime < 120_000L ? lastAlertText : null;
	}

	/** Reads "Purse: 12,345,678" from the sidebar for the purse-capped budget. */
	private static void readPurse(Minecraft client) {
		for (String line : Compat.sidebarLines(client)) {
			java.util.regex.Matcher m = PURSE.matcher(Fmt.stripColor(line));
			if (m.find()) {
				config.purse = Double.parseDouble(m.group(1).replace(",", ""));
				return;
			}
		}
	}

	/** Thread-safe pop-up from anywhere. */
	static void toast(String title, String message, boolean error) {
		PENDING.add(client -> Compat.toast(client, NOTICE_TOAST,
				Component.literal(title).withStyle(error ? ChatFormatting.RED : ChatFormatting.GOLD), Component.literal(message == null ? "" : message)));
	}

	/** SkyBlock area from the tab list's "Area:" line ("Hub", "Private Island", "Garden"...), null if unknown. */
	private static volatile String area;

	static String area() {
		return area;
	}

	/** False when alerts should stay quiet: outside the Hub, your Island and the Garden (if that setting is on). */
	static boolean alertsAllowed() {
		if (!config.alertsOnlySafeAreas) return true;
		String a = area;
		if (a == null) return true; // no Area line in the tab list: don't hide everything
		String l = a.toLowerCase(Locale.ROOT);
		return l.equals("hub") || l.contains("private island") || l.contains("garden");
	}

	private static void readArea() {
		String found = null;
		List<String> tab = tabListLines();
		gear.onTabList(tab);
		for (String line : tab) {
			String t = Fmt.stripColor(line).trim();
			if (t.startsWith("Area:") || t.startsWith("Dungeon:")) {
				found = t.startsWith("Dungeon:") ? "Dungeon" : t.substring(5).trim();
				break;
			}
		}
		area = found;
	}

	/** Text of every tab-list entry (Hypixel puts its widgets there). */
	static List<String> tabListLines() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.getConnection() == null) return List.of();
		List<String> out = new ArrayList<>();
		for (net.minecraft.client.multiplayer.PlayerInfo info : mc.getConnection().getListedOnlinePlayers()) {
			Component c = info.getTabListDisplayName();
			if (c != null) out.add(c.getString());
		}
		return out;
	}

	static String playerName() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player == null ? "" : mc.player.getGameProfile().name();
	}

	static Path configDir() {
		return configDir;
	}

	static Map<String, Long> recentSnipes() {
		return RECENT_SNIPES;
	}

	static String keyName(KeyMapping key) {
		return key == null ? "?" : key.getTranslatedKeyMessage().getString();
	}

	/** Thread-safe: run something on the game thread at the next tick. */
	static void runOnClient(Consumer<Minecraft> job) {
		PENDING.add(job);
	}

	static void saveConfig() {
		config.save(configFile);
	}
}
