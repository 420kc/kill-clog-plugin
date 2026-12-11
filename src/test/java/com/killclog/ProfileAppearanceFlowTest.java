package com.killclog;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.Player;
import net.runelite.api.PlayerComposition;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.PlayerChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;

import static org.junit.Assert.*;

public class ProfileAppearanceFlowTest
{
	private static final String READY = "{\"published\":true,\"render_status\":\"ready\"}";

	@Test
	public void staleOriginalWaitsForFreshEquipmentBeforeRegistrationOrPublish() throws Exception
	{
		AtomicInteger calls = new AtomicInteger();
		try (Harness h = new Harness(chain ->
		{
			calls.incrementAndGet();
			return response(chain, 200, READY);
		}))
		{
			h.equipment[3] = 22325 + PlayerComposition.ITEM_OFFSET;
			h.worn[3] = new Item(4151, 1);
			ProfileAppearanceService.PublishResult result = h.publish().get(3, TimeUnit.SECONDS);
			assertEquals(ProfileAppearanceService.Outcome.APPEARANCE_PENDING, result.outcome);
			assertEquals("Change equipment, then retry", CharacterStatus.terminal(result.outcome).text);
			assertTrue(result.message.startsWith("Equip or unequip an item"));
			assertEquals(0, calls.get());
			h.equipment[3] = 4151 + PlayerComposition.ITEM_OFFSET;
			h.service.captureOriginalAppearance(h.player);
			assertEquals(ProfileAppearanceService.Outcome.PUBLISHED, h.publish().get(3, TimeUnit.SECONDS).outcome);
			assertEquals(1, calls.get());
		}
	}

	@Test
	public void publishesOriginalRecipeBeforeCosmeticEventHandlers() throws Exception
	{
		try (Harness h = new Harness(chain ->
		{
			okio.Buffer body = new okio.Buffer();
			chain.request().body().writeTo(body);
			JsonObject json = new Gson().fromJson(body.readUtf8(), JsonObject.class);
			assertEquals(4151 + PlayerComposition.ITEM_OFFSET, json.getAsJsonArray("equipment").get(3).getAsInt());
			assertEquals(300, json.getAsJsonArray("equipment").get(6).getAsInt());
			assertEquals(2, json.getAsJsonArray("colors").get(0).getAsInt());
			assertEquals(808, json.get("idle_pose_animation").getAsInt());
			return response(chain, 200, READY);
		}))
		{
			h.equipment[3] = 4151 + PlayerComposition.ITEM_OFFSET;
			h.equipment[6] = 300;
			h.colors[0] = 2;
			h.worn[3] = new Item(4151, 1);
			KillClogPlugin plugin = new KillClogPlugin();
			java.lang.reflect.Field field = KillClogPlugin.class.getDeclaredField("profileAppearanceService");
			field.setAccessible(true);
			field.set(plugin, h.service);
			EventBus bus = new EventBus();
			bus.register(new CosmeticSubscriber(h));
			bus.register(plugin);
			// Initial appearance arrives during loading, before normal logged-in UI.
			h.loading = true;
			bus.post(new PlayerChanged(h.player));
			h.loading = false;
			assertEquals(22325 + PlayerComposition.ITEM_OFFSET, h.equipment[3]);
			assertEquals(ProfileAppearanceService.Outcome.PUBLISHED, h.publish().get(3, TimeUnit.SECONDS).outcome);
		}
	}

	private static final class CosmeticSubscriber
	{
		private final Harness harness;
		private CosmeticSubscriber(Harness harness)
		{
			this.harness = harness;
		}
		@Subscribe(priority = 1)
		public void onPlayerChanged(PlayerChanged event)
		{
			harness.equipment[3] = 22325 + PlayerComposition.ITEM_OFFSET;
			harness.equipment[6] = 0;
			harness.colors[0] = 6;
			harness.idle.set(5318);
		}
	}

