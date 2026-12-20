package net.fabricmc.fabric.api.client.message.v1; import net.fabricmc.fabric.api.event.Event; import net.minecraft.network.chat.Component;
public final class ClientReceiveMessageEvents { public static final Event<Game> GAME = null; @FunctionalInterface public interface Game { void onReceiveGameMessage(Component message, boolean overlay); } }
