package dev.sbflipper.core;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Writes unexpected errors to the game log (once per place) and turns them into a short readable message. */
public final class Errors {
	private Errors() {}

	private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

	/** Logs the full stack trace the first time a given place fails, so one bad item can't spam the log. */
	public static void once(String where, Throwable t) {
		Throwable c = unwrap(t);
		String at = firstOwnFrame(c);
		if (SEEN.size() < 200 && SEEN.add(where + "|" + at)) {
			System.err.println("[SkyBlock Flipper] Error in " + where + ": " + c);
			c.printStackTrace();
		}
	}

	/** "NullPointerException at UpgradeValuator.compute:72" style text for the window. */
	public static String describe(Throwable t) {
		Throwable c = unwrap(t);
		String msg = c.getMessage();
		String name = c.getClass().getSimpleName();
		String at = firstOwnFrame(c);
		return name + (msg == null || msg.isBlank() ? "" : ": " + msg) + (at.isEmpty() ? "" : " at " + at);
	}

	public static Throwable unwrap(Throwable t) {
		Throwable c = t;
		while ((c instanceof java.util.concurrent.CompletionException || c instanceof java.util.concurrent.ExecutionException) && c.getCause() != null) {
			c = c.getCause();
		}
		return c;
	}

	private static String firstOwnFrame(Throwable c) {
		for (StackTraceElement e : c.getStackTrace()) {
			if (e.getClassName().startsWith("dev.sbflipper.")) {
				String cls = e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1);
				return cls + "." + e.getMethodName() + ":" + e.getLineNumber();
			}
		}
		return "";
	}
}
