package net.minecraft.client; import net.minecraft.client.input.KeyEvent; import net.minecraft.network.chat.Component; import net.minecraft.resources.Identifier;
public class KeyMapping { public record Category(Identifier id) { public static Category register(Identifier id) { return new Category(id); } }
 public KeyMapping(String name, int key, Category c) {} public boolean consumeClick() { return false; } public boolean matches(KeyEvent e) { return false; } public Component getTranslatedKeyMessage() { return Component.literal(""); } }
