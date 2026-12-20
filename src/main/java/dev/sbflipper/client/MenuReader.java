package dev.sbflipper.client;

import dev.sbflipper.core.OwnedGear;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads what you own from the SkyBlock menus you open (see {@link OwnedGear}). It only looks at items the game already
 * shows: it never clicks, turns a page or opens anything by itself. A button in a guide opens the first menu, and the
 * guide comes back when you close it.
 */
final class MenuReader {
	private static final int EVERY = 5, GONE = 8, MAX_WAIT = 100; // ticks
	private static int ticks, waited, gone;
	private static String back;
	private static boolean seen;

	private MenuReader() {}

	/** Opens a menu because the player clicked its button; the guide is shown again after the menu is closed. */
	static void open(Minecraft mc, String command, String guide) {
		if (mc.player == null) return;
		back = guide;
		seen = false;
		waited = gone = 0;
		Compat.openScreen(mc, null);
		mc.player.connection.sendCommand(command);
	}

	static void tick(Minecraft mc) {
		Screen screen = Compat.screen(mc);
		AbstractContainerScreen<?> menu = screen instanceof AbstractContainerScreen<?> m ? m : null;
		if (back != null) comeBack(mc, screen, menu != null);
		if (menu == null || ++ticks % EVERY != 0) return;
		String title = menu.getTitle().getString();
		if (OwnedGear.menuOf(title) == null) return;
		List<OwnedGear.Seen> items = new ArrayList<>();
		for (Slot s : menu.getMenu().slots) {
			ItemStack stack = s.getItem();
			if (stack.isEmpty() || mc.player != null && s.container == mc.player.getInventory()) continue;
			items.add(Icons.seen(stack));
		}
		SbFlipperClient.gear.read(title, items, SbFlipperClient.service.shards().keySet(), System.currentTimeMillis());
	}

	private static void comeBack(Minecraft mc, Screen screen, boolean inMenu) {
		if (inMenu) {
			seen = true;
			gone = 0;
		} else if (screen != null) {
			back = null; // you opened something else
		} else if (seen ? ++gone > GONE : ++waited > MAX_WAIT) { // a short gap between two menu pages is normal
			String guide = back;
			back = null;
			if (!seen) return;
			FlipperScreen.moneyDetail = guide;
			Compat.openScreen(mc, new FlipperScreen(FlipperScreen.lastMoneyTab()));
		}
	}
}
