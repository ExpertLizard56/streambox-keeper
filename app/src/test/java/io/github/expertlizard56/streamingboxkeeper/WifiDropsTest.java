package io.github.expertlizard56.streamingboxkeeper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Back on Wi-Fi after a drop: which step comes next, and how drops are kept and worded. */
public class WifiDropsTest {

    private static final long MIN = WifiDrops.MINUTE_MS;
    private static final long HOUR = WifiDrops.HOUR_MS;
    private static final long NOW = 1_000L * 24 * HOUR;  // a day and more after the epoch

    private static WifiDrops.Step next(long offlineMin, long wifiAtMin, boolean restarted, long lastRestart, String net) {
        return WifiDrops.next(offlineMin * MIN, wifiAtMin * MIN, restarted, lastRestart, net, NOW, true);
    }

    @Test
    public void theFirstRoundsOnlyScan() {
        assertEquals(WifiDrops.Step.SCAN, next(0, 0, false, 0, "wlan"));
        assertEquals(WifiDrops.Step.SCAN, next(5, 0, false, 0, "wlan"));
    }

    @Test
    public void tenMinutesTurnsWifiOffAndOn() {
        assertEquals(WifiDrops.Step.WIFI_OFF_ON, next(10, 0, false, 0, "wlan"));
        assertEquals(WifiDrops.Step.WIFI_OFF_ON, next(9, 0, false, 0, "wlan"));  // an alarm a little early
    }

    @Test
    public void wifiOffAndOnAgainOnlyEvery30Minutes() {
        assertEquals(WifiDrops.Step.SCAN, next(20, 10, true, NOW - 10 * MIN, "wlan"));
        assertEquals(WifiDrops.Step.WIFI_OFF_ON, next(45, 15, true, NOW - 15 * MIN, "wlan"));
    }

    @Test
    public void thirtyMinutesRestarts() {
        assertEquals(WifiDrops.Step.RESTART, next(30, 10, false, 0, "wlan"));
        assertEquals(WifiDrops.Step.RESTART, next(30, 10, false, NOW - 7 * HOUR, "wlan"));
    }

    @Test
    public void onlyOneRestartPerOutage() {
        assertEquals(WifiDrops.Step.SCAN, next(40, 20, true, NOW - 10 * HOUR, "wlan"));
        assertEquals(WifiDrops.Step.WIFI_OFF_ON, next(60, 30, true, NOW - 10 * HOUR, "wlan"));
    }

    @Test
    public void noRestartWithin6Hours() {
        assertEquals(WifiDrops.Step.SCAN, next(30, 10, false, NOW - 5 * HOUR, "wlan"));
        assertEquals(WifiDrops.Step.WIFI_OFF_ON, next(30, 0, false, NOW - 5 * HOUR, "wlan"));
    }

    @Test
    public void aClockThatWentBackCountsAsARecentRestart() {
        assertEquals(WifiDrops.Step.WIFI_OFF_ON, next(30, 0, false, NOW + HOUR, "wlan"));
    }

    @Test
    public void notWhileTheTvIsOn() {
        assertEquals(WifiDrops.Step.WIFI_OFF_ON,
                WifiDrops.next(30 * MIN, 0, false, 0, "wlan", NOW, false));
        assertEquals(WifiDrops.Step.SCAN,
                WifiDrops.next(30 * MIN, 25 * MIN, false, 0, "wlan", NOW, false));
    }

    @Test
    public void ethernetOrUnknownOnlyScans() {
        assertEquals(WifiDrops.Step.SCAN, next(60, 0, false, 0, "eth"));
        assertEquals(WifiDrops.Step.SCAN, next(60, 0, false, 0, null));
    }

    /** Saved and read back at each step, as Check does: opened in boot 5, two hours after it booted. */
    private static WifiDrops.Outage opened() {
        return WifiDrops.Outage.open(5, 2 * HOUR, 0);
    }

    @Test
    public void lengthInTheSameBoot() {
        assertEquals(0, opened().soFar);
        WifiDrops.Outage round = opened().seen(5, 2 * HOUR + 5 * MIN);
        assertEquals(5 * MIN, round.soFar);
        assertEquals(12 * MIN, round.seen(5, 2 * HOUR + 12 * MIN).soFar);
    }

