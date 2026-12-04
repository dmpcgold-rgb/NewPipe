package org.schabi.newpipe.player.playqueue;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;

import java.util.ArrayList;
import java.util.List;

public final class GoldQueueStore {
    private static final String TAG = "GoldQueueStore";
    private static final String PREFS = "gold_persistent_queue";
    private static final String KEY = "snapshot_v1";

    private GoldQueueStore() { }

    public static void save(final Context context, final PlayQueue queue,
                            final long position, final boolean playing) {
        try {
            final JSONArray items = new JSONArray();
            for (final PlayQueueItem item : queue.getStreams()) {
                items.put(new JSONObject()
                        .put("service", item.getServiceId())
                        .put("url", item.getUrl())
                        .put("title", item.getTitle())
                        .put("type", item.getStreamType().name())
                        .put("duration", item.getDuration())
                        .put("uploader", item.getUploader())
                        .put("uploaderUrl", item.getUploaderUrl())
                        .put("recovery", item.getRecoveryPosition()));
            }
            final JSONObject snapshot = new JSONObject()
                    .put("items", items)
                    .put("index", queue.getIndex())
                    .put("position", position)
                    .put("playing", playing);
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY, snapshot.toString()).apply();
        } catch (final JSONException | RuntimeException error) {
            Log.w(TAG, "Cannot save playback queue", error);
        }
    }

    public static boolean wasPlaying(final Context context) {
        try {
            final String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY, "{}");
            return new JSONObject(raw).optBoolean("playing", false);
        } catch (final JSONException | RuntimeException error) {
            return false;
        }
    }

    @Nullable
    public static PlayQueue restore(final Context context) {
        final String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, null);
        if (raw == null) {
            return null;
        }
        try {
            final JSONObject snapshot = new JSONObject(raw);
            final JSONArray items = snapshot.getJSONArray("items");
            final List<StreamInfoItem> streams = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                final JSONObject item = items.getJSONObject(i);
                final StreamInfoItem stream = new StreamInfoItem(item.getInt("service"),
                        item.getString("url"), item.getString("title"),
                        StreamType.valueOf(item.getString("type")));
                stream.setDuration(item.optLong("duration", 0));
                stream.setUploaderName(item.optString("uploader", ""));
                stream.setUploaderUrl(item.optString("uploaderUrl", ""));
                streams.add(stream);
            }
            if (streams.isEmpty()) {
                return null;
            }
            final int index = Math.max(0, Math.min(streams.size() - 1,
                    snapshot.getInt("index")));
            final PlayQueue queue = new SinglePlayQueue(streams, index);
            for (int i = 0; i < items.length(); i++) {
                queue.setRecovery(i, items.getJSONObject(i).optLong("recovery",
                        PlayQueueItem.RECOVERY_UNSET));
            }
            final long position = snapshot.optLong("position", PlayQueueItem.RECOVERY_UNSET);
            if (position >= 0) {
                queue.setRecovery(index, position);
            }
            return queue;
        } catch (final JSONException | RuntimeException error) {
            Log.w(TAG, "Cannot restore playback queue", error);
            return null;
        }
    }
}
