package dev.sbflipper.core;

import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Looking up a profile on SkyCrypt, against a local stand-in: what is read, and where the key goes. */
public class SkyCryptTest {
	static int failed;

	static void check(String what, boolean ok) {
		System.out.println((ok ? "ok   " : "FAIL ") + what);
		if (!ok) failed++;
	}

	static String error(String uuid, String key) throws InterruptedException {
		try {
			SkyCrypt.lookup(uuid, "", key);
			return null;
		} catch (java.io.IOException e) {
			return (e instanceof SkyCrypt.LookupException ? "" : "RAW ") + e.getMessage();
		}
	}

	public static void main(String[] a) throws Exception {
		String uuid = "00000000-0000-0001-0000-000000000002", key = "test-key-123";
		Map<String, String> answers = new ConcurrentHashMap<>();
		List<String> asked = new ArrayList<>(), elsewhere = new ArrayList<>();
		int[] status = {200};
		HttpServer other = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		other.createContext("/", ex -> {
			elsewhere.add(String.valueOf(ex.getRequestHeaders().getFirst("x-api-key")));
			ex.sendResponseHeaders(200, 2);
			ex.getResponseBody().write("{}".getBytes());
			ex.close();
		});
		other.start();
		HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		srv.createContext("/", ex -> {
			String path = ex.getRequestURI().toString();
			asked.add(path + " " + ex.getRequestHeaders().getFirst("x-api-key"));
			byte[] b = answers.getOrDefault(status[0] == 200 ? path.split("/")[2] : "error", "{}").getBytes(StandardCharsets.UTF_8);
			if (status[0] == 302) ex.getResponseHeaders().add("Location", "http://127.0.0.1:" + other.getAddress().getPort() + "/steal");
			ex.sendResponseHeaders(status[0], b.length);
			ex.getResponseBody().write(b);
			ex.close();
		});
		srv.start();
		SkyCrypt.base = "http://127.0.0.1:" + srv.getAddress().getPort();
		answers.put("stats", "{\"profile_id\":\"abc-123\",\"profile_cute_name\":\"Blueberry\",\"skyblock_level\":{\"level\":151},\"skills\":{\"skills\":{\"mining\":{\"level\":42},\"combat\":{\"level\":30}}}}");
		answers.put("combined", "{\"gear\":{\"armor\":{\"armor\":[{\"display_name\":\"\\u00a76Ancient Necron's Chestplate \\u272a\\u272a\",\"lore\":[],\"rarity\":\"legendary\"}]},\"wardrobe\":[[null,{\"display_name\":\"Warden Helmet\",\"lore\":[]}]]},"
				+ "\"pets\":{\"pets\":[{\"type\":\"GRIFFIN\",\"rarity\":\"LEGENDARY\",\"level\":{\"level\":100},\"maxLevel\":100,\"display_name\":\"Griffin\"}],\"missing\":[{\"type\":\"LION\",\"rarity\":\"EPIC\",\"level\":1,\"maxLevel\":100,\"display_name\":\"Lion\"}]},"
				+ "\"accessories\":{\"magicalPower\":{\"total\":812},\"missing\":[{\"display_name\":\"Hegemony Artifact\",\"lore\":[]}]},\"attributes\":[{\"abilityName\":\"Mythological Ruler\",\"abilityLevel\":7}]}");
		answers.put("inventory", "[{\"name\":\"Ender Chest\",\"items\":[{},{\"display_name\":\"\\u269a Heroic Hyperion \\u272a\\u272a\\u272a\\u272a\\u272a\\u278c\",\"recombobulated\":true,\"lore\":[\"\\u00a79Looting V, \\u00a7d\\u00a7lUltimate Wise V\"],\"containsItems\":[{\"display_name\":\"Enchanted Flint x64\",\"lore\":[]}]}]}]");
		PrintStream out = System.out, err = System.err;
		ByteArrayOutputStream log = new ByteArrayOutputStream();
		System.setOut(new PrintStream(log, true));
		System.setErr(new PrintStream(log, true));
		SkyCrypt.Profile p = SkyCrypt.lookup(uuid, "Blueberry", key);
		Map<String, String> names = Map.of("Necron's Chestplate", "POWER_WITHER_CHESTPLATE", "Warden Helmet", "WARDEN_HELMET", "Hyperion", "HYPERION", "Enchanted Flint", "ENCHANTED_FLINT", "Hegemony Artifact", "HEGEMONY_ARTIFACT");
		Set<String> ids = SkyCrypt.ids(p, names::get);
		List<String> calls = List.copyOf(asked);
		status[0] = 401;
		String badKey = error(uuid, key);
		status[0] = 404;
		answers.put("error", "{\"code\":\"NOT_CACHED\"}");
		String notCached = error(uuid, key);
		status[0] = 429;
		String tooMany = error(uuid, key);
		status[0] = 302;
		String moved = error(uuid, key);
		int before = asked.size();
		String badKeyText = error(uuid, "a\nb"), noUuid = error("../x", key);
		System.setOut(out);
		System.setErr(err);
		check("three requests, own uuid only, key in the header", calls.equals(List.of("/api/stats/00000000000000010000000000000002/Blueberry " + key, "/api/combined/00000000000000010000000000000002/abc-123 " + key, "/api/inventory/00000000000000010000000000000002/abc-123 " + key)));
		check("armor, wardrobe, ender chest and bags are found " + ids, ids.containsAll(Set.of("POWER_WITHER_CHESTPLATE", "WARDEN_HELMET", "HYPERION", "ENCHANTED_FLINT")));
		check("what you're missing isn't counted as owned", !ids.contains("HEGEMONY_ARTIFACT") && !ids.contains("LION;3"));
		Kit hype = SkyCrypt.kits(p, names::get).get("HYPERION");
		check("enchants, reforge, stars, recomb and magical power " + hype, hype.enchant("Looting V") == 1 && hype.enchant("Ultimate Wise V") == 1 && hype.stars() == 8 && hype.recombobulated() && p.levels().get("magical_power") == 812);
		check("pets with rarity, attributes and levels", ids.contains("GRIFFIN;4") && p.attributes().get("mythological ruler") == 7 && p.levels().get("skill_level:mining") == 42 && p.levels().get("skyblock_level") == 151);
		check("bad key: " + badKey, badKey != null && badKey.contains("didn't accept the key"));
		check("not cached: " + notCached, notCached != null && notCached.contains("Open it on their site"));
		check("too many: " + tooMany, tooMany != null && tooMany.contains("Too many"));
		check("a redirect is refused and the key doesn't follow it: " + moved, moved != null && elsewhere.isEmpty());
		check("a broken key or player id isn't sent", badKeyText != null && noUuid != null && asked.size() == before);
		check("the key is never printed or in a message", !log.toString().contains(key) && !(badKey + notCached + tooMany + moved).contains(key));
		OwnedGear gear = new OwnedGear(null);
		gear.readSkyCrypt(p, ids, SkyCrypt.kits(p, names::get));
		check("the profile counts as read gear", gear.profile().equals("Blueberry") && gear.checked("skycrypt") && gear.owns("HYPERION") && gear.owns("GRIFFIN;4") && gear.kit("HYPERION").stars() == 8 && gear.levels().get("skill_level:combat") == 30);
		srv.stop(0);
		other.stop(0);
		System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
		System.exit(failed == 0 ? 0 : 1);
	}
}