	@Test
	public void missingOrForeignOriginalNeverFallsBackToVisibleComposition() throws Exception
	{
		try (Harness h = new Harness(chain ->
		{
			throw new AssertionError("Unexpected HTTP request");
		}))
		{
			h.service.clearOriginalAppearance();
			assertEquals(ProfileAppearanceService.Outcome.APPEARANCE_PENDING, h.publish().get().outcome);
			h.account.set(2);
			h.service.captureOriginalAppearance(h.player);
			h.account.set(1);
			assertEquals(ProfileAppearanceService.Outcome.APPEARANCE_PENDING, h.publish().get().outcome);
			h.service.captureOriginalAppearance(h.player);
			h.player = proxy(Player.class, name -> "getName".equals(name) ? "Test player" : null);
			assertEquals(ProfileAppearanceService.Outcome.APPEARANCE_PENDING, h.publish().get().outcome);
		}
	}

	@Test
	public void invalidFreshAppearanceClearsPreviousSnapshot() throws Exception
	{
		try (Harness h = new Harness(chain ->
		{
			throw new AssertionError("Unexpected HTTP request");
		}))
		{
			h.transform.set(123);
			h.service.captureOriginalAppearance(h.player);
			h.transform.set(-1);
			assertEquals(ProfileAppearanceService.Outcome.APPEARANCE_PENDING, h.publish().get().outcome);
		}
	}

	@Test
	public void hopAndConnectionLossRequireNewOriginalAppearance() throws Exception
	{
		try (Harness h = new Harness(chain ->
		{
			throw new AssertionError("Unexpected HTTP request");
		}))
		{
			KillClogPlugin plugin = new KillClogPlugin();
			java.lang.reflect.Field field = KillClogPlugin.class.getDeclaredField("profileAppearanceService");
			field.setAccessible(true);
			field.set(plugin, h.service);
			java.util.concurrent.atomic.AtomicReference<GameState> game = new java.util.concurrent.atomic.AtomicReference<>();
			java.lang.reflect.Field clientField = KillClogPlugin.class.getDeclaredField("client");
			clientField.setAccessible(true);
			clientField.set(plugin, proxy(Client.class, name -> "getGameState".equals(name) ? game.get() : null));
			for (GameState state : new GameState[]{GameState.HOPPING, GameState.CONNECTION_LOST})
			{
				game.set(state);
				h.service.captureOriginalAppearance(h.player);
				GameStateChanged event = new GameStateChanged();
				event.setGameState(state);
				plugin.onGameStateChanged(event);
				assertEquals(ProfileAppearanceService.Outcome.APPEARANCE_PENDING, h.publish().get().outcome);
			}
		}
	}

	@Test
	public void missingEquipmentContainerMakesNoRequest() throws Exception
	{
		try (Harness h = new Harness(chain ->
		{
			throw new AssertionError("Unexpected HTTP request");
		}))
		{
			h.equipmentReady = false;
			ProfileAppearanceService.PublishResult result = h.publish().get(3, TimeUnit.SECONDS);
			assertEquals(ProfileAppearanceService.Outcome.FAILED, result.outcome);
			assertTrue(result.message.startsWith("Your equipment is not ready."));
		}
	}

	@Test
	public void aPublishProvesItsAccountByItsHashAlone() throws Exception
	{
		AtomicInteger calls = new AtomicInteger();
		try (Harness h = new Harness(chain ->
		{
			calls.incrementAndGet();
			assertTrue(chain.request().url().encodedPath().endsWith("/appearance/publish/main"));
			assertEquals("1", chain.request().header("X-Account-Hash"));
			assertNull(chain.request().header("Authorization"));
			return response(chain, 200, READY);
		}))
		{
			assertEquals(ProfileAppearanceService.Outcome.PUBLISHED, h.publish().get(5, TimeUnit.SECONDS).outcome);
			assertEquals(1, calls.get());
		}
	}

