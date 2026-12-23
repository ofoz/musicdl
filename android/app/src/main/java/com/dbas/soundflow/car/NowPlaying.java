package com.dbas.soundflow.car;

import android.app.PendingIntent;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;

/**
 * 归一化后的"正在播放"模型。
 *
 * 只存放推给媒体中心的数据，不持有 Context，避免泄漏。
 */
public final class NowPlaying {

    public static volatile String title = "";
    public static volatile String artist = "";
    public static volatile String album = "";
    public static volatile long durationMs = 0L;
    public static volatile long positionMs = 0L;
    public static volatile boolean playing = false;
    public static volatile String artwork = null;
    public static volatile String lyric = null;
    /** 当前歌词句，供车机 HUD 主动读取。 */
    public static volatile String lyricLine = null;
    public static volatile String appIcon = null;
    public static volatile PendingIntent launchIntent = null;
    /** 当前曲目的稳定 id，优先用于 uuid。 */
    public static volatile String mediaId = "";
    public static volatile boolean collected = false;
    public static volatile boolean supportCollect = true;
    public static volatile int positionInQueue = 0;
    /** 当前播放队列，由 PlaybackService 同步。 */
    public static volatile List<NativeMedia.Item> playlist = new ArrayList<>();

    private NowPlaying() {
    }

    /**
     * 媒体中心用 uuid 区分"当前曲目"，切歌必须变 —— 但同一首歌里必须**保持稳定**。
     * title 现在存的是歌名（歌词行单独放在 lyricLine），所以这里不会每秒抖动。
     */
    public static String uuid() {
        String id = mediaId;
        if (id != null && id.length() > 0) return id;
        String t = title;
        String a = artist;
        if (t == null || t.length() == 0) return "proxy-empty";
        return Integer.toHexString((t + '|' + a + '|' + album).hashCode());
    }

    public static Uri artworkUri() {
        String s = artwork;
        if (s == null || s.length() == 0) return null;
        try {
            return Uri.parse(s);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void reset() {
        title = "";
        artist = "";
        album = "";
        durationMs = 0L;
        positionMs = 0L;
        playing = false;
        artwork = null;
        lyric = null;
        lyricLine = null;
        mediaId = "";
        collected = false;
        supportCollect = true;
        positionInQueue = 0;
        playlist = new ArrayList<>();
    }
}
