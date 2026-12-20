package net.fabricmc.fabric.api.client.rendering.v1.hud; import net.minecraft.resources.Identifier;
public interface HudElementRegistry { static void attachElementAfter(Identifier afterThis, Identifier id, HudElement e) {} }
