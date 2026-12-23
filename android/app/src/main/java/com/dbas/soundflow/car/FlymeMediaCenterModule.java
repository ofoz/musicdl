package com.dbas.soundflow.car;

/**
 * 车机动作适配器。
 *
 * 目标项目原本通过 RN NativeModule 把动作送到 JS。SoundFlow 的播放器由
 * MediaSessionService 持有，因此这里直接把动作交给服务侧播放器，避免依赖
 * Activity、Compose 或 ViewModel 已经启动。
 */
public final class FlymeMediaCenterModule {

    private FlymeMediaCenterModule() {
    }

    public static void requestPlayOnReady() {
        emit("play");
    }

    public static void emit(String action) {
        MediaCenterBridge.ensurePlaybackService();
        CarPlaybackBridge.dispatch(action, -1, null, -1L);
    }

    public static void emitCollect(boolean collect, String uuid) {
        CarPlaybackBridge.dispatch(collect ? "collect" : "uncollect", -1, uuid, -1L);
    }

    public static void emitPlayIndex(int index) {
        MediaCenterBridge.ensurePlaybackService();
        CarPlaybackBridge.dispatch("playIndex", index, null, -1L);
    }

    public static void emitPlayById(String id) {
        MediaCenterBridge.ensurePlaybackService();
        CarPlaybackBridge.dispatch("playById", -1, id, -1L);
    }

    public static void emitSeek(long positionMs) {
        MediaCenterBridge.ensurePlaybackService();
        CarPlaybackBridge.dispatch("seek", -1, null, positionMs);
    }
}