	@Test
	public void shiftClickDeletesTheCharacterWithItsAccountHash() throws Exception
	{
		AtomicInteger calls = new AtomicInteger();
		try (Harness h = new Harness(chain ->
		{
			calls.incrementAndGet();
			assertTrue(chain.request().url().encodedPath().endsWith("/appearance/delete"));
			assertEquals("1", chain.request().header("X-Account-Hash"));
			assertNull(chain.request().header("Authorization"));
			return response(chain, 200, "{\"deleted\":true}");
		}))
		{
			ProfileAppearanceService.PublishResult result = h.delete().get(5, TimeUnit.SECONDS);
			assertEquals(ProfileAppearanceService.Outcome.DELETED, result.outcome);
			assertEquals("character deleted", CharacterStatus.terminal(result.outcome).text);
			assertEquals(1, calls.get());
		}
	}

	@Test
	public void anAccountWithNoProfileHasNoCharacterToDelete() throws Exception
	{
		try (Harness h = new Harness(chain -> response(chain, 409, "{\"error\":\"no_bound_account\"}")))
		{
			ProfileAppearanceService.PublishResult result = h.delete().get(5, TimeUnit.SECONDS);
			assertEquals(ProfileAppearanceService.Outcome.NO_CHARACTER, result.outcome);
			assertEquals("no character to delete", CharacterStatus.terminal(result.outcome).text);
		}
	}

	@Test
	public void aDeleteAfterLogoutSendsNothing() throws Exception
	{
		try (Harness h = new Harness(chain ->
		{
			throw new AssertionError("Unexpected HTTP request");
		}))
		{
			h.authorized.set(false);
			assertEquals(ProfileAppearanceService.Outcome.CANCELLED, h.delete().get(5, TimeUnit.SECONDS).outcome);
		}
	}

	@Test
	public void theGamesOwnSpellingOfYourNameStillPublishes() throws Exception
	{
		try (Harness h = new Harness(chain -> response(chain, 200, READY)))
		{
			h.localName = "Test\u00A0player";
			assertEquals(ProfileAppearanceService.Outcome.PUBLISHED, h.publish().get(5, TimeUnit.SECONDS).outcome);
		}
	}

	@Test
	public void logoutBeforeDispatchMakesNoRequest() throws Exception
	{
		try (Harness h = new Harness(chain ->
		{
			throw new AssertionError("Unexpected HTTP request");
		}))
		{
			h.loggedIn.set(false);
			assertEquals(ProfileAppearanceService.Outcome.CANCELLED, h.publish().get(3, TimeUnit.SECONDS).outcome);
		}
	}

	@Test
	public void acceptedRenderIsNeutralAndRepeatClicksDoNotRepublish() throws Exception
	{
		AtomicInteger calls = new AtomicInteger();
		try (Harness h = new Harness(chain ->
		{
			calls.incrementAndGet();
			return response(chain, 202, "{\"accepted\":true,\"published\":false,\"render_status\":\"pending_renderer\"}");
		}))
		{
			assertEquals(ProfileAppearanceService.Outcome.RENDERING, h.publish().get(3, TimeUnit.SECONDS).outcome);
			assertEquals(ProfileAppearanceService.Outcome.RENDERING, h.publish().get(3, TimeUnit.SECONDS).outcome);
			assertEquals(1, calls.get());
		}
	}

	@Test
	public void serverRetryAfterPreventsRepeatRequests() throws Exception
	{
		AtomicInteger calls = new AtomicInteger();
		try (Harness h = new Harness(chain ->
		{
			calls.incrementAndGet();
			return response(chain, 429, "{\"error\":\"rate_limited\",\"request_id\":\"0123456789abcdef\"}")
				.newBuilder().header("Retry-After", "120").build();
		}))
		{
			ProfileAppearanceService.PublishResult result = h.publish().get(3, TimeUnit.SECONDS);
			assertEquals(ProfileAppearanceService.Outcome.FAILED, result.outcome);
			assertTrue(result.message.contains("Retry after"));
			assertTrue(result.message.contains("0123456789abcdef"));
			h.publish().get(3, TimeUnit.SECONDS);
			assertEquals(1, calls.get());
		}
	}

