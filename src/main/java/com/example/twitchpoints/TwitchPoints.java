package com.example.twitchpoints;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpRequest.Builder;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.WebSocket.Listener;
import java.nio.charset.StandardCharsets;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.ServerStarted;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.ServerStopping;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents.AllowChatMessage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TwitchPoints implements ModInitializer {
   static final Logger LOG = LoggerFactory.getLogger("streamcraft");
   private static final Pattern SETUP = Pattern.compile("(?i)\\s*twitch\\s+([a-z0-9]{10,64}|pause|resume|reload|login)\\s*");
   static final String SCOPE = "channel:manage:redemptions";
   static final String WS_URL = "wss://eventsub.wss.twitch.tv/ws";
   private TwitchPoints.Session session;

   public void onInitialize() {
      ServerLifecycleEvents.SERVER_STARTED.register((ServerStarted)var1 -> {
         this.session = new TwitchPoints.Session(var1);
         this.session.start();
      });
      ServerLifecycleEvents.SERVER_STOPPING.register((ServerStopping)var1 -> {
         if (this.session != null) {
            this.session.stop();
         }

         this.session = null;
      });
      ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((AllowChatMessage)(var1, var2, var3) -> {
         Matcher var4 = SETUP.matcher(var1.signedContent());
         if (this.session != null && var4.matches()) {
            String var5 = var4.group(1).toLowerCase(Locale.ROOT);
            if (!this.session.claim(var2.getScoreboardName())) {
               return true;
            }

            if (var5.equals("login")) {
               this.session.showLogin();
            } else if (var5.length() < 10) {
               this.session.control(var5);
            } else {
               this.session.setClientId(var5);
            }

            return false;
         } else {
            return true;
         }
      });
   }

   static class GameCloser {
      static void close() {
         Minecraft var0 = Minecraft.getInstance();
         var0.execute(var0::stop);
      }
   }

   static class Session {
      private final MinecraftServer server;
      private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10L)).build();
      private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(var0 -> {
         Thread var1x = new Thread(var0, "twitchpoints");
         var1x.setDaemon(true);
         return var1x;
      });
      private final Path dir = FabricLoader.getInstance().getConfigDir().resolve("twitchpoints");
      private final LinkedHashSet<String> seen = new LinkedHashSet();
      private String clientId;
      private String accessToken;
      private volatile String userId;
      private volatile String owner;
      private volatile String loginLink;
      private volatile String loginCode;
      private String channel;
      private final Map<String, String> rewardIds = new HashMap();
      private WebSocket socket;
      private int generation;
      private long lastMessage;
      private long timeoutMs = 30000L;

      Session(MinecraftServer var1) {
         this.server = var1;
      }

      void start() {
         this.worker.execute(() -> {
            try {
               Files.createDirectories(this.dir, new FileAttribute[0]);
               this.rewardsFile();
               Path var1 = this.dir.resolve("owner.txt");
               if (this.owner == null && Files.exists(var1, new LinkOption[0])) {
                  this.owner = Files.readString(var1).trim();
               }

               Path var2 = this.dir.resolve("client_id.txt");
               if (Files.exists(var2, new LinkOption[0])) {
                  this.clientId = Files.readString(var2).trim();
               }

               this.connectFresh();
            } catch (IOException var3) {
               TwitchPoints.LOG.error("Could not read the config folder", var3);
            }
         });
         this.worker.scheduleWithFixedDelay(() -> {
            if (this.clientId == null) {
               this.say("Setup: press T and type   twitch YOUR_CLIENT_ID   (from dev.twitch.tv/console/apps)");
            }
         }, 5L, 30L, TimeUnit.SECONDS);
         this.worker.scheduleWithFixedDelay(() -> {
            if (this.socket != null && System.currentTimeMillis() - this.lastMessage > this.timeoutMs) {
               TwitchPoints.LOG.warn("Twitch went quiet, reconnecting");
               this.drop();
               this.connectFresh();
            }
         }, 5L, 5L, TimeUnit.SECONDS);
      }

      void setClientId(String var1) {
         this.run(() -> {
            if (this.clientId != null) {
               this.say("Already set up. To change it, delete config/twitchpoints/client_id.txt and reload.");
            } else {
               try {
                  Files.writeString(this.dir.resolve("client_id.txt"), var1, new OpenOption[0]);
                  this.clientId = var1;
                  this.say("Client ID saved. Connecting...");
                  this.connectFresh();
               } catch (IOException var3) {
                  TwitchPoints.LOG.error("Could not save the client ID", var3);
               }
            }
         });
      }

      boolean claim(String var1) {
         if (this.owner != null) {
            return this.owner.equals(var1);
         }

         this.owner = var1;
         this.run(() -> {
            try {
               Files.writeString(this.dir.resolve("owner.txt"), var1, new OpenOption[0]);
            } catch (IOException var3) {
               TwitchPoints.LOG.error("Could not save the owner", var3);
            }
         });
         return true;
      }

      void showLogin() {
         String var1 = this.loginLink;
         String var2 = this.loginCode;
         if (var1 == null) {
            this.say("No login is waiting.");
         } else {
            String var3 = this.owner != null ? this.owner : (this.server.isDedicatedServer() ? null : "@a");
            if (var3 == null) {
               this.say("To get the Twitch login link, the streamer should type: twitch login");
            } else {
               this.command(
                  "tellraw "
                     + var3
                     + " {\"text\":\"[Twitch] CLICK HERE to log in. Code: "
                     + var2
                     + " (hide your stream first!)\",\"color\":\"yellow\",\"underlined\":true,\"click_event\":{\"action\":\"open_url\",\"url\":\""
                     + var1
                     + "\"}}"
               );
            }
         }
      }

      void control(String var1) {
         this.run(() -> {
            if (this.userId == null) {
               this.say("Not connected to Twitch yet.");
            } else {
               try {
                  if (var1.equals("reload")) {
                     this.syncRewards();
                  } else {
                     this.setPaused(var1.equals("pause"));
                     this.say("All rewards " + (var1.equals("pause") ? "paused." : "resumed."));
                  }
               } catch (Exception var3) {
                  TwitchPoints.LOG.error("Could not {} rewards", var1, var3);
                  this.say("That did not work. See the log.");
               }
            }
         });
      }

      void stop() {
         if (this.userId != null) {
            try {
               this.worker.submit(() -> {
                  this.disableRewards();
                  return null;
               }).get(8L, TimeUnit.SECONDS);
            } catch (Exception var2) {
               TwitchPoints.LOG.warn("Could not disable rewards: {}", var2.toString());
            }
         }

         this.worker.shutdownNow();
         if (this.socket != null) {
            this.socket.abort();
         }
      }

      private void drop() {
         this.generation++;
         if (this.socket != null) {
            this.socket.abort();
         }

         this.socket = null;
      }

      private void retryLater() {
         if (!this.worker.isShutdown()) {
            this.worker.schedule(this::connectFresh, 15L, TimeUnit.SECONDS);
         }
      }

      private void connectFresh() {
         if (this.clientId != null) {
            try {
               this.authenticate();
               this.drop();
               this.open("wss://eventsub.wss.twitch.tv/ws", true);
            } catch (InterruptedException var2) {
               Thread.currentThread().interrupt();
            } catch (Exception var3) {
               if (this.clientId == null) {
                  return;
               }

               TwitchPoints.LOG.error("Could not connect to Twitch: {}", var3.toString());
               this.say("Twitch connection failed, retrying. See the log.");
               this.retryLater();
            }
         }
      }

      private void authenticate() throws Exception {
         Files.createDirectories(this.dir, new FileAttribute[0]);
         Path var1 = this.dir.resolve("login-token.txt");
         if (Files.exists(var1, new LinkOption[0])) {
            HttpResponse var2 = this.form(
               "https://id.twitch.tv/oauth2/token", "client_id", this.clientId, "grant_type", "refresh_token", "refresh_token", Files.readString(var1).trim()
            );
            if (var2.statusCode() == 200) {
               this.useToken(json(var2), var1);
               return;
            }

            if (var2.statusCode() >= 500) {
               throw new IOException("Twitch is having problems");
            }

            TwitchPoints.LOG.warn("Saved login no longer works: {}", var2.body());
            this.say(
               ((String)var2.body()).contains("client secret")
                  ? "Your Twitch app is Confidential, so logins cannot be saved. It must be Public."
                  : "Saved login was refused: " + clean((String)var2.body())
            );
         }

         this.login(var1);
      }

      private void login(Path var1) throws Exception {
         HttpResponse var2 = this.form("https://id.twitch.tv/oauth2/device", "client_id", this.clientId, "scopes", "channel:manage:redemptions");
         if (var2.statusCode() == 400) {
            Files.deleteIfExists(this.dir.resolve("client_id.txt"));
            this.clientId = null;
            this.say("Twitch did not accept that Client ID. Check it and type it again.");
         }

         if (var2.statusCode() != 200) {
            throw new IOException("Login failed: " + (String)var2.body());
         }

         JsonObject var3 = json(var2);
         Path var4 = this.dir.resolve("LOGIN.txt");
         String var5 = "Open this link while logged in as the streamer:\n"
            + var3.get("verification_uri").getAsString()
            + "\nCode: "
            + var3.get("user_code").getAsString()
            + "\n";
         Files.writeString(var4, var5, new OpenOption[0]);
         TwitchPoints.LOG.info(var5);
         long var6 = var3.get("interval").getAsLong();
         long var8 = System.currentTimeMillis() + var3.get("expires_in").getAsLong() * 1000L;
         this.loginLink = var3.get("verification_uri").getAsString();
         this.loginCode = var3.get("user_code").getAsString();
         long var10 = 0L;
         long var12 = 0L;

         while (System.currentTimeMillis() < var8) {
            if (System.currentTimeMillis() >= var10 && this.server.getPlayerCount() > 0) {
               this.showLogin();
               var10 = System.currentTimeMillis() + 30000L;
            }

            TimeUnit.SECONDS.sleep(1L);
            if (System.currentTimeMillis() >= var12) {
               var12 = System.currentTimeMillis() + var6 * 1000L;
               HttpResponse var14 = this.form(
                  "https://id.twitch.tv/oauth2/token",
                  "client_id",
                  this.clientId,
                  "scopes",
                  "channel:manage:redemptions",
                  "device_code",
                  var3.get("device_code").getAsString(),
                  "grant_type",
                  "urn:ietf:params:oauth:grant-type:device_code"
               );
               if (var14.statusCode() == 200) {
                  this.useToken(json(var14), var1);
                  this.loginLink = null;
                  Files.deleteIfExists(var4);
                  return;
               }

               if (!((String)var14.body()).contains("authorization_pending")) {
                  throw new IOException("Login failed: " + (String)var14.body());
               }
            }
         }

         throw new IOException("Login code expired");
      }

      private void useToken(JsonObject var1, Path var2) throws Exception {
         this.accessToken = var1.get("access_token").getAsString();
         Files.writeString(var2, var1.get("refresh_token").getAsString(), new OpenOption[0]);
         HttpResponse var3 = this.http.send(this.helix("https://api.twitch.tv/helix/users").GET().build(), BodyHandlers.ofString());
         if (var3.statusCode() != 200) {
            throw new IOException("User lookup failed: " + (String)var3.body());
         }

         JsonObject var4 = json(var3).getAsJsonArray("data").get(0).getAsJsonObject();
         this.userId = var4.get("id").getAsString();
         this.channel = clean(var4.get("login").getAsString());
      }

      private void open(String var1, final boolean var2) {
         final int var3 = var2 ? this.generation : this.generation + 1;
         this.lastMessage = System.currentTimeMillis();
         this.http.newWebSocketBuilder().buildAsync(URI.create(var1), new Listener() {
            private final StringBuilder buffer = new StringBuilder();

            public CompletionStage<?> onText(WebSocket var1, CharSequence var2x, boolean var3x) {
               this.buffer.append(var2x);
               if (var3x) {
                  String var4 = this.buffer.toString();
                  this.buffer.setLength(0);
                  Session.this.run(() -> Session.this.handle(var1, var3, var2, var4));
               }

               var1.request(1L);
               return null;
            }

            public CompletionStage<?> onClose(WebSocket var1, int var2x, String var3x) {
               Session.this.run(() -> Session.this.lost(var3, "closed " + var2x + " " + var3x));
               return null;
            }

            public void onError(WebSocket var1, Throwable var2x) {
               Session.this.run(() -> Session.this.lost(var3, var2x.toString()));
            }
         }).whenComplete((var3x, var4) -> {
            if (var4 != null && var2) {
               this.run(() -> this.lost(var3, var4.toString()));
            }
         });
      }

      private void run(Runnable var1) {
         if (!this.worker.isShutdown()) {
            this.worker.execute(var1);
         }
      }

      private void lost(int var1, String var2) {
         if (var1 == this.generation) {
            TwitchPoints.LOG.warn("Lost Twitch connection: {}", var2);
            this.drop();
            this.retryLater();
         }
      }

      private void handle(WebSocket var1, int var2, boolean var3, String var4) {
         try {
            JsonObject var5 = JsonParser.parseString(var4).getAsJsonObject();
            JsonObject var6 = var5.getAsJsonObject("metadata");
            String var7 = var6.get("message_type").getAsString();
            if (!var3 && var7.equals("session_welcome") && var2 == this.generation + 1) {
               this.drop();
            }

            if (var2 != this.generation) {
               return;
            }

            this.socket = var1;
            this.lastMessage = System.currentTimeMillis();
            JsonObject var8 = var5.getAsJsonObject("payload");
            switch (var7) {
               case "session_welcome":
                  JsonObject var11 = var8.getAsJsonObject("session");
                  this.timeoutMs = (var11.get("keepalive_timeout_seconds").getAsLong() + 10L) * 1000L;
                  if (var3) {
                     this.subscribe(var11.get("id").getAsString());
                     this.syncRewards();
                  }
                  break;
               case "session_reconnect":
                  this.open(var8.getAsJsonObject("session").get("reconnect_url").getAsString(), false);
                  break;
               case "notification":
                  if (!this.seen.add(var6.get("message_id").getAsString())) {
                     return;
                  }

                  if (this.seen.size() > 500) {
                     this.seen.remove(this.seen.iterator().next());
                  }

                  this.redeem(var8.getAsJsonObject("event"));
                  break;
               case "revocation":
                  this.say("Twitch revoked access. Restart the world to log in again.");
            }
         } catch (Exception var12) {
            TwitchPoints.LOG.error("Problem handling a Twitch message", var12);
         }
      }

      private void subscribe(String var1) throws Exception {
         JsonObject var2 = new JsonObject();
         var2.addProperty("broadcaster_user_id", this.userId);
         JsonObject var3 = new JsonObject();
         var3.addProperty("method", "websocket");
         var3.addProperty("session_id", var1);
         JsonObject var4 = new JsonObject();
         var4.addProperty("type", "channel.channel_points_custom_reward_redemption.add");
         var4.addProperty("version", "1");
         var4.add("condition", var2);
         var4.add("transport", var3);
         HttpResponse var5 = this.http
            .send(
               this.helix("https://api.twitch.tv/helix/eventsub/subscriptions")
                  .header("Content-Type", "application/json")
                  .POST(BodyPublishers.ofString(var4.toString()))
                  .build(),
               BodyHandlers.ofString()
            );
         if (var5.statusCode() == 202) {
            this.say("Connected to channel " + this.channel + ". Channel points are live!");
         } else {
            TwitchPoints.LOG.error("Subscribe failed: {}", var5.body());
            this.say("Twitch refused the subscription (are you Affiliate or Partner?). See the log.");
         }
      }

      private HttpResponse<String> api(String var1, String var2, JsonObject var3) throws Exception {
         BodyPublisher var4 = var3 == null ? BodyPublishers.noBody() : BodyPublishers.ofString(var3.toString());
         return this.http
            .send(
               this.helix("https://api.twitch.tv/helix/channel_points/custom_rewards" + var2)
                  .header("Content-Type", "application/json")
                  .method(var1, var4)
                  .build(),
               BodyHandlers.ofString()
            );
      }

      private JsonObject effects() throws IOException {
         return JsonParser.parseString(Files.readString(this.rewardsFile())).getAsJsonObject();
      }

      private void syncRewards() throws Exception {
         String var1 = "?broadcaster_id=" + this.userId;
         HttpResponse var2 = this.api("GET", var1 + "&only_manageable_rewards=true", null);
         if (var2.statusCode() != 200) {
            TwitchPoints.LOG.error("Could not list rewards: {}", var2.body());
            this.say("Twitch would not give access to channel points. Are you Affiliate or Partner?");
         } else {
            this.rewardIds.clear();

            for (JsonElement var4 : json(var2).getAsJsonArray("data")) {
               JsonObject var5 = var4.getAsJsonObject();
               this.rewardIds.put(var5.get("title").getAsString().toLowerCase(Locale.ROOT), var5.get("id").getAsString());
            }

            JsonObject var14 = this.effects();
            if (this.server.isDedicatedServer()) {
               var14.keySet().removeIf(var1x -> quits(var14.getAsJsonObject(var1x)));
            }

            HashSet var15 = new HashSet();

            for (String var6 : var14.keySet()) {
               var15.add(var6.toLowerCase(Locale.ROOT));
            }

            Iterator var17 = this.rewardIds.entrySet().iterator();

            while (var17.hasNext()) {
               Entry var19 = (Entry)var17.next();
               if (!var15.contains(var19.getKey())) {
                  HttpResponse var7 = this.api("DELETE", var1 + "&id=" + (String)var19.getValue(), null);
                  if (var7.statusCode() == 204) {
                     var17.remove();
                  } else {
                     TwitchPoints.LOG.warn("Could not remove old reward {}: {}", var19.getKey(), var7.body());
                  }
               }
            }

            int var18 = 0;

            for (String var21 : var14.keySet()) {
               JsonObject var8 = var14.getAsJsonObject(var21);
               int var9 = var8.get("cooldown").getAsInt();
               JsonObject var10 = new JsonObject();
               var10.addProperty("title", var21);
               var10.addProperty("is_enabled", true);
               var10.addProperty("cost", var8.get("cost").getAsInt());
               var10.addProperty("is_global_cooldown_enabled", var9 > 0);
               if (var9 > 0) {
                  var10.addProperty("global_cooldown_seconds", var9);
               }

               if (var8.has("input")) {
                  var10.addProperty("is_user_input_required", true);
                  var10.addProperty("prompt", "Type your message");
               }

               String var11 = var21.toLowerCase(Locale.ROOT);
               String var12 = (String)this.rewardIds.get(var11);
               HttpResponse var13;
               if (var12 == null) {
                  var13 = this.api("POST", var1, var10);
                  if (var13.statusCode() == 200) {
                     this.rewardIds.put(var11, json(var13).getAsJsonArray("data").get(0).getAsJsonObject().get("id").getAsString());
                  }
               } else {
                  var10.addProperty("is_paused", false);
                  var13 = this.api("PATCH", var1 + "&id=" + var12, var10);
               }

               if (var13.statusCode() != 200) {
                  var18++;
                  TwitchPoints.LOG.warn("Could not set up reward {}: {}", var21, var13.body());
               }
            }

            this.say(this.rewardIds.size() + " rewards ready." + (var18 > 0 ? " " + var18 + " could not be set up, see the log." : ""));
         }
      }

      private void disableRewards() {
         JsonObject var1 = new JsonObject();
         var1.addProperty("is_enabled", false);
         CompletableFuture[] var2 = (CompletableFuture[])this.rewardIds
            .values()
            .stream()
            .map(
               var2x -> this.http
                  .sendAsync(
                     this.helix("https://api.twitch.tv/helix/channel_points/custom_rewards?broadcaster_id=" + this.userId + "&id=" + var2x)
                        .header("Content-Type", "application/json")
                        .method("PATCH", BodyPublishers.ofString(var1.toString()))
                        .build(),
                     BodyHandlers.discarding()
                  )
            )
            .toArray(CompletableFuture[]::new);
         CompletableFuture.allOf(var2).join();
      }

      private static boolean quits(JsonObject var0) {
         for (JsonElement var2 : var0.getAsJsonArray("commands")) {
            if (var2.getAsString().equals("@quit")) {
               return true;
            }
         }

         return false;
      }

      private void setPaused(boolean var1) throws Exception {
         for (String var3 : this.rewardIds.values()) {
            JsonObject var4 = new JsonObject();
            var4.addProperty("is_paused", var1);
            this.api("PATCH", "?broadcaster_id=" + this.userId + "&id=" + var3, var4);
         }
      }

      private void redeem(JsonObject var1) throws Exception {
         JsonObject var2 = var1.getAsJsonObject("reward");
         String var3 = var2.get("title").getAsString();
         String var4 = clean(var1.get("user_name").getAsString());
         JsonElement var5 = var1.get("user_input");
         String var6 = var5 == null ? "" : clean(var5.getAsString());
         JsonObject var7 = this.effects();

         for (String var9 : var7.keySet()) {
            if (var9.equalsIgnoreCase(var3.trim())) {
               boolean var10 = this.server.getPlayerCount() > 0 && (!this.server.isDedicatedServer() || !quits(var7.getAsJsonObject(var9)));
               if (var10) {
                  TwitchPoints.LOG.info("{} redeemed {}", var4, var3);
                  this.command("title @a actionbar {\"text\":\"[Twitch] " + var4 + " redeemed " + clean(var3) + "\",\"color\":\"gold\"}");

                  for (JsonElement var12 : var7.getAsJsonObject(var9).getAsJsonArray("commands")) {
                     this.command(var12.getAsString().replace("{user}", var4).replace("{input}", var6));
                  }
               }

               JsonObject var13 = new JsonObject();
               var13.addProperty("status", var10 ? "FULFILLED" : "CANCELED");
               HttpResponse var14 = this.api(
                  "PATCH",
                  "/redemptions?broadcaster_id=" + this.userId + "&reward_id=" + var2.get("id").getAsString() + "&id=" + var1.get("id").getAsString(),
                  var13
               );
               if (var14.statusCode() != 200) {
                  TwitchPoints.LOG.warn("Could not update redemption: {}", var14.body());
               }

               return;
            }
         }
      }

      private Path rewardsFile() throws IOException {
         Path var1 = this.dir.resolve("reward-list-v2.json");
         if (!Files.exists(var1, new LinkOption[0])) {
            InputStream var2 = TwitchPoints.class.getResourceAsStream("/reward-list-v2.json");

            try {
               Files.createDirectories(this.dir, new FileAttribute[0]);
               Files.copy(var2, var1, new CopyOption[0]);
            } catch (Throwable var6) {
               if (var2 != null) {
                  try {
                     var2.close();
                  } catch (Throwable var5) {
                     var6.addSuppressed(var5);
                  }
               }

               throw var6;
            }

            if (var2 != null) {
               var2.close();
            }
         }

         return var1;
      }

      static String clean(String var0) {
         String var1 = var0.replaceAll("[^\\p{L}\\p{N} .,!?'_-]", "");
         return var1.length() > 100 ? var1.substring(0, 100) : var1;
      }

      private void say(String var1) {
         this.say(var1, 120);
      }

      private void say(String var1, int var2) {
         if (this.server.getPlayerCount() == 0 && var2 > 0 && !this.worker.isShutdown()) {
            this.worker.schedule(() -> this.say(var1, var2 - 1), 1L, TimeUnit.SECONDS);
         } else {
            this.command("tellraw @a {\"text\":\"[Twitch] " + var1 + "\",\"color\":\"light_purple\"}");
         }
      }

      private void command(String var1) {
         if (var1.equals("@quit")) {
            this.worker.schedule(TwitchPoints.GameCloser::close, 3L, TimeUnit.SECONDS);
         } else {
            this.server.execute(() -> this.server.getCommands().performPrefixedCommand(this.server.createCommandSourceStack().withSuppressedOutput(), var1));
         }
      }

      private Builder helix(String var1) {
         return HttpRequest.newBuilder(URI.create(var1))
            .timeout(Duration.ofSeconds(8L))
            .header("Authorization", "Bearer " + this.accessToken)
            .header("Client-Id", this.clientId);
      }

      private HttpResponse<String> form(String var1, String... var2) throws Exception {
         StringBuilder var3 = new StringBuilder();

         for (byte var4 = 0; var4 < var2.length; var4 += 2) {
            if (var4 > 0) {
               var3.append('&');
            }

            var3.append(var2[var4]).append('=').append(URLEncoder.encode(var2[var4 + 1], StandardCharsets.UTF_8));
         }

         return this.http
            .send(
               HttpRequest.newBuilder(URI.create(var1))
                  .timeout(Duration.ofSeconds(10L))
                  .header("Content-Type", "application/x-www-form-urlencoded")
                  .POST(BodyPublishers.ofString(var3.toString()))
                  .build(),
               BodyHandlers.ofString()
            );
      }

      private static JsonObject json(HttpResponse<String> var0) {
         return JsonParser.parseString((String)var0.body()).getAsJsonObject();
      }
   }
}
