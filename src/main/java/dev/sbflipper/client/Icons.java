package dev.sbflipper.client;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import dev.sbflipper.core.Recipes;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * SkyBlock item icons, and what you own. Icons carry the same SkyBlock id as the real item, so resource packs that
 * texture items by id (FurSky with Catharsis and the like) apply to them; without one they look like the NEU repo's
 * item: the model from Hypixel's official pack (the server sends that pack; the mod doesn't include it), else the head
 * texture, leather colour or plain item. An item you have is drawn as your own copy.
 */
final class Icons {
	private Icons() {}

	private static final Map<String, ItemStack> CACHE = new HashMap<>();
	private static Set<String> owned = Set.of();
	private static long ownedAt;
	/** Copies of your own items by SkyBlock id ("GRIFFIN;4" for pets), seen this session. */
	private static final Map<String, ItemStack> MINE = new HashMap<>();
	private static final java.util.List<String> TIERS = java.util.List.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC");

	/** An item stack that looks like the SkyBlock item (a paper if unknown). */
	static ItemStack of(String id) {
		if (id == null) return ItemStack.EMPTY;
		ItemStack mine = MINE.get(id);
		if (mine != null) return mine;
		long now = System.currentTimeMillis();
		if (now - packAt > 2000) { // Hypixel's pack was loaded or dropped: draw everything again
			packAt = now;
			boolean packs = packLoaded();
			if (packs != packWas) CACHE.clear();
			packWas = packs;
		}
		ItemStack cached = CACHE.get(id);
		if (cached != null) return cached;
		ItemStack stack;
		try {
			stack = build(id);
		} catch (RuntimeException e) {
			dev.sbflipper.core.Errors.once("icon " + id, e);
			stack = new ItemStack(Items.PAPER);
		}
		if (SbFlipperClient.service.iconsReady() || CACHE.size() > 2000) CACHE.put(id, stack); // else retry later
		return stack;
	}

	private static boolean packWas;
	private static long packAt;

	/** Hypixel's official SkyBlock pack is active (the server sends it when you join). */
	private static boolean packLoaded() {
		return Minecraft.getInstance().getResourceManager().getNamespaces().contains("hypixel_skyblock");
	}

