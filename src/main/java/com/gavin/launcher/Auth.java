package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.awt.Desktop;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Microsoft / Xbox / Minecraft sign-in using the OAuth2 <b>device code flow</b>.
 *
 * <p>The launcher never handles the password: it shows a short code, the user signs
 * in at microsoft.com/link in their own browser, and we poll until Microsoft hands
 * back a token. We then walk the chain MS token -> Xbox Live -> XSTS -> Minecraft,
 * ending with a Minecraft access token + the player's real name and UUID.
 *
 * <p>Needs a free Azure "application (client) ID": a public-client app that allows
 * device-code flow and the {@code XboxLive.signin} scope.
 */
public final class Auth {

    private static final Gson GSON = new Gson();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    private static final String DEVICE_CODE =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode";
    private static final String AUTHORIZE =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize";
    private static final String TOKEN =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
    private static final String SCOPE = "XboxLive.signin offline_access";

    /** What the user must do to sign in (shown in the GUI). */
    public static final class DeviceCode {
        public String deviceCode, userCode, verificationUri;
        public int interval = 5, expiresIn = 900;
    }

    /** A ready-to-launch session (online, or a saved account played with no internet). */
    public static final class Session {
        public final String name, uuid, accessToken, xuid, refreshToken;
        public final boolean offline;       // no internet: singleplayer only
        Session(String name, String uuid, String accessToken, String xuid, String refreshToken) {
            this(name, uuid, accessToken, xuid, refreshToken, false);
        }
        private Session(String name, String uuid, String accessToken, String xuid, String refreshToken, boolean offline) {
            this.name = name; this.uuid = uuid; this.accessToken = accessToken;
            this.xuid = xuid; this.refreshToken = refreshToken; this.offline = offline;
        }
    }

    /**
     * A singleplayer-only session for an account that already signed in here, or null if it never did.
     * Accounts are only saved after Mojang confirms they own the game, so this can't be used without one.
     */
    static Session offlineSession(Config.Account a) {
        if (a.uuid == null || a.uuid.isBlank() || a.refreshToken == null || a.refreshToken.isBlank()) return null;
        return new Session(a.name, a.uuid.replace("-", ""), "0", "0", a.refreshToken, true);
    }

    public interface Progress { void say(String msg); }

    // ------------------------------------------------------------- official capes

    /** All capes the account owns, from the Mojang profile: [{id, alias, state, url}]. */
    public static com.google.gson.JsonArray listCapes(String mcToken) throws Exception {
        HttpResponse<String> r = HTTP.send(
                HttpRequest.newBuilder(URI.create("https://api.minecraftservices.com/minecraft/profile"))
                        .header("Authorization", "Bearer " + mcToken).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) {
            throw new RuntimeException("HTTP " + r.statusCode() + " fetching capes");
        }
        JsonObject p = GSON.fromJson(r.body(), JsonObject.class);
        return p.has("capes") ? p.getAsJsonArray("capes") : new com.google.gson.JsonArray();
    }