	@Test
	public void aBusyAnswerWithoutRetryAfterHoldsTwoSecondsAndAFailedDeleteNeverHoldsAPublish() throws Exception
	{
		AtomicInteger calls = new AtomicInteger();
		try (Harness h = new Harness(chain ->
		{
			calls.incrementAndGet();
			return chain.request().url().encodedPath().endsWith("/delete")
				? response(chain, 503, "{\"error\":\"player_busy\"}")
				: response(chain, 429, "{\"error\":\"rate_limited\"}");
		}))
		{
			assertEquals(ProfileAppearanceService.Outcome.FAILED, h.delete().get(3, TimeUnit.SECONDS).outcome);
			ProfileAppearanceService.PublishResult busy = h.publish().get(3, TimeUnit.SECONDS);
			assertEquals(ProfileAppearanceService.Outcome.FAILED, busy.outcome);
			assertFalse("two seconds is too soon to name a time", busy.message.contains("Retry after"));
			assertEquals("the delete held nothing", 2, calls.get());
			h.publish().get(3, TimeUnit.SECONDS);
			assertEquals("the publish's own failure holds", 2, calls.get());
			Thread.sleep(2100);
			h.publish().get(3, TimeUnit.SECONDS);
			assertEquals("for two seconds, not a minute", 3, calls.get());
		}
	}

	@Test
	public void aWaitUnderAMinuteNamesNoTimeAndALongerOneNamesTheMinuteItHasPassed() throws Exception
	{
		java.util.concurrent.atomic.AtomicReference<String> wait = new java.util.concurrent.atomic.AtomicReference<>("59");
		try (Harness h = new Harness(chain -> response(chain, 429, "{\"error\":\"rate_limited\"}").newBuilder()
			.header("Retry-After", wait.get()).build()))
		{
			assertFalse(h.publish().get(3, TimeUnit.SECONDS).message.contains("Retry after"));
			// Another account's publish is never held by this one's.
			h.account.set(2);
			h.service.captureOriginalAppearance(h.player);
			wait.set("60");
			java.time.Instant before = java.time.Instant.now();
			String message = h.service.publishCurrent(new Session(2, "Test player", 2), () -> true).get(3, TimeUnit.SECONDS).message;
			java.time.Instant after = java.time.Instant.now();
			assertTrue(message, message.contains("Retry after " + named(before, 60)) || message.contains("Retry after " + named(after, 60)));
		}
	}

	/** The minute a wait of {@code seconds} from {@code start} has passed by, as a failed publish names it. */
	private static String named(java.time.Instant start, int seconds)
	{
		return java.time.format.DateTimeFormatter.ofPattern("MMM d, HH:mm z", java.util.Locale.ENGLISH)
			.withZone(java.time.ZoneId.systemDefault())
			.format(start.plusSeconds(seconds + 60).truncatedTo(java.time.temporal.ChronoUnit.MINUTES));
	}

	@Test
	public void aLostRemovalNeverHoldsAPublish() throws Exception
	{
		AtomicInteger publishes = new AtomicInteger();
		try (Harness h = new Harness(chain ->
		{
			if (chain.request().url().encodedPath().endsWith("/delete"))
			{
				throw new java.io.IOException("test connection loss");
			}
			publishes.incrementAndGet();
			return response(chain, 200, READY);
		}))
		{
			assertEquals(ProfileAppearanceService.Outcome.FAILED, h.delete().get(3, TimeUnit.SECONDS).outcome);
			assertEquals(ProfileAppearanceService.Outcome.PUBLISHED, h.publish().get(3, TimeUnit.SECONDS).outcome);
			assertEquals(1, publishes.get());
		}
	}

