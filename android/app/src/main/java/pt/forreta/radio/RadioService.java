package pt.forreta.radio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.os.PowerManager;

/** Keeps playing with the screen off and shows play/pause/next controls on the lock screen. */
public class RadioService extends Service {
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private MediaSession session;
    private String title = "Rádio Forreta";
    private boolean playing = true;

    /** The running service (null when stopped), and whether the app still wants it. */
    static volatile RadioService instance;
    static volatile boolean wanted = false;

    /** Heartbeat: wakes the page every 15 s so it can reconnect a dropped stream even with the screen off. */
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() { public void run() {
        MainActivity.media("tick");
        handler.postDelayed(this, 15000);
    }};

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        handler.postDelayed(tick, 15000);
    }

    /** New station name or play/pause, without starting the service again. */
    void update(String t, boolean p) {
        if (t != null && t.length() > 0) title = t;
        playing = p;
        try { show(); } catch (Exception e) {}
    }

    @Override public IBinder onBind(Intent i) { return null; }

    private PendingIntent action(String cmd, int code) {
        Intent i = new Intent(this, RadioService.class).setAction(cmd);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void ensureSession() {
        if (session != null) return;
        session = new MediaSession(this, "RadioForreta");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { MainActivity.media("play"); }
            @Override public void onPause() { MainActivity.media("pause"); }
            @Override public void onSkipToNext() { MainActivity.media("next"); }
            @Override public void onSkipToPrevious() { MainActivity.media("prev"); }
            @Override public void onStop() { MainActivity.media("pause"); }
        });
        session.setActive(true);
    }

    private void show() {
        ensureSession();
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Rádio Forreta").build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build());

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel("radio", "A tocar", NotificationManager.IMPORTANCE_LOW));
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "radio") : new Notification.Builder(this);
        b.setContentTitle(title).setContentText("Rádio Forreta").setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(pi).setOngoing(playing).setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_previous, "Anterior", action("prev", 1)).build())
                .addAction(playing
                        ? new Notification.Action.Builder(android.R.drawable.ic_media_pause, "Pausa", action("pause", 2)).build()
                        : new Notification.Action.Builder(android.R.drawable.ic_media_play, "Tocar", action("play", 3)).build())
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next, "Seguinte", action("next", 4)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        Notification n = b.build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(1, n);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent != null ? intent.getAction() : null;
        if (a != null && !"show".equals(a)) {               // button pressed on the notification / lock screen
            MainActivity.media(a);
            return START_NOT_STICKY;
        }
        if (intent != null) {
            if (intent.getStringExtra("title") != null && intent.getStringExtra("title").length() > 0) title = intent.getStringExtra("title");
            playing = intent.getBooleanExtra("playing", true);
        }
        show();
        if (!wanted) { stopSelf(); return START_NOT_STICKY; }   // the radio was stopped while the service was starting
        if (wake == null) {
            wake = ((PowerManager) getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "radioforreta:media");
            wake.acquire(6 * 3600 * 1000L);
        }
        if (wifi == null) {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) { wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "radioforreta:media"); wifi.acquire(); }
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        instance = null;
        handler.removeCallbacks(tick);
        try { if (session != null) { session.setActive(false); session.release(); } } catch (Exception e) {}
        try { if (wake != null && wake.isHeld()) wake.release(); } catch (Exception e) {}
        try { if (wifi != null && wifi.isHeld()) wifi.release(); } catch (Exception e) {}
        super.onDestroy();
    }
}
