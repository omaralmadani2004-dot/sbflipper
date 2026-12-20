package dev.sbflipper.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Thin wrapper around java.net.http, for Hypixel's public API, GitHub, SkyCofl and (with your own key) SkyCrypt. */
public final class Http {
	/** Overridable so tests can point the mod at a local server. */
	public static String hypixelBase = "https://api.hypixel.net";
	public static String neuRepoZip = "https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO/archive/refs/heads/master.zip";

	private static final HttpClient CLIENT = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	/** For requests that carry a key: it must only go where it was meant to. */
	private static final HttpClient DIRECT = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();

	private Http() {}

	/** An answer other than 200. */
	public static final class StatusException extends IOException {
		public final int status;
		public final String body;

		StatusException(int status, String url, String body) {
			super("HTTP " + status + " for " + url);
			this.status = status;
			this.body = body;
		}
	}

	private static JsonElement send(HttpClient client, HttpRequest.Builder b, String url) throws IOException, InterruptedException {
		HttpRequest req = b.timeout(Duration.ofSeconds(40)).header("User-Agent", "SBFlipper/1.9 (info-only flip finder)").build();
		HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
		if (res.statusCode() != 200) throw new StatusException(res.statusCode(), url, res.body());
		try {
			return JsonParser.parseString(res.body());
		} catch (RuntimeException e) {
			throw new IOException("not JSON: " + url);
		}
	}

	/** Any JSON, with extra headers. With headers, redirects aren't followed. */
	public static JsonElement getElement(String url, Map<String, String> headers) throws IOException, InterruptedException {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).GET();
		headers.forEach(b::header);
		return send(headers.isEmpty() ? CLIENT : DIRECT, b, url);
	}

	public static JsonElement postJson(String url, String body) throws IOException, InterruptedException {
		return send(CLIENT, HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)), url);
	}

	private static HttpRequest request(String url) {
		return HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(30))
				.header("User-Agent", "SBFlipper/1.0 (info-only flip finder)")
				.header("Accept-Encoding", "identity")
				.GET().build();
	}

	public static JsonObject getJson(String url) throws IOException, InterruptedException {
		HttpResponse<String> res = CLIENT.send(request(url), HttpResponse.BodyHandlers.ofString());
		if (res.statusCode() != 200) throw new IOException("HTTP " + res.statusCode() + " for " + url);
		return JsonParser.parseString(res.body()).getAsJsonObject();
	}

	public static CompletableFuture<JsonObject> getJsonAsync(String url) {
		return CLIENT.sendAsync(request(url), HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
			if (res.statusCode() != 200) throw new RuntimeException("HTTP " + res.statusCode() + " for " + url);
			return JsonParser.parseString(res.body()).getAsJsonObject();
		});
	}

	public static byte[] getBytes(String url) throws IOException, InterruptedException {
		HttpResponse<byte[]> res = CLIENT.send(request(url), HttpResponse.BodyHandlers.ofByteArray());
		if (res.statusCode() != 200) throw new IOException("HTTP " + res.statusCode() + " for " + url);
		return res.body();
	}
}
