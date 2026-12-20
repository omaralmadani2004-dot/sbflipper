package dev.sbflipper.client;
import net.minecraft.world.item.ItemStack;
import java.util.*;
/** Test stand-in for Icons (no item registry in tests). */
final class Icons {
	static final Set<String> OWNED = new HashSet<>();
	static final List<String> DRAWN = new ArrayList<>();
	static ItemStack of(String id) { DRAWN.add(id); return new ItemStack(id); }
	static Set<String> owned() { return OWNED; }
	static boolean owns(String id) { return id != null && (OWNED.contains(id) || OWNED.contains("STARRED_" + id) || SbFlipperClient.gear.owns(id)); }
	static ItemStack me() { return of("me"); }
	static dev.sbflipper.core.Kit kit(String id) { return SbFlipperClient.gear.kit(id); }
	static boolean hasEnchant(String id, String enchant) { return enchant.startsWith("Growth"); }
	static dev.sbflipper.core.OwnedGear.Seen seen(ItemStack s) { return new dev.sbflipper.core.OwnedGear.Seen(s.id, "", s.id, List.of()); }
}
