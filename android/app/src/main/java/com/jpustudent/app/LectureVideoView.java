package com.jpustudent.app;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.view.Surface;
import android.view.TextureView;
import android.widget.MediaController;

// TextureView-based lecture player.
// VideoView (SurfaceView) ScrollView ke andar kuch phones (Redmi/MediaTek)
// par sirf black screen dikhata hai jabki audio chalta rehta hai — surface
// ka hole sahi se punch nahi hota. TextureView normal view hierarchy me
// render hota hai, isliye ye dikkat nahi aati.
public class LectureVideoView extends TextureView
        implements TextureView.SurfaceTextureListener, MediaController.MediaPlayerControl {

    private MediaPlayer player;
    private Uri uri;
    private boolean prepared = false;
    private boolean wantPlay = false;
    private int videoW = 0, videoH = 0;
    private MediaPlayer.OnPreparedListener preparedListener;
    private MediaPlayer.OnCompletionListener completionListener;
    private MediaPlayer.OnErrorListener errorListener;

    public LectureVideoView(Context ctx) {
        super(ctx);
        setSurfaceTextureListener(this);
        setOpaque(true);
    }

    public void setVideoURI(Uri u) {
        uri = u;
        if (isAvailable()) openPlayer();
    }

    private MediaController controller;

    public void setMediaController(MediaController mc) {
        controller = mc;
        if (mc != null) {
            mc.setMediaPlayer(this);
            setOnClickListener(v -> {
                if (controller.isShowing()) controller.hide();
                else controller.show(3000);
            });
        }
    }

    public void setOnPreparedListener(MediaPlayer.OnPreparedListener l) { preparedListener = l; }
    public void setOnCompletionListener(MediaPlayer.OnCompletionListener l) { completionListener = l; }
    public void setOnErrorListener(MediaPlayer.OnErrorListener l) { errorListener = l; }

    private void openPlayer() {
        if (uri == null) return;
        releasePlayer();
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
            player.setDataSource(getContext(), uri);
            SurfaceTexture st = getSurfaceTexture();
            if (st != null) player.setSurface(new Surface(st));
            player.setOnPreparedListener(mp -> {
                prepared = true;
                videoW = mp.getVideoWidth();
                videoH = mp.getVideoHeight();
                applyTransform();
                if (preparedListener != null) preparedListener.onPrepared(mp);
                if (wantPlay) mp.start();
            });
            player.setOnVideoSizeChangedListener((mp, w, h) -> {
                videoW = w; videoH = h; applyTransform();
            });
            player.setOnCompletionListener(mp -> {
                if (completionListener != null) completionListener.onCompletion(mp);
            });
            player.setOnErrorListener((mp, what, extra) ->
                    errorListener != null && errorListener.onError(mp, what, extra));
            player.prepareAsync();
        } catch (Exception e) {
            if (errorListener != null) errorListener.onError(player, 1, 0);
        }
    }

    private void applyTransform() {
        int vw = getWidth(), vh = getHeight();
        if (vw == 0 || vh == 0 || videoW == 0 || videoH == 0) return;
        float scale = Math.min((float) vw / videoW, (float) vh / videoH);
        float dx = (vw - videoW * scale) / 2f;
        float dy = (vh - videoH * scale) / 2f;
        Matrix m = new Matrix();
        // TextureView content ko view size me stretch karta hai; pehle use
        // video ke asal size par lao, phir fit-scale + center karo.
        m.setScale(videoW * scale / vw, videoH * scale / vh);
        m.postTranslate(dx, dy);
        setTransform(m);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        applyTransform();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        if (player != null && prepared) player.setSurface(new Surface(st));
        else if (uri != null) openPlayer();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        applyTransform();
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        if (player != null) {
            try { player.setSurface(null); } catch (Exception ignored) {}
        }
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}

    private void releasePlayer() {
        if (player != null) {
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        prepared = false;
    }

    public void stopPlayback() {
        wantPlay = false;
        releasePlayer();
    }

    // MediaController.MediaPlayerControl
    @Override public void start() {
        wantPlay = true;
        if (player != null && prepared) player.start();
    }

    @Override public void pause() {
        wantPlay = false;
        if (player != null && prepared) {
            try { player.pause(); } catch (Exception ignored) {}
        }
    }

    @Override public int getDuration() {
        return (player != null && prepared) ? player.getDuration() : -1;
    }

    @Override public int getCurrentPosition() {
        try {
            return (player != null && prepared) ? player.getCurrentPosition() : 0;
        } catch (Exception e) { return 0; }
    }

    @Override public void seekTo(int msec) {
        if (player != null && prepared) player.seekTo(msec);
    }

    @Override public boolean isPlaying() {
        try { return player != null && prepared && player.isPlaying(); }
        catch (Exception e) { return false; }
    }

    @Override public int getBufferPercentage() { return 0; }
    @Override public boolean canPause() { return true; }
    @Override public boolean canSeekBackward() { return true; }
    @Override public boolean canSeekForward() { return true; }
    @Override public int getAudioSessionId() {
        return player != null ? player.getAudioSessionId() : 0;
    }
}
