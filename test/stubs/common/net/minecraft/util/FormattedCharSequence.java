package net.minecraft.util; public interface FormattedCharSequence { String text(); static FormattedCharSequence forward(String s, net.minecraft.network.chat.Style st) { return () -> s; } }
