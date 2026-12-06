package io.github.expertlizard56.streamingboxkeeper;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Back on Wi-Fi after a drop: which step comes next, and how drops are kept and worded. */
public class WifiDropsTest {

    private static final long MIN = WifiDrops.MINUTE_MS;
    private static final long HOUR = WifiDrops.HOUR_MS;
    private static final long NOW = 1_000L * 24 * HOUR;  // a day and more after the epoch

    private static WifiDrops.Step next(long offlineMin, long wifiAt, boolean restarted, long lastRestart, String net) {
        return WifiDrops.next(offlineMin * MIN, wifiAt, restarted, lastRestart, net, NOW, true);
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
        assertEquals(WifiDrops.Step.SCAN, next(20, NOW - 10 * MIN, true, NOW - 10 * MIN, "wlan"));
        assertEquals(WifiDrops.Step.WIFI_OFF_ON, next(45, NOW - 30 * MIN, true, NOW - 15 * MIN, "wlan"));
    }

    @Test
    public void thirtyMinutesRestarts() {
        assertEquals(WifiDrops.Step.RESTART, next(30, NOW - 20 * MIN, false, 0, "wlan"));
        assertEquals(WifiDrops.Step.RESTART, next(30, NOW - 20 * MIN, false, NOW - 7 * HOUR, "wlan"));
    }

    @Test
    public void onlyOneRestartPerOutage() {
        assertEquals(WifiDrops.Step.SCAN, next(40, NOW - 20 * MIN, true, NOW - 10 * HOUR, "wlan"));
        assertEquals(WifiDrops.Step.WIFI_OFF_ON, next(60, NOW - 30 * MIN, true, NOW - 10 * HOUR, "wlan"));
    }

    @Test
    public void noRestartWithin6Hours() {
        assertEquals(WifiDrops.Step.SCAN, next(30, NOW - 20 * MIN, false, NOW - 5 * HOUR, "wlan"));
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
                WifiDrops.next(30 * MIN, NOW - 5 * MIN, false, 0, "wlan", NOW, false));
    }

    @Test
    public void ethernetOrUnknownOnlyScans() {
        assertEquals(WifiDrops.Step.SCAN, next(60, 0, false, 0, "eth"));
        assertEquals(WifiDrops.Step.SCAN, next(60, 0, false, 0, null));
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
