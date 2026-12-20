package net.minecraft.network.chat; public interface HoverEvent { record ShowText(Component value) implements HoverEvent {} }
