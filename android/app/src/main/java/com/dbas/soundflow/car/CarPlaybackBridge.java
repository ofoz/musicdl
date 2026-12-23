package com.dbas.soundflow.car;

import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayDeque;
import java.util.Queue;

/**
 * 车机控制动作到 ExoPlayer 的最小桥。
 *
 * 动作可能在 Activity/Compose 尚未创建时到达，因此在播放器附着前先缓存，
 * PlaybackService 创建播放器后再执行。
 */
public final class CarPlaybackBridge {

    private static final Queue<Action> PENDING = new ArrayDeque<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile ExoPlayer player;

    private CarPlaybackBridge() {
    }

    public static synchronized void attach(ExoPlayer value) {
        player = value;
        Action action;
        while ((action = PENDING.poll()) != null) {
            Action pendingAction = action;
            MAIN.post(() -> execute(pendingAction));
        }
    }

    public static synchronized void detach(ExoPlayer value) {
        if (player == value) player = null;
    }

    public static synchronized void dispatch(String action, int index, String id, long positionMs) {
        Action value = new Action(action, index, id, positionMs);
        if (player == null) {
            if (PENDING.size() >= 16) PENDING.poll();
            PENDING.offer(value);
            return;
        }
        MAIN.post(() -> execute(value));
    }

    private static void execute(Action action) {
        ExoPlayer p = player;
        if (p == null || action == null) return;
        try {
            switch (action.name) {
                case "play":
                    p.play();
                    break;
                case "pause":
                    p.pause();
                    break;
                case "next":
                    p.seekToNextMediaItem();
                    break;
                case "previous":
                    p.seekToPreviousMediaItem();
                    break;
                case "seek":
                    p.seekTo(Math.max(0L, action.positionMs));
                    break;
                case "playIndex":
                    if (action.index >= 0 && action.index < p.getMediaItemCount()) {
                        p.seekTo(action.index, 0L);
                        p.play();
                    }
                    break;
                case "playById":
                    if (action.id != null) {
                        for (int i = 0; i < p.getMediaItemCount(); i++) {
                            MediaItem item = p.getMediaItemAt(i);
                            if (action.id.equals(item.mediaId)) {
                                p.seekTo(i, 0L);
                                p.play();
                                break;
                            }
                        }
                    }
                    break;
                case "collect":
                case "uncollect":
                    // 第一版先不在车机侧暴露收藏，避免服务进程直接操作歌单数据库。
                    break;
                default:
                    break;
            }
        } catch (Throwable t) {
            ProxyConfig.log("[player] 执行车机动作失败: " + action.name + " " + t);
        }
    }

    private static final class Action {
        final String name;
        final int index;
        final String id;
        final long positionMs;

        Action(String name, int index, String id, long positionMs) {
            this.name = name;
            this.index = index;
            this.id = id;
            this.positionMs = positionMs;
        }
    }
}