    @Test
    public void lengthAcrossARestart() {
        WifiDrops.Outage before = opened().seen(5, 2 * HOUR + 30 * MIN);
        WifiDrops.Outage after = before.seen(6, MIN);
        assertEquals(31 * MIN, after.soFar);
        assertEquals(36 * MIN, after.seen(6, 6 * MIN).soFar);
        assertEquals(38 * MIN, after.seen(6, 6 * MIN).seen(7, 2 * MIN).soFar);  // and a second one
        assertEquals(31 * MIN, before.seen(5, MIN).soFar);  // a boot count that didn't change
        // Longer since boot than where it counted from, but another boot.
        assertEquals(30 * MIN + 3 * HOUR, before.seen(6, 3 * HOUR).soFar);
    }

    @Test
    public void aClockJumpChangesNeitherTheLengthNorTheStep() {
        long[] clocks = {NOW, NOW + 3 * 24 * HOUR, NOW - 3 * 24 * HOUR};
        for (long clock : clocks) {
            WifiDrops.Outage o = opened().seen(5, 2 * HOUR + 5 * MIN);
            assertEquals(WifiDrops.Step.SCAN, WifiDrops.next(o.soFar, 0, false, 0, "wlan", clock, true));
            o = o.seen(5, 2 * HOUR + 12 * MIN);
            assertEquals(WifiDrops.Step.WIFI_OFF_ON, WifiDrops.next(o.soFar, 0, false, 0, "wlan", clock, true));
            assertEquals(WifiDrops.Step.SCAN, WifiDrops.next(o.soFar, 10 * MIN, false, 0, "wlan", clock, true));
            String log = WifiDrops.add("", clock, o.soFar);
            assertEquals("1 drop this week, longest 12 min", WifiDrops.week(log, clock));
        }
    }

    @Test
    public void startingUpIsNotADrop() {
        WifiDrops.Outage o = WifiDrops.Outage.open(6, 40_000, 0);
        assertTrue(o.startUp(40_000));
        assertTrue(o.seen(6, 70_000).startUp(70_000));
    }

    @Test
    public void checkedAgainBeforeTheStartUpTimeIsOver() {
        assertEquals(165_000, WifiDrops.nextCheck(40_000));
        assertEquals(165_000 + 5 * MIN, WifiDrops.nextCheck(165_000));  // that check itself goes on as always
        assertEquals(HOUR + 5 * MIN, WifiDrops.nextCheck(HOUR));
    }

    @Test
    public void anOutageFromBeforeTheRestartIsADrop() {
        assertFalse(opened().seen(5, 2 * HOUR + 30 * MIN).seen(6, MIN).startUp(MIN));
        // Restarted before any length was saved.
        assertFalse(opened().seen(6, MIN).startUp(MIN));
    }

    @Test
    public void stillOfflineAfterStartingUpIsADrop() {
        WifiDrops.Outage o = WifiDrops.Outage.open(6, MIN, 0).seen(6, 6 * MIN);
        assertFalse(o.startUp(6 * MIN));
        assertEquals(5 * MIN, o.soFar);
    }

    @Test
    public void dropsOfTheLastWeek() {
        String log = WifiDrops.add("", NOW - 10 * 24 * HOUR, 90 * MIN);  // over a week before the next
        log = WifiDrops.add(log, NOW - 2 * 24 * HOUR, 40 * MIN);
        assertEquals("1 drop this week, longest 40 min", WifiDrops.week(log, NOW - 2 * 24 * HOUR));
        log = WifiDrops.add(log, NOW, 12 * MIN);
        assertEquals(2, log.split(",").length);  // the old one is gone
        assertEquals("2 drops this week, longest 40 min", WifiDrops.week(log, NOW));
        assertEquals("Back after 12 min (Wi-Fi off and on); 2 drops this week, longest 40 min",
                WifiDrops.words(12 * MIN, WifiDrops.BY_WIFI_OFF_ON, log, NOW));
        assertEquals("", WifiDrops.week(log, NOW + 8 * 24 * HOUR));
    }

    @Test
    public void unreadableLogIsSkipped() {
        assertEquals("", WifiDrops.week("junk,1:x,", NOW));
        assertEquals("1 drop this week, longest 20 s", WifiDrops.week(WifiDrops.add("junk", NOW, 20_000), NOW));
    }

    @Test
    public void durations() {
        assertEquals("45 s", WifiDrops.duration(45_000));
        assertEquals("12 min", WifiDrops.duration(12 * MIN + 30_000));
        assertEquals("2 h", WifiDrops.duration(2 * HOUR));
        assertEquals("2 h 5 min", WifiDrops.duration(2 * HOUR + 5 * MIN));
    }
}
