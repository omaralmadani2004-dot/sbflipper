package net.minecraft.client.gui.screens; public class ConfirmLinkScreen { public static String last; public static void confirmLinkNow(Screen s, java.net.URI u) { last = u.toString(); } }
