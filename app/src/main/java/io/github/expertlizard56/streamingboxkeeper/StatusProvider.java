package io.github.expertlizard56.streamingboxkeeper;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * What the main screen shows, for another app on the box to read (a health monitor such as Home Watch's box app):
 * content://io.github.expertlizard56.streamingboxkeeper.status gives rows of name and value. Read only, and nothing
 * private in it: the version, what was last done and how the TV remote is.
 *   name             value
 *   version          0.1.0
 *   lastTidy         when the last cleanup ran and what it freed, or that it didn't finish ("Not Yet" until then)
 *   lastRestart      the same for the weekly restart
 *   lastSleep        when the box was last put to sleep because its TV was off
 *   lastAppUpdate    the last app it updated
 *   lastSettingsFix  when Keep my settings last put settings back after a firmware update, and which; empty until then
 *   wifiDrops        Wi-Fi drops in the last 7 days ("2 drops this week, longest 40 min"); empty when none
 *   tvRemote         the TV remote in words (LinkService.describe)
 *   tvRemoteProblem  what's wrong with it, or empty
 *   tvOn             1 or 0, or ? when the TV doesn't answer or the remote part isn't running (TvState)
 *   tvShowing        what the TV shows: box, home, the input's id, or empty while it's off
 *   tvShowingName    that input's name as the TV gives it ("This box" for the box)
 *   tvChangedAt      when that last changed (milliseconds since 1970), 0 before the first look
 *   tvVolume         1 when volume buttons would be heard (a Roku, or the box's volume keys go to the TV over CEC), 0 not, empty before the first look
 * Each change of the TV rows is also sent as TvState.CHANGED to the apps that listen for it.
 */
public class StatusProvider extends ContentProvider {

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        android.content.Context context = getContext();
        if (context == null) return null;
        SharedPreferences prefs = context.getSharedPreferences("keeper", android.content.Context.MODE_PRIVATE);
        MatrixCursor rows = new MatrixCursor(new String[] {"name", "value"});
        rows.addRow(new Object[] {"version", Jobs.installedVersion(context, context.getPackageName())});
        for (String key : new String[] {"lastTidy", "lastRestart", "lastSleep", "lastAppUpdate"}) {
            rows.addRow(new Object[] {key, prefs.getString(key, "Not Yet")});
        }
        rows.addRow(new Object[] {"lastSettingsFix", prefs.getString("lastSettingsFix", "")});
        rows.addRow(new Object[] {"wifiDrops", Check.dropsThisWeek(context)});
        rows.addRow(new Object[] {"tvRemote", LinkService.describe(context)});
        String problem = LinkService.problem(context);
        rows.addRow(new Object[] {"tvRemoteProblem", problem == null ? "" : problem});
        rows.addRow(new Object[] {"tvOn", TvState.on});
        rows.addRow(new Object[] {"tvShowing", TvState.showing});
        rows.addRow(new Object[] {"tvShowingName", TvState.showingName});
        rows.addRow(new Object[] {"tvChangedAt", String.valueOf(TvState.changedAt)});
        rows.addRow(new Object[] {"tvVolume", TvState.volume});
        return rows;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read only");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }
}
