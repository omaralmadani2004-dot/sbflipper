package net.minecraft.client.gui.components.toasts; import net.minecraft.network.chat.Component;
public class SystemToast { public static class SystemToastId { public SystemToastId() {} public SystemToastId(long ms) {} } public static void addOrUpdate(ToastManager m, SystemToastId id, Component t, Component msg) {} }
