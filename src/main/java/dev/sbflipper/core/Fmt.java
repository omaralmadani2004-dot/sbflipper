package dev.sbflipper.core;

import java.util.Locale;
import java.util.regex.Pattern;

/** Small formatting helpers shared by the engines and the chat layer. */
public final class Fmt {
	private static final Pattern COLOR_CODES = Pattern.compile("§.");

	private Fmt() {}

	/** 1234 -> "1.2k", 3_400_000 -> "3.4M". */
	public static String coins(double v) {
		double a = Math.abs(v);
		String s;
		if (a >= 1_000_000_000) s = trim(v / 1_000_000_000.0) + "B";
		else if (a >= 1_000_000) s = trim(v / 1_000_000.0) + "M";
		else if (a >= 1_000) s = trim(v / 1_000.0) + "k";
		else if (a >= 100) s = String.format(Locale.ROOT, "%.0f", v);
		else s = String.format(Locale.ROOT, "%.1f", v);
		return s;
	}

	private static String trim(double v) {
		return Math.abs(v) >= 100 ? String.format(Locale.ROOT, "%.0f", v) : String.format(Locale.ROOT, "%.1f", v);
	}

	/** "10m" -> 10_000_000, "500k" -> 500_000, "1.5b", "2500". Throws NumberFormatException. */
	public static double parseCoins(String s) {
		String t = s.trim().toLowerCase(Locale.ROOT).replace(",", "").replace("_", "");
		double mult = 1;
		if (t.endsWith("k")) mult = 1e3;
		else if (t.endsWith("m")) mult = 1e6;
		else if (t.endsWith("b")) mult = 1e9;
		if (mult != 1) t = t.substring(0, t.length() - 1);
		double v = Double.parseDouble(t) * mult;
		if (v < 0 || Double.isNaN(v) || Double.isInfinite(v)) throw new NumberFormatException(s);
		return v;
	}

	public static String pct(double fraction) {
		return String.format(Locale.ROOT, "%.1f%%", fraction * 100);
	}

	public static String duration(long seconds) {
		if (seconds >= 86400 && seconds % 86400 == 0) return (seconds / 86400) + "d";
		if (seconds >= 3600) return String.format(Locale.ROOT, "%.1fh", seconds / 3600.0).replace(".0h", "h");
		if (seconds >= 60) return (seconds / 60) + "m";
		return seconds + "s";
	}

	public static String stripColor(String s) {
		return s == null ? "" : COLOR_CODES.matcher(s).replaceAll("");
	}

	/** ENCHANTED_DIAMOND_BLOCK -> "Enchanted Diamond Block" (fallback when no display name is known). */
	public static String prettyId(String id) {
		StringBuilder sb = new StringBuilder();
		for (String part : id.replace(':', ' ').replace('-', ' ').split("_")) {
			if (part.isEmpty()) continue;
			if (sb.length() > 0) sb.append(' ');
			sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1).toLowerCase(Locale.ROOT));
		}
		return sb.toString();
	}

	public static int parseInt(String s, int fallback) {
		try {
			return Integer.parseInt(s.trim());
		} catch (RuntimeException e) {
			return fallback;
		}
	}

	private static final String[] ROMAN = {"0", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

	public static String roman(int n) {
		return n >= 0 && n < ROMAN.length ? ROMAN[n] : String.valueOf(n);
	}
}
