package net.minecraft.network.chat; public interface ClickEvent { record RunCommand(String command) implements ClickEvent {} record SuggestCommand(String command) implements ClickEvent {} }