    /** Equips one of the account's own capes account-wide (what minecraft.net does). */
    public static void setActiveCape(String mcToken, String capeId) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("capeId", capeId);
        HttpRequest req = HttpRequest.newBuilder(
                        URI.create("https://api.minecraftservices.com/minecraft/profile/capes/active"))
                .header("Authorization", "Bearer " + mcToken)
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(GSON.toJson(body)))
                .build();
        HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) {
            throw new RuntimeException("HTTP " + r.statusCode() + " equipping cape");
        }
    }

    // ------------------------------------------------------------- step 1: device code

    /** Changes the real skin of the account, for everyone to see. The picture must be a 64x64 or 64x32 PNG. */
    static void setSkin(String mcToken, Path png, boolean slim) throws Exception {
        String line = "----RealityClient" + Long.toHexString(System.nanoTime());
        var body = new ByteArrayOutputStream();
        body.write(("--" + line + "\r\nContent-Disposition: form-data; name=\"variant\"\r\n\r\n" + (slim ? "slim" : "classic")
                + "\r\n--" + line + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(Files.readAllBytes(png));
        body.write(("\r\n--" + line + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create("https://api.minecraftservices.com/minecraft/profile/skins"))
                .header("Authorization", "Bearer " + mcToken).header("Content-Type", "multipart/form-data; boundary=" + line)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() == 429) throw new IOException("Minecraft says you changed it too often. Wait a minute and try again");
        if (r.statusCode() / 100 != 2) throw new IOException("Minecraft didn't accept it (HTTP " + r.statusCode() + ")");
    }

    public static DeviceCode startDeviceCode(String clientId) throws Exception {
        String body = form("client_id", clientId, "scope", SCOPE);
        JsonObject r = postForm(DEVICE_CODE, body);
        DeviceCode dc = new DeviceCode();
        dc.deviceCode = r.get("device_code").getAsString();
        dc.userCode = r.get("user_code").getAsString();
        dc.verificationUri = r.get("verification_uri").getAsString();
        if (r.has("interval")) dc.interval = r.get("interval").getAsInt();
        if (r.has("expires_in")) dc.expiresIn = r.get("expires_in").getAsInt();
        return dc;
    }

    /** Polls Microsoft until the user finishes signing in, then completes the whole chain. */
    public static Session pollForToken(String clientId, DeviceCode dc, Progress progress) throws Exception {
        int interval = dc.interval;
        long deadline = System.currentTimeMillis() + dc.expiresIn * 1000L;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(interval * 1000L);
            String body = form(
                    "grant_type", "urn:ietf:params:oauth:grant-type:device_code",
                    "client_id", clientId,
                    "device_code", dc.deviceCode);
            HttpResponse<String> resp = rawPostForm(TOKEN, body);
            JsonObject r = GSON.fromJson(resp.body(), JsonObject.class);
            if (resp.statusCode() == 200) {
                return completeChain(r.get("access_token").getAsString(),
                        r.get("refresh_token").getAsString(), progress);
            }
            String err = r.has("error") ? r.get("error").getAsString() : "unknown";
            switch (err) {
                case "authorization_pending" -> { /* keep waiting */ }
                case "slow_down" -> interval += 5;
                case "authorization_declined" -> throw new RuntimeException("Sign-in was declined.");
                case "expired_token" -> throw new RuntimeException("The code expired. Try again.");
                default -> throw new RuntimeException("Sign-in failed: " + err);
            }
        }
        throw new RuntimeException("Timed out waiting for sign-in.");
    }

    // ------------------------------------------------------------- interactive (browser) sign-in

    /**
     * Interactive sign-in via the OAuth2 <b>authorization-code flow (PKCE)</b> with a
     * loopback redirect. Opens the system browser with {@code prompt=select_account}, so
     * you choose WHICH Microsoft email to use every time — like Dawn. A tiny local HTTP
     * server catches the redirect. Throws if the browser/redirect can't be used, so the
     * caller can fall back to the device-code flow.
     */
    public static Session signInInteractive(String clientId, Progress p) throws Exception {
        // PKCE verifier + challenge
        byte[] vb = new byte[64];
        new SecureRandom().nextBytes(vb);
        String verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(vb);
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256")
                        .digest(verifier.getBytes(StandardCharsets.US_ASCII)));

        com.sun.net.httpserver.HttpServer server =
                com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        String redirect = "http://localhost:" + port;
        CompletableFuture<String> codeFuture = new CompletableFuture<>();

        server.createContext("/", ex -> {
            String code = null, err = null;
            String q = ex.getRequestURI().getQuery();
            if (q != null) for (String kv : q.split("&")) {
                int i = kv.indexOf('=');
                if (i < 0) continue;
                String k = kv.substring(0, i);
                String val = URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8);
                if (k.equals("code")) code = val;
                else if (k.equals("error_description")) err = val;
                else if (k.equals("error") && err == null) err = val;
            }
            boolean ok = code != null;
            String html = "<!doctype html><html><body style='font-family:system-ui,sans-serif;"
                    + "background:#121316;color:#e8e8ea;text-align:center;padding-top:64px'>"
                    + "<h2 style='color:" + (ok ? "#36c26b" : "#e23b3b") + "'>"
                    + (ok ? "Signed in to Reality Client ✔" : "Sign-in failed") + "</h2>"
                    + "<p>You can close this tab and go back to Reality Client.</p></body></html>";
            byte[] b = html.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, b.length);
            try (var os = ex.getResponseBody()) { os.write(b); }
            if (ok) codeFuture.complete(code);
            else codeFuture.completeExceptionally(new RuntimeException(err != null ? err : "cancelled"));
        });
        server.start();
        try {
            String url = AUTHORIZE
                    + "?client_id=" + enc(clientId)
                    + "&response_type=code"
                    + "&redirect_uri=" + enc(redirect)
                    + "&response_mode=query"
                    + "&scope=" + enc(SCOPE)
                    + "&prompt=select_account"
                    + "&code_challenge=" + challenge
                    + "&code_challenge_method=S256";
            say(p, "Opening your browser — pick which Microsoft account to use…");
            if (!Desktop.isDesktopSupported()
                    || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                throw new RuntimeException("no system browser");
            }
            Desktop.getDesktop().browse(URI.create(url));
            String code = codeFuture.get(5, TimeUnit.MINUTES);
            JsonObject r = postForm(TOKEN, form(
                    "client_id", clientId,
                    "grant_type", "authorization_code",
                    "code", code,
                    "redirect_uri", redirect,
                    "code_verifier", verifier,
                    "scope", SCOPE));
            return completeChain(r.get("access_token").getAsString(),
                    r.get("refresh_token").getAsString(), p);
        } finally {
            server.stop(0);
        }
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    // ------------------------------------------------------------- remembered sign-ins

    private static final long REMEMBER_MS = 12 * 3600_000L;
    private record Remembered(Session session, long until) { }
    /** Sign-ins by account name. Only in memory: closing the launcher forgets them. */
    private static final Map<String, Remembered> REMEMBERED = new ConcurrentHashMap<>();

    /** Signs in, or reuses a sign-in from the last 12 hours if Minecraft still accepts it. Keeps the account's token up to date. */
    static Session session(String clientId, Config.Account a, Progress p) throws Exception {
        Remembered r = REMEMBERED.get(a.name);
        if (r != null && r.session.refreshToken.equals(a.refreshToken) && System.currentTimeMillis() < r.until && accepted(r.session)) {
            say(p, "Already signed in as " + a.name);
            return r.session;
        }
        REMEMBERED.remove(a.name);
        Session s = refresh(clientId, a.refreshToken, p);
        a.uuid = s.uuid;
        a.refreshToken = s.refreshToken;
        REMEMBERED.put(a.name, new Remembered(s, System.currentTimeMillis() + REMEMBER_MS));
        return s;
    }

    private static boolean accepted(Session s) throws Exception {
        int code = HTTP.send(HttpRequest.newBuilder(URI.create("https://api.minecraftservices.com/minecraft/profile"))
                .header("Authorization", "Bearer " + s.accessToken).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        return code / 100 == 2;
    }

    // ------------------------------------------------------------- refresh (silent re-login)

    public static Session refresh(String clientId, String refreshToken, Progress progress) throws Exception {
        String body = form(
                "grant_type", "refresh_token",
                "client_id", clientId,
                "refresh_token", refreshToken,
                "scope", SCOPE);
        JsonObject r = postForm(TOKEN, body);
        String newRefresh = r.has("refresh_token") ? r.get("refresh_token").getAsString() : refreshToken;
        return completeChain(r.get("access_token").getAsString(), newRefresh, progress);
    }

    // ------------------------------------------------------------- MS -> Xbox -> XSTS -> Minecraft

    private static Session completeChain(String msAccessToken, String refreshToken, Progress p) throws Exception {
        say(p, "Signing in to Xbox Live…");
        JsonObject xbl = postJson("https://user.auth.xboxlive.com/user/authenticate",
                "{\"Properties\":{\"AuthMethod\":\"RPS\",\"SiteName\":\"user.auth.xboxlive.com\","
              + "\"RpsTicket\":\"d=" + msAccessToken + "\"},"
              + "\"RelyingParty\":\"http://auth.xboxlive.com\",\"TokenType\":\"JWT\"}");
        String xblToken = xbl.get("Token").getAsString();
        String uhs = xbl.getAsJsonObject("DisplayClaims").getAsJsonArray("xui")
                .get(0).getAsJsonObject().get("uhs").getAsString();

        say(p, "Authorizing (XSTS)…");
        HttpResponse<String> xstsResp = rawPostJson("https://xsts.auth.xboxlive.com/xsts/authorize",
                "{\"Properties\":{\"SandboxId\":\"RETAIL\",\"UserTokens\":[\"" + xblToken + "\"]},"
              + "\"RelyingParty\":\"rp://api.minecraftservices.com/\",\"TokenType\":\"JWT\"}");
        if (xstsResp.statusCode() == 401) {
            JsonObject e = GSON.fromJson(xstsResp.body(), JsonObject.class);
            long xerr = e.has("XErr") ? e.get("XErr").getAsLong() : 0;
            throw new RuntimeException(switch ((int) xerr) {
                case (int) 2148916233L -> "This Microsoft account has no Xbox profile. Sign in once at xbox.com first.";
                case (int) 2148916238L -> "This looks like a child account; it must be added to a Family to play.";
                default -> "Xbox authorization failed (XErr " + xerr + ").";
            });
        }
        JsonObject xsts = GSON.fromJson(xstsResp.body(), JsonObject.class);
        String xstsToken = xsts.get("Token").getAsString();
        String xuid = "0";
        try {
            xuid = xsts.getAsJsonObject("DisplayClaims").getAsJsonArray("xui")
                    .get(0).getAsJsonObject().get("xid").getAsString();
        } catch (Exception ignored) { }

        say(p, "Logging in to Minecraft…");
        JsonObject mc = postJson("https://api.minecraftservices.com/authentication/login_with_xbox",
                "{\"identityToken\":\"XBL3.0 x=" + uhs + ";" + xstsToken + "\"}");
        String mcToken = mc.get("access_token").getAsString();

        say(p, "Fetching your profile…");
        HttpResponse<String> prof = HTTP.send(
                HttpRequest.newBuilder(URI.create("https://api.minecraftservices.com/minecraft/profile"))
                        .header("Authorization", "Bearer " + mcToken).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (prof.statusCode() == 404) {
            throw new RuntimeException("This account doesn't own Minecraft: Java Edition.");
        }
        if (prof.statusCode() / 100 != 2) throw new RuntimeException("HTTP " + prof.statusCode() + " from Minecraft's profile service");
        JsonObject profile = GSON.fromJson(prof.body(), JsonObject.class);
        String name = profile.get("name").getAsString();
        String uuid = profile.get("id").getAsString(); // 32 hex, no dashes

        say(p, "Signed in as " + name);
        return new Session(name, uuid, mcToken, xuid, refreshToken);
    }

    // ------------------------------------------------------------- tiny HTTP helpers

    private static void say(Progress p, String msg) { if (p != null) p.say(msg); }

    private static String form(String... kv) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < kv.length; i += 2) {
            if (i > 0) sb.append('&');
            sb.append(URLEncoder.encode(kv[i], StandardCharsets.UTF_8)).append('=')
              .append(URLEncoder.encode(kv[i + 1], StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    private static JsonObject postForm(String url, String body) throws Exception {
        HttpResponse<String> r = rawPostForm(url, body);
        if (r.statusCode() / 100 != 2) throw new RuntimeException("HTTP " + r.statusCode() + ": " + r.body());
        return GSON.fromJson(r.body(), JsonObject.class);
    }

    private static HttpResponse<String> rawPostForm(String url, String body) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static JsonObject postJson(String url, String json) throws Exception {
        HttpResponse<String> r = rawPostJson(url, json);
        if (r.statusCode() / 100 != 2) throw new RuntimeException("HTTP " + r.statusCode() + ": " + r.body());
        return GSON.fromJson(r.body(), JsonObject.class);
    }

    private static HttpResponse<String> rawPostJson(String url, String json) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
