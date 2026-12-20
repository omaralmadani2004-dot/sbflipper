package dev.sbflipper.client;

import dev.sbflipper.core.*;
import java.util.*;

public class AlertTest {
	static int fails;
	static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }
	public static void main(String[] a) throws Exception {
		String t = SnipeTitle.fill("&d&lSNIPE &a+{profit} &7{item} {price}>{value} {pct} [{key}] &zkeep", "Hyperion", 550e6, 617e6, 45.9e6, 0.083, "J");
		check(t.equals("\u00a7d\u00a7lSNIPE \u00a7a+45.9M \u00a77Hyperion 550M>617M 8.3% [J] &zkeep"), "title placeholders and & colours (invalid code left alone): " + t);
		check(AlertSound.next("off").equals("pling") && AlertSound.next("pling").equals("bell") && AlertSound.label("levelup").equals("Level up"), "sound cycle wraps around, labels");
		java.nio.file.Path f = java.nio.file.Files.createTempFile("cfg", ".json");
		java.nio.file.Files.writeString(f, "{\"budget\": 5000000}");
		FlipConfig old = FlipConfig.load(f);
		check(old.snipeTitleText.equals(FlipConfig.DEFAULT_TITLE) && old.snipeSound.equals("pling") && old.snipeToast && old.snipeTitle && old.alertSounds && old.noticeToasts,
				"an old config file gets every new alert part switched on with defaults");
		System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
		System.exit(fails == 0 ? 0 : 1);
	}
}
