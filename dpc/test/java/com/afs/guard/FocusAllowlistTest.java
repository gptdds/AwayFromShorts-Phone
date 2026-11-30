package com.afs.guard;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

public final class FocusAllowlistTest {
    private static int checks;

    private static void eq(Object expected, Object actual, String label) {
        checks++;
        if (!expected.equals(actual)) {
            throw new AssertionError(label + ": " + actual + " != " + expected);
        }
    }

    public static void main(String[] args) {
        List<String> normalized = FocusAllowlist.normalize(
                Arrays.asList("com.tencent.mm", "com.android.dialer", "",
                        "com.tencent.mm", null, "com.afs.guard"),
                "com.afs.guard");
        eq(Arrays.asList("com.android.dialer", "com.tencent.mm"), normalized,
                "dedupe, sort and drop self");

        String encoded = FocusAllowlist.encode(normalized);
        eq(normalized, FocusAllowlist.decode(encoded), "json round-trip");
        eq(new ArrayList<String>(), FocusAllowlist.decode(""), "empty is empty");
        eq(new ArrayList<String>(), FocusAllowlist.decode("not json"), "bad json is empty");
        eq(Arrays.asList("com.a", "com.b"),
                FocusAllowlist.decode("[\"com.b\",\"com.a\",\"com.a\"]"),
                "decode dedupe and sort");

        eq(Arrays.asList("com.afs.guard", "com.a", "com.b"),
                FocusAllowlist.lockPackages("com.afs.guard",
                        Arrays.asList("com.b", "com.a", "com.afs.guard")),
                "lock task whitelist starts with self");
        eq(Arrays.asList("com.afs.guard"),
                FocusAllowlist.lockPackages("com.afs.guard", new ArrayList<String>()),
                "empty allowlist still allows self");
        eq(Arrays.asList("com.a", "com.b"),
                FocusAllowlist.read(new LinkedHashSet<>(
                        Arrays.asList("com.b", "com.afs.guard", "com.a", "com.a")),
                        "com.afs.guard"),
                "read AI string-set value");
        eq(Arrays.asList("com.a", "com.b"),
                FocusAllowlist.read("[\"com.b\",\"com.a\",\"com.afs.guard\"]",
                        "com.afs.guard"),
                "read legacy JSON string value");

        System.out.println("Focus allowlist: " + checks + " checks passed");
    }
}
