package rikka.shizuku.server;

import java.io.FileWriter;
import java.io.IOException;

/**
 * Stage 3 event log: a tiny append-only file the Sovereign Shizuku
 * server writes its notable events to (server start, client attach,
 * permission decisions, flag changes, user-service lifecycle) so the
 * manager app can show a "Server events" view. One line per event:
 * epochMillis|TYPE|detail. Best-effort - a failed write never breaks
 * the server path that logged it.
 */
public final class ShizukuEventLog {

    public static final String PATH = "/data/local/tmp/sov_shizuku_events.log";

    private static final Object LOCK = new Object();

    private ShizukuEventLog() {
    }

    public static void log(String type, String detail) {
        synchronized (LOCK) {
            try (FileWriter w = new FileWriter(PATH, true)) {
                w.write(System.currentTimeMillis() + "|" + type + "|" +
                        detail.replace('\n', ' ').replace('|', '/') + "\n");
            } catch (IOException ignored) {
                // The log is a courtesy view, never worth failing for.
            }
        }
    }
}
