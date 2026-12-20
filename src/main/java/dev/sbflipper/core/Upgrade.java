package dev.sbflipper.core;

/**
 * One upgrade applied to an item, read from its NBT. Its coin value is worked out later by
 * {@link UpgradeValuator}, because prices change while the listing stays the same.
 *
 * Worth factors say how much of an upgrade's price a buyer actually pays for when the item resells.
 * They're deliberately lower than networth calculators (which count what you spent, not what you'd get):
 * reforge stones are used up and buyers reforge themselves, so they count 0; enchants, recombs and potato
 * books add roughly half their price; removable gemstones and master stars hold most of theirs.
 *
 * @param priceId bazaar id or AH price key of the upgrade item (null for STARS, priced per item)
 * @param count   how many were applied (for STARS: the star level)
 * @param worth   share of the upgrade's price added to the item's value
 */
public record Upgrade(Kind kind, String priceId, double count, String label, double worth) {

	public static Upgrade of(Kind kind, String priceId, double count, String label) {
		return new Upgrade(kind, priceId, count, label, kind.worth);
	}

	public enum Kind {
		ENCHANT(0.5),
		SILEX(0.5),
		HOT_POTATO_BOOK(0.6),
		FUMING_POTATO_BOOK(0.4),
		RECOMBOBULATOR(0.5),
		STARS(0.5),           // essence; item costs and master stars count at 0.8
		GEMSTONE(0.8),
		REFORGE(0.0),
		ART_OF_WAR(0.4),
		ART_OF_PEACE(0.5),
		FARMING_FOR_DUMMIES(0.3),
		WOOD_SINGULARITY(0.3),
		TRANSMISSION_TUNER(0.5),
		MANA_DISINTEGRATOR(0.5),
		JALAPENO_BOOK(0.5),
		POLARVOID_BOOK(0.6),
		ETHERWARP(0.8),
		ABILITY_SCROLL(0.9),
		POWER_SCROLL(0.3),
		DRILL_PART(0.8),
		ROD_PART(0.7),
		DYE(0.6),
		ENRICHMENT(0.3),
		RUNE(0.4),
		DIVAN_COATING(0.6),
		OVERCLOCKER(0.6),
		THUNDER(0.5),
		PET_ITEM(0.8);

		public final double worth;

		Kind(double worth) {
			this.worth = worth;
		}
	}
}
