package com.killclog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.Gson;
import org.junit.Test;

/** A site's odd field reads as absent, never an exception: the rules every provider parser now shares. */
public class JsonTest
{
	private static final JsonObject ROW = new Gson().fromJson(
		"{\"n\":7,\"s\":\"text\",\"nil\":null,\"obj\":{\"x\":1},\"arr\":[{\"a\":1},2,\"b\",{\"a\":2}],\"num\":\"3\"}",
		JsonObject.class);

	@Test
	public void missingNullAndWrongShapesReadAsAbsent()
	{
		assertEquals(7, Json.intField(ROW, "n"));
		assertEquals(0, Json.intField(ROW, "missing"));
		assertEquals(0, Json.intField(ROW, "nil"));
		assertEquals(0, Json.intField(ROW, "obj"));
		assertEquals(0, Json.intField(null, "n"));
		assertEquals("text", Json.stringField(ROW, "s"));
		assertEquals("7", Json.stringField(ROW, "n"));
		assertNull(Json.stringField(ROW, "obj"));
		assertNull(Json.stringField(ROW, "nil"));

		assertTrue(Json.present(ROW, "obj"));
		assertFalse(Json.present(ROW, "nil"));
		assertFalse(Json.present(ROW, "missing"));

		assertEquals(1, Json.intField(Json.object(ROW, "obj"), "x"));
		assertNull(Json.object(ROW, "arr"));
		assertNull(Json.array(ROW, "obj"));
		assertNull(Json.object(null, "obj"));
	}

	@Test
	public void anArraysObjectsSkipEverythingElse()
	{
		assertEquals(2, Json.objects(ROW.get("arr")).size());
		assertEquals(2, Json.intField(Json.objects(ROW.get("arr")).get(1), "a"));
		assertTrue(Json.objects(ROW.get("obj")).isEmpty());
		assertTrue(Json.objects(null).isEmpty());
		assertEquals(1, Json.entries(ROW.get("obj")).size());
		assertTrue(Json.entries(ROW.get("arr")).isEmpty());
	}

	@Test
	public void onlyJsonNumbersAreNumbers()
	{
		assertEquals(7, Json.number(ROW.get("n")), 0);
		assertEquals(-1, Json.number(ROW.get("num")), 0);
		assertEquals(-1, Json.number(ROW.get("nil")), 0);
		assertEquals(-1, Json.number(null), 0);
	}

	@Test
	public void aFlagIsTrueOnlyWhenItReadsTrue()
	{
		JsonObject reply = new Gson().fromJson(
			"{\"yes\":true,\"no\":false,\"word\":\"true\",\"one\":1,\"nil\":null,\"obj\":{},\"arr\":[true]}", JsonObject.class);
		assertTrue(Json.flag(reply, "yes"));
		assertTrue("a string that says true, as Gson reads it", Json.flag(reply, "word"));
		for (String field : new String[]{"no", "one", "nil", "obj", "arr", "missing"})
		{
			assertFalse(field, Json.flag(reply, field));
		}
		assertFalse(Json.flag(null, "yes"));
	}

	@Test
	public void aReplyThatDoesNotReadAsAnObjectIsNoAnswer()
	{
		Gson gson = new Gson();
		assertEquals(2, Json.intField(Json.root(gson, "{\"a\":2}"), "a"));
		for (String body : new String[]{null, "", "not json", "[1,2]", "5", "\"text\"", "{\"a\":"})
		{
			assertNull(String.valueOf(body), Json.root(gson, body));
		}
	}

	@Test
	public void aSyncRetryWaitsWhatTheServerAdvisesFromOneToThirtySecondsAndTwoWithoutANumber()
	{
		SyncService service = new SyncService(new okhttp3.OkHttpClient(), new Gson());
		String[][] cases = {
			{"{\"retry_after_seconds\":5}", "5"},
			{"{\"retry_after_seconds\":0}", "1"},
			{"{\"retry_after_seconds\":0.5}", "1"},
			{"{\"retry_after_seconds\":600}", "30"},
			{"{\"retry_after_seconds\":-3}", "2"},
			{"{\"retry_after_seconds\":\"5\"}", "2"},
			{"{}", "2"},
			{"not json", "2"},
			{null, "2"}};
		for (String[] c : cases)
		{
			assertEquals(String.valueOf(c[0]), Integer.parseInt(c[1]), (int) TestViews.call(service, "parseRetryAfterSeconds", c[0]));
		}
	}
}