	/** The item's model in Hypixel's pack, if that pack is loaded and has it. */
	private static Identifier packModel(String model) {
		if (model == null) return null;
		try {
			Identifier id = Identifier.parse(model);
			Identifier file = Identifier.fromNamespaceAndPath(id.getNamespace(), "items/" + id.getPath() + ".json");
			return Minecraft.getInstance().getResourceManager().getResource(file).isPresent() ? id : null;
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static ItemStack build(String id) {
		Recipes.Icon icon = SbFlipperClient.service.icon(id);
		if (icon == null) return new ItemStack(Items.PAPER);
		Item item = Items.AIR;
		try {
			item = BuiltInRegistries.ITEM.getValue(Identifier.parse(icon.model()));
		} catch (RuntimeException ignored) {
		}
		if (item == null || item == Items.AIR) item = Items.PAPER;
		ItemStack stack = new ItemStack(item);
		Identifier official = packModel(icon.packModel());
		if (official != null) stack.set(DataComponents.ITEM_MODEL, official);
		if (item == Items.PLAYER_HEAD && icon.texture() != null) {
			PropertyMap props = new PropertyMap(ImmutableMultimap.of("textures", new Property("textures", icon.texture())));
			GameProfile profile = new GameProfile(UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)), "sbflipper", props);
			stack.set(DataComponents.PROFILE, ResolvableProfile.createResolved(profile));
		}
		if (icon.color() >= 0) stack.set(DataComponents.DYED_COLOR, new DyedItemColor(icon.color()));
		if (icon.glint()) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
		stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag(SbFlipperClient.service.neuId(id), icon)));
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(SbFlipperClient.service.name(id))); // some packs match names
		return stack;
	}

	/** The item data Hypixel sends, as far as resource packs look at it. */
	private static CompoundTag tag(String id, Recipes.Icon icon) {
		CompoundTag tag = new CompoundTag();
		int semi = id.indexOf(';');
		String base = semi < 0 ? id : id.substring(0, semi);
		int n = semi < 0 ? -1 : dev.sbflipper.core.Fmt.parseInt(id.substring(semi + 1), -1);
		if (id.startsWith("ATTRIBUTE_SHARD_")) {
			tag.putString("id", "ATTRIBUTE_SHARD");
			CompoundTag attributes = new CompoundTag();
			attributes.putInt(base.substring("ATTRIBUTE_SHARD_".length()).toLowerCase(Locale.ROOT), 1);
			tag.put("attributes", attributes);
		} else if (n >= 0 && icon.model().endsWith("enchanted_book")) {
			tag.putString("id", "ENCHANTED_BOOK");
			CompoundTag enchants = new CompoundTag();
			enchants.putInt(base.toLowerCase(Locale.ROOT), n);
			tag.put("enchantments", enchants);
		} else if (n >= 0 && n < TIERS.size()) {
			tag.putString("id", "PET");
			tag.putString("petInfo", "{\"type\":\"" + base + "\",\"active\":false,\"exp\":0.0,\"tier\":\"" + TIERS.get(n) + "\",\"hideInfo\":false,\"candyUsed\":0}");
		} else {
			tag.putString("id", id);
		}
		return tag;
	}

	/** Your head, for the guide's header. */
	static ItemStack me() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return ItemStack.EMPTY;
		return CACHE.computeIfAbsent("sbflipper:me", k -> {
			ItemStack stack = new ItemStack(Items.PLAYER_HEAD);
			stack.set(DataComponents.PROFILE, ResolvableProfile.createResolved(mc.player.getGameProfile()));
			return stack;
		});
	}

	/** Remembers the look of an item you have. */
	private static void mine(ItemStack stack, String id, String petInfo) {
		String key = id;
		if (id.equals("PET")) {
			try {
				com.google.gson.JsonObject o = com.google.gson.JsonParser.parseString(petInfo).getAsJsonObject();
				key = o.get("type").getAsString() + ";" + Math.max(0, TIERS.indexOf(o.get("tier").getAsString()));
			} catch (RuntimeException e) {
				return;
			}
		}
		if (!key.isEmpty() && MINE.size() < 3000) MINE.put(key, stack.copyWithCount(1));
	}

	/** An item of an open menu, for {@link dev.sbflipper.core.OwnedGear}. */
	static dev.sbflipper.core.OwnedGear.Seen seen(ItemStack stack) {
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		CompoundTag tag = data == null ? new CompoundTag() : data.copyTag();
		String id = tag.getStringOr("id", ""), pet = tag.getStringOr("petInfo", "");
		mine(stack, id, pet);
		java.util.List<String> lore = new java.util.ArrayList<>();
		ItemLore l = stack.get(DataComponents.LORE);
		if (l != null) for (Component c : l.lines()) lore.add(c.getString());
		return new dev.sbflipper.core.OwnedGear.Seen(id, pet, stack.getHoverName().getString(), lore);
	}

	private static final Map<String, java.util.Optional<dev.sbflipper.core.Kit>> KITS = new HashMap<>();

	/** What is on your copy: the one you carry or wear, else the one seen in a menu or on SkyCrypt. Null if unknown. */
	static dev.sbflipper.core.Kit kit(String id) {
		owns(id); // clears KITS when something changed
		return KITS.computeIfAbsent(id, k -> {
			String have = owned.contains(k) ? k : owned.contains("STARRED_" + k) ? "STARRED_" + k : null;
			ItemStack stack = have == null ? null : MINE.get(have);
			if (stack == null) return java.util.Optional.ofNullable(SbFlipperClient.gear.kit(k));
			dev.sbflipper.core.OwnedGear.Seen s = seen(stack);
			CustomData data = stack.get(DataComponents.CUSTOM_DATA);
			return java.util.Optional.of(dev.sbflipper.core.Kit.of(s.name(), s.lore(), data != null && data.copyTag().getIntOr("rarity_upgrades", 0) > 0));
		}).orElse(null);
	}

	/** Your copy of the item has this enchant at this level or higher ("Growth VI"). */
	static boolean hasEnchant(String id, String enchant) {
		dev.sbflipper.core.Kit kit = kit(id);
		if (kit != null && kit.enchant(enchant) >= 1) return true;
		ItemStack stack = MINE.getOrDefault(id, MINE.get("STARRED_" + id));
		CustomData data = stack == null ? null : stack.get(DataComponents.CUSTOM_DATA);
		if (data == null) return false;
		java.util.regex.Matcher m = ENCHANT.matcher(enchant);
		if (!m.matches()) return false;
		CompoundTag has = data.copyTag().getCompoundOrEmpty("enchantments");
		String key = m.group(1).toLowerCase(Locale.ROOT).replace("'", "").replaceAll("[ -]+", "_");
		return Math.max(has.getIntOr(key, 0), has.getIntOr("ultimate_" + key.replaceFirst("^ultimate_", ""), 0)) >= ROMAN.indexOf(m.group(2)) + 1;
	}

	private static final java.util.List<String> ROMAN = java.util.List.of("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X");
	private static final java.util.regex.Pattern ENCHANT = java.util.regex.Pattern.compile("(.+?) (I|II|III|IV|V|VI|VII|VIII|IX|X)");

	/** SkyBlock id of a real item stack ("" if none). */
	static String skyblockId(ItemStack stack) {
		if (stack == null || stack.isEmpty()) return "";
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null) return "";
		return data.copyTag().getStringOr("id", "");
	}

	/** Ids of everything you're wearing or carrying (refreshed at most every 2 seconds). */
	static Set<String> owned() {
		long now = System.currentTimeMillis();
		if (now - ownedAt < 2000) return owned;
		ownedAt = now;
		Minecraft mc = Minecraft.getInstance();
		Set<String> out = new HashSet<>();
		if (mc.player != null) {
			Inventory inv = mc.player.getInventory();
			for (int i = 0; i < inv.getContainerSize(); i++) own(out, inv.getItem(i));
			for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
				own(out, mc.player.getItemBySlot(slot));
			}
		}
		owned = out;
		return out;
	}

	private static void own(Set<String> out, ItemStack stack) {
		String id = skyblockId(stack);
		if (id.isEmpty()) return;
		out.add(id);
		mine(stack, id, stack.get(DataComponents.CUSTOM_DATA).copyTag().getStringOr("petInfo", ""));
	}

	private static int gearVersion;
	private static final Map<String, Boolean> OWNS = new HashMap<>();
	private static Set<String> ownsFor;

	/** Carried, worn or seen in one of your menus, counting the starred and higher-tier versions (STARRED_X, X_2...) of an item too. */
	static boolean owns(String id) {
		if (id == null) return false;
		Set<String> o = owned();
		int v = SbFlipperClient.gear.version();
		if (o != ownsFor || v != gearVersion) { // inventory or a menu re-read: forget old answers
			gearVersion = v;
			OWNS.clear();
			KITS.clear();
			ownsFor = o;
		}
		return OWNS.computeIfAbsent(id, k -> ownsNow(k, o));
	}

	private static boolean ownsNow(String id, Set<String> o) {
		if (o.contains(id) || o.contains("STARRED_" + id) || SbFlipperClient.gear.owns(id)) return true;
		String base = id.replaceAll("_\\d+$", "");
		for (String have : o) if (have.startsWith(base + "_") && have.matches(java.util.regex.Pattern.quote(base) + "_\\d+") && compareTier(have, id) >= 0) return true;
		return false;
	}

	private static int compareTier(String have, String want) {
		return Integer.compare(tierOf(have), tierOf(want));
	}

	private static int tierOf(String id) {
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("_(\\d+)$").matcher(id);
		return m.find() ? Integer.parseInt(m.group(1)) : 1;
	}
}