	@Test
	public void aRemovalThatLandsEndsAPublishsHold() throws Exception
	{
		AtomicInteger publishes = new AtomicInteger();
		try (Harness h = new Harness(chain ->
		{
			if (chain.request().url().encodedPath().endsWith("/delete"))
			{
				return response(chain, 200, "{\"deleted\":true}");
			}
			publishes.incrementAndGet();
			return response(chain, 503, "{\"error\":\"appearance_render_failed\"}").newBuilder()
				.header("Retry-After", "60").build();
		}))
		{
			assertEquals(ProfileAppearanceService.Outcome.FAILED, h.publish().get(3, TimeUnit.SECONDS).outcome);
			h.publish().get(3, TimeUnit.SECONDS);
			assertEquals("held a minute", 1, publishes.get());
			h.account.set(2);
			assertEquals(ProfileAppearanceService.Outcome.DELETED,
				h.service.deleteCurrent(new Session(2, "Test player", 2), () -> true).get(3, TimeUnit.SECONDS).outcome);
			h.account.set(1);
			h.publish().get(3, TimeUnit.SECONDS);
			assertEquals("another account's removal leaves the hold", 1, publishes.get());
			assertEquals(ProfileAppearanceService.Outcome.DELETED, h.delete().get(3, TimeUnit.SECONDS).outcome);
			h.publish().get(3, TimeUnit.SECONDS);
			assertEquals("the next publish is sent", 2, publishes.get());
		}
	}

	@Test
	public void lostPublishResponseIsUnknownAndDoesNotAutomaticallyRetry() throws Exception
	{
		AtomicInteger calls = new AtomicInteger();
		try (Harness h = new Harness(chain ->
		{
			calls.incrementAndGet();
			throw new java.io.IOException("test connection loss");
		}))
		{
			assertEquals(ProfileAppearanceService.Outcome.UNKNOWN, h.publish().get(3, TimeUnit.SECONDS).outcome);
			h.publish().get(3, TimeUnit.SECONDS);
			assertEquals(1, calls.get());
		}
	}

	@Test
	public void unsupportedTransformFailsLocally() throws Exception
	{
		try (Harness h = new Harness(chain ->
		{
			throw new AssertionError("Unexpected HTTP request");
		}))
		{
			h.transform.set(123);
			ProfileAppearanceService.PublishResult result = h.publish().get(3, TimeUnit.SECONDS);
			assertEquals(ProfileAppearanceService.Outcome.FAILED, result.outcome);
			assertTrue(result.message.contains("normal player form"));
		}
	}

	@Test
	public void malformedResponseCannotReportSuccessOrLeakBody() throws Exception
	{
		try (Harness h = new Harness(chain -> response(chain, 200, "<html>private upstream detail</html>")))
		{
			ProfileAppearanceService.PublishResult result = h.publish().get(3, TimeUnit.SECONDS);
			assertEquals(ProfileAppearanceService.Outcome.FAILED, result.outcome);
			assertFalse(result.message.contains("private upstream detail"));
		}
	}

	@Test
	public void rendererFailureUsesSpecificReasonAndBacksOff() throws Exception
	{
		AtomicInteger calls = new AtomicInteger();
		try (Harness h = new Harness(chain ->
		{
			calls.incrementAndGet();
			return response(chain, 503, "{\"accepted\":true,\"error\":\"appearance_render_failed\"}");
		}))
		{
			ProfileAppearanceService.PublishResult result = h.publish().get(3, TimeUnit.SECONDS);
			assertEquals(ProfileAppearanceService.Outcome.FAILED, result.outcome);
			assertTrue(result.message.contains("render"));
			h.publish().get(3, TimeUnit.SECONDS);
			assertEquals(1, calls.get());
		}
	}

