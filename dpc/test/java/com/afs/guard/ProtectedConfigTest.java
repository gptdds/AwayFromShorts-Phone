package com.afs.guard;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The audit fingerprint must cover every protected setting and ignore runtime
 * ledgers, otherwise either cheating goes uncounted or ordinary use looks like
 * an AI adjustment.
 */
final class ProtectedConfigTest {
    private static int checks;

    private static void ok(boolean condition, String what) {
        checks++;
        if (!condition) throw new AssertionError(what);
    }

    private static void eq(Object want, Object got, String what) {
        checks++;
        if (want == null ? got != null : !want.equals(got)) {
            throw new AssertionError(what + ": want " + want + " got " + got);
        }
    }

    public static void main(String[] args) {
        ok(ProtectedConfig.allows("afs_guard", "rules"), "rules are protected");
        ok(ProtectedConfig.allows("afs_guard", "freeze_slots"), "freeze slots are protected");
        ok(ProtectedConfig.allows("afs_guard", "freeze_weekday_disabled_mask"),
                "weekday pause is protected");
        ok(!ProtectedConfig.allows("afs_guard", "applied"), "applied set is runtime");
        ok(!ProtectedConfig.allows("afs_guard", "align_group_v1534"),
                "migration markers are not config");

        ok(ProtectedConfig.allows("afs_daily_quota", "config"), "quota config is protected");
        ok(!ProtectedConfig.allows("afs_daily_quota", "usage"), "quota usage is a ledger");

        ok(ProtectedConfig.allows("afs_time_window", "cleared"), "clear flag is protected");
        ok(!ProtectedConfig.allows("afs_time_window", "default_22_23"),
                "time-window migration flag is runtime");
        ok(ProtectedConfig.allows("afs_net_window", "follow_freeze_window"),
                "net window binding is protected");

        ok(ProtectedConfig.allows("afs_master_switch", "enabled"), "master switch is protected");
        ok(!ProtectedConfig.allows("afs_master_switch", "default_off_applied"),
                "master switch migration flag is runtime");
        ok(ProtectedConfig.allows("afs_temporary_pardon", "end_at"), "pardon is protected");
        ok(ProtectedConfig.allows("afs_temporary_pardon", "packages"),
                "pardon package set is protected");

        ok(ProtectedConfig.allows("afs_taboo", "penalty_min"), "taboo penalty is protected");
        ok(!ProtectedConfig.allows("afs_taboo", "log"), "taboo claim log is runtime");

        ok(ProtectedConfig.allows("afs_learning_link", "bind_target_gate"),
                "learning bindings are protected");
        ok(ProtectedConfig.allows("afs_learning_link", "memory:deck"),
                "per-deck learning switch is protected");
        ok(!ProtectedConfig.allows("afs_learning_link", "extension_origin"),
                "learning origin is runtime");

        ok(ProtectedConfig.allows("afs_netblock", "pkgs"), "network list is protected");
        ok(!ProtectedConfig.allows("afs_netblock", "beat"), "network heartbeat is runtime");
        ok(ProtectedConfig.allows("afs_screen_on_limit", "minutes"),
                "screen-on limit is protected");
        ok(!ProtectedConfig.allows("afs_screen_on_limit", "used_ms"),
                "screen-on usage is runtime");
        ok(ProtectedConfig.allows("afs_day_boundary", "reset_hour"),
                "day boundary is protected");
        ok(ProtectedConfig.allows("afs_checkin_day", "hour"),
                "check-in and statistics boundary is protected");
        ok(ProtectedConfig.allows("afs_alert", "freeze_warn_on"),
                "freeze warning is protected");

        ok(ProtectedConfig.allows("afs_page", "rules"), "page rules are protected");
        ok(!ProtectedConfig.allows("afs_page", "hits"), "page hits are runtime");
        ok(ProtectedConfig.allows("afs_keyword", "words"), "keywords are protected");
        ok(ProtectedConfig.allows("afs_keygate", "minutes"), "key gate is protected");
        ok(ProtectedConfig.allows("afs_unlock", "secret"), "unlock secret is protected");
        ok(!ProtectedConfig.allows("afs_unlock", "pass_until"), "unlock pass is runtime");
        ok(ProtectedConfig.allows("afs_lock", "period"), "lock timing is protected");
        ok(!ProtectedConfig.allows("afs_lock", "screen_accum"), "lock accumulation is runtime");
        ok(ProtectedConfig.allows("afs_focus", FocusAllowlist.KEY),
                "focus important-app allowlist is protected");
        ok(!ProtectedConfig.allows("afs_focus", "endAt"), "focus timer state is runtime");
        ok(ProtectedConfig.allows("afs_lan_quota", "host"), "LAN quota config is protected");
        ok(!ProtectedConfig.allows("afs_lan_quota", "poolStates"), "LAN pool state is runtime");

        Map<String, Object> linked = new LinkedHashMap<>();
        linked.put("pkgs", "com.b\ncom.a");
        linked.put("beat", 123L);
        linked.put("on", true);
        Map<String, Object> ordered = new TreeMap<>();
        ordered.put("on", true);
        ordered.put("pkgs", "com.b\ncom.a");
        eq(ProtectedConfig.encodePrefs("afs_netblock", linked),
                ProtectedConfig.encodePrefs("afs_netblock", ordered),
                "snapshot is order independent and drops runtime keys");
        ok(!ProtectedConfig.encodePrefs("afs_netblock", linked).contains("beat"),
                "runtime key never enters the fingerprint");

        Set<String> setOne = new LinkedHashSet<>(Arrays.asList("b", "a"));
        Set<String> setTwo = new HashSet<>(Arrays.asList("a", "b"));
        eq(ProtectedConfig.encodeValue(setOne), ProtectedConfig.encodeValue(setTwo),
                "string sets are sorted");

        eq(ProtectedConfig.encodeValue("a\nb"), ProtectedConfig.encodeValue("a\nb"),
                "multiline strings are stable");
        ok(!ProtectedConfig.encodeValue("a").equals(ProtectedConfig.encodeValue("a ")),
                "length prefix keeps values distinct");

        System.out.println("Protected config: " + checks + " checks passed");
    }
}
