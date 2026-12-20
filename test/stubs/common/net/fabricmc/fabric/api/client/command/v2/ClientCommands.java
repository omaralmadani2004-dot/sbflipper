package net.fabricmc.fabric.api.client.command.v2; import com.mojang.brigadier.arguments.ArgumentType; import com.mojang.brigadier.builder.*;
public final class ClientCommands { public static LiteralArgumentBuilder<FabricClientCommandSource> literal(String n) { return LiteralArgumentBuilder.literal(n); }
 public static <T> RequiredArgumentBuilder<FabricClientCommandSource, T> argument(String n, ArgumentType<T> t) { return RequiredArgumentBuilder.argument(n, t); } }