	@Test
	public void retryAfterAcceptsSecondsAndHttpDateButRejectsMalformed()
	{
		assertEquals(120, HttpUtil.retryAfterSeconds("120"));
		String date = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
			java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).plusSeconds(120));
		int delay = HttpUtil.retryAfterSeconds(date);
		assertTrue(delay >= 119 && delay <= 120);
		assertEquals(0, HttpUtil.retryAfterSeconds("<html>"));
		assertEquals(0, HttpUtil.retryAfterSeconds(null));
	}

	private static void await(CountDownLatch latch) throws java.io.IOException
	{
		try
		{
			if (!latch.await(3, TimeUnit.SECONDS)) throw new java.io.IOException("Test timed out");
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt(); throw new java.io.IOException(e);
		}
	}

	private static Response response(Interceptor.Chain chain, int status, String json)
	{
		return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
			.code(status).message("test").body(ResponseBody.create(MediaType.parse("application/json"), json)).build();
	}

	private static final class Harness implements AutoCloseable
	{
		private final int[] equipment = new int[12];
		private final int[] colors = new int[5];
		private final AtomicInteger idle = new AtomicInteger(808);
		private Player player;
		private volatile String localName = "Test player";
		private final Item[] worn = new Item[14];
		private boolean equipmentReady = true;
		private boolean loading;
		private final AtomicBoolean authorized = new AtomicBoolean(true);
		private final AtomicBoolean loggedIn = new AtomicBoolean(true);
		private final AtomicLong account = new AtomicLong(1);
		private final AtomicInteger transform = new AtomicInteger(-1);
		private final OkHttpClient http;
		private final ProfileAppearanceService service;

		private Harness(Interceptor interceptor)
		{
			PlayerComposition composition = proxy(PlayerComposition.class, (name) ->
			{
				switch (name)
				{
					case "getTransformedNpcId": return transform.get();
					case "getGender": return 0;
					case "getEquipmentIds": return equipment;
					case "getColors": return colors;
					default: return null;
				}
			});
			player = proxy(Player.class, name ->
				"getName".equals(name) ? localName : "getPlayerComposition".equals(name) ? composition
					: "getIdlePoseAnimation".equals(name) ? idle.get() : null);
			Client client = proxy(Client.class, name ->
			{
				switch (name)
				{
					case "getItemContainer": return equipmentReady
						? proxy(ItemContainer.class, method -> "getItems".equals(method) ? worn : null) : null;
					case "getLocalPlayer": return player;
					case "getAccountHash": return account.get();
					case "getRevision": return 237;
					case "getGameState": return loading ? GameState.LOADING
						: loggedIn.get() ? GameState.LOGGED_IN : GameState.LOGIN_SCREEN;
					default: return null;
				}
			});
			ClientThread clientThread = new ClientThread()
			{
				@Override
				public void invokeLater(Runnable action)
				{
					action.run();
				}
			};
			http = new OkHttpClient.Builder().addInterceptor(interceptor).build();
			service = new ProfileAppearanceService(client, clientThread, http, new Gson());
			service.captureOriginalAppearance(player);
		}

		// The login the requests are for, and whether it is still the one logged in and still wanted, as the session
		// tracker and the publication flow would say: a logout or another account ends it.
		private final Session login = new Session(1, "Test player", 1);

		private boolean current()
		{
			return authorized.get() && loggedIn.get() && account.get() == 1;
		}

		private CompletableFuture<ProfileAppearanceService.PublishResult> publish()
		{
			return service.publishCurrent(login, this::current);
		}

		private CompletableFuture<ProfileAppearanceService.PublishResult> delete()
		{
			return service.deleteCurrent(login, this::current);
		}

		@Override public void close()
		{
			http.dispatcher().executorService().shutdownNow();
			http.connectionPool().evictAll();
		}
	}

	private static <T> T proxy(Class<T> type, java.util.function.Function<String, Object> value)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
			(instance, method, args) -> value.apply(method.getName())));
	}
}
