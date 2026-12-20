package net.minecraft.world.scores; import java.util.function.IntFunction;
public enum DisplaySlot { LIST, SIDEBAR, BELOW_NAME; public static final IntFunction<DisplaySlot> BY_ID = i -> values()[i]; }
