package net.minecraft.core; public interface Holder<T> { default T value() { return null; } interface Reference<T> extends Holder<T> {} }
