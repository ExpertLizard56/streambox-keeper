package io.github.expertlizard56.streamingboxkeeper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Runs one job now (Jobs.runOne, extra "job"), or works the TV (TvCommand, extra "tv", the answer in the result
 * data). Only the system shell can send it: the receiver needs DUMP.
 */
public class TestRun extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String job = intent.getStringExtra("job");
        String tv = intent.getStringExtra("tv");
        PendingResult done = goAsync();
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                if (tv != null) {
                    done.setResultCode(0);
                    done.setResultData(TvCommand.run(app, tv));
                } else {
                    Jobs.runOne(app, job);
                }
            } finally {
                done.finish();
            }
        }, "streambox-keeper-test").start();
    }
}
