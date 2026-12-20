package net.minecraft.client.gui.components; import net.minecraft.network.chat.Component;
public class Button extends AbstractWidget { public interface OnPress { void onPress(Button b); } public static Builder builder(Component c, OnPress p) { return new Builder(); }
 public static class Builder { public Builder bounds(int x, int y, int w, int h) { return this; } public Builder tooltip(Tooltip t) { return this; } public Button build() { return new Button(); } } }
