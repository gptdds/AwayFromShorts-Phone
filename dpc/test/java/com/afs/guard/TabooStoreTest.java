package com.afs.guard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

public final class TabooStoreTest {
    private static int checks;

    private static void ok(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static void eq(Object expected, Object actual, String message) {
        ok(expected == null ? actual == null : expected.equals(actual),
                message + " expected=" + expected + " actual=" + actual);
    }

    public static void main(String[] args) throws Exception {
        JSONObject empty = new JSONObject();
        TabooStore.Config defaults = TabooStore.parse(empty);
        eq(0, defaults.items.size(), "empty items");
        eq(30, defaults.minutes, "default minutes");
        eq(true, defaults.freeze, "default freeze");
        eq(true, defaults.quota, "default quota");

        JSONObject normalized = new JSONObject()
                .put("items", new JSONArray()
                        .put(" 吃辣 ")
                        .put("吃甜")
                        .put("吃辣")
                        .put(""));
        TabooStore.Config parsed = TabooStore.parse(normalized);
        eq(2, parsed.items.size(), "trim and deduplicate");
        eq("吃辣", parsed.items.get(0), "preserve item order");
        eq("吃甜", parsed.items.get(1), "preserve second item");

        eq(30, TabooStore.clampMinutes(0), "zero minutes fall back");
        eq(30, TabooStore.clampMinutes(-1), "negative minutes fall back");
        eq(1440, TabooStore.clampMinutes(1441), "minutes are capped");
        eq(60, TabooStore.clampMinutes(60), "valid minutes preserved");

        JSONObject explicit = new JSONObject()
                .put("items", new JSONArray().put("酒"))
                .put("penalty_min", 90)
                .put("penalty_freeze", false)
                .put("penalty_quota", false);
        TabooStore.Config full = TabooStore.parse(explicit);
        eq(90, full.minutes, "explicit minutes");
        eq(false, full.freeze, "explicit freeze switch");
        eq(false, full.quota, "explicit quota switch");
        eq("酒", full.items.get(0), "explicit item");

        JSONObject roundtrip = full.toJson();
        eq(TabooStore.canonical(explicit), TabooStore.canonical(roundtrip),
                "roundtrip is canonical");
        eq(true, roundtrip.has("items"), "roundtrip items");
        eq(true, roundtrip.has("penalty_min"), "roundtrip minutes");
        eq(true, roundtrip.has("penalty_freeze"), "roundtrip freeze");
        eq(true, roundtrip.has("penalty_quota"), "roundtrip quota");

        List<String> fromText = TabooStore.items("[\" 背书 \",\"背书\",\"运动\"]");
        eq(2, fromText.size(), "string payload is parsed");
        eq("背书", fromText.get(0), "string payload first item");
        eq("运动", fromText.get(1), "string payload second item");
        fromText.add("临时");
        eq(3, fromText.size(), "parsed list stays mutable for management UI");

        JSONObject partial = new JSONObject().put("penalty_min", 45);
        TabooStore.Config partialConfig = TabooStore.parse(partial);
        eq(45, partialConfig.minutes, "partial minutes");
        eq(true, partialConfig.freeze, "partial freeze default");
        eq(true, partialConfig.quota, "partial quota default");
        eq(0, partialConfig.items.size(), "partial items default");

        JSONObject sameA = new JSONObject()
                .put("penalty_min", 30)
                .put("items", new JSONArray().put("A").put("B"))
                .put("penalty_freeze", true)
                .put("penalty_quota", true);
        JSONObject sameB = new JSONObject()
                .put("penalty_quota", true)
                .put("penalty_freeze", true)
                .put("items", new JSONArray().put("A").put("B"))
                .put("penalty_min", 30);
        eq(TabooStore.canonical(sameA), TabooStore.canonical(sameB),
                "canonical comparison ignores key order");

        System.out.println("Taboo store: " + checks + " checks passed");
    }
}
