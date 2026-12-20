package dev.sbflipper.client;

import dev.sbflipper.core.AuctionFlipper;
import dev.sbflipper.core.Fmt;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

/** Chat lines: command feedback, plus alerts and notices when "Also alert in chat" is on. */
final class ChatOut {
	private ChatOut() {}

	static MutableComponent prefix() {
		return Component.literal("[Flipper] ").withStyle(ChatFormatting.GOLD);
	}

	static Component notice(String msg, boolean error) {
		return prefix().append(Component.literal(msg).withStyle(error ? ChatFormatting.RED : ChatFormatting.GRAY));
	}

	static Component info(String msg) {
		return prefix().append(Component.literal(msg).withStyle(ChatFormatting.YELLOW));
	}

	static Component alert(AuctionFlipper.Flip f) {
		String name = f.listing().name() == null ? Fmt.prettyId(f.listing().id()) : f.listing().name();
		String hover = name + "\nListed at: " + Fmt.coins(f.listing().price()) + "\nEstimated value: " + Fmt.coins(f.value())
				+ (f.upgradeValue() > 0 ? " (incl. " + Fmt.coins(f.upgradeValue()) + " upgrades)" : "")
				+ "\nProfit after AH fees: " + Fmt.coins(f.profit()) + "\n\nClick to open the auction";
		return prefix().append(Component.literal("SNIPE ").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
				.append(Component.literal(name).withStyle(ChatFormatting.WHITE))
				.append(Component.literal("  " + Fmt.coins(f.listing().price()) + " \u2192 " + Fmt.coins(f.value())).withStyle(ChatFormatting.GRAY))
				.append(Component.literal("  +" + Fmt.coins(f.profit())).withStyle(ChatFormatting.GREEN))
				.append(Component.literal("  [OPEN]").withStyle(style -> style.withColor(ChatFormatting.YELLOW).withBold(true)
						.withHoverEvent(new HoverEvent.ShowText(Component.literal(hover)))
						.withClickEvent(new ClickEvent.RunCommand("/viewauction " + f.listing().uuid()))));
	}
}
