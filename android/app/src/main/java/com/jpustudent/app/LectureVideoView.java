package com.jpustudent.app;

import android.content.Context;
import android.media.MediaPlayer;
import android.widget.VideoView;

// Lecture player: standard VideoView (SurfaceView) — yahi player Botany
// lectures me Redmi phone par proven chalta tha.
// 25 Dec ko black-screen fix me TextureView + apna MediaPlayer lagaya gaya
// tha; uske baad video kholne par app crash hone laga. Black screen ki
// asal wajah video format thi (2fps + full-range yuvj420p), jo server par
// 10fps limited-range yuv420p me re-encode karke fix ho chuki hai — isliye
// player wapas proven VideoView par hai.
// Saare control calls try/catch me hain: player error state me ho to
// MediaController ke polling (getDuration/getCurrentPosition) se app
// crash nahi hoga, sirf error message dikhega.
public class LectureVideoView extends VideoView {

    public LectureVideoView(Context ctx) {
        super(ctx);
    }

    @Override public void setOnErrorListener(MediaPlayer.OnErrorListener l) {
        super.setOnErrorListener((mp, what, extra) -> {
            try { stopPlayback(); } catch (Exception ignored) {}
            if (l != null) {
                try { l.onError(mp, what, extra); } catch (Exception ignored) {}
            }
            // true = error handle ho gaya; warna MediaPlayer completion
            // listener bhi bula deta hai aur lecture galat "complete" hota hai.
            return true;
        });
    }

    @Override public void start() {
        try { super.start(); } catch (Exception ignored) {}
    }

    @Override public void pause() {
        try { super.pause(); } catch (Exception ignored) {}
    }

    @Override public void seekTo(int msec) {
        try { super.seekTo(msec); } catch (Exception ignored) {}
    }

    @Override public int getDuration() {
        try { return super.getDuration(); } catch (Exception e) { return -1; }
    }

    @Override public int getCurrentPosition() {
        try { return super.getCurrentPosition(); } catch (Exception e) { return 0; }
    }

    @Override public boolean isPlaying() {
        try { return super.isPlaying(); } catch (Exception e) { return false; }
    }

    @Override public void stopPlayback() {
        try { super.stopPlayback(); } catch (Exception ignored) {}
    }
}
