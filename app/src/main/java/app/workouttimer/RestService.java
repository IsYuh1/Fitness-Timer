package app.workouttimer;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import app.workouttimer.Training.Timer;
import app.workouttimer.Training.TimerKind;

import java.io.IOException;
import java.util.Locale;

public final class RestService extends Service {
    private static final String TIMER_CHANNEL = "rest_countdown";
    private static final int COUNTDOWN_ID = 10;
    private static final int ALERT_ID = 11;
    private static final String REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable deadline = this::atDeadline;
    private WorkoutStore store;
    private NotificationManager notifications;
    private PowerManager.WakeLock wake;
    private boolean foreground;

    static void refresh(Context context) {
        Intent intent = new Intent(context, RestService.class);
        if (WorkoutStore.get(context).timer() == null) {
            context.stopService(intent);
        } else {
            context.startForegroundService(intent);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        store = WorkoutStore.get(this);
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(TIMER_CHANNEL,
                "训练倒计时", NotificationManager.IMPORTANCE_LOW));
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                getPackageName() + ":rest");
        wake.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!foreground) {
            startForeground(COUNTDOWN_ID, notification(store.timer()));
            foreground = true;
        }
        if (intent != null && intent.getData() != null && intent.getAction() != null) {
            try {
                store.controlTimer(intent.getData().getLastPathSegment(), intent.getAction());
            } catch (IOException e) {
                Log.e("RestService", "Saving timer action failed", e);
            }
        }
        return update() ? START_STICKY : START_NOT_STICKY;
    }

    private boolean update() {
        handler.removeCallbacks(deadline);
        if (wake.isHeld()) wake.release();
        Timer timer = store.timer();
        if (timer == null) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foreground = false;
            stopSelf();
            return false;
        }
        if (timer.paused > 0) {
            startForeground(COUNTDOWN_ID, notification(timer));
            return true;
        }
        long remaining = store.remaining(timer);
        if (remaining == 0) {
            atDeadline();
            return store.timer() != null;
        }
        startForeground(COUNTDOWN_ID, notification(timer));
        wake.acquire(remaining + 10_000);
        handler.postDelayed(deadline, remaining);
        return true;
    }

    private void atDeadline() {
        Timer timer = store.timer();
        if (timer == null || timer.paused > 0 || store.remaining(timer) > 0) {
            update();
            return;
        }
        try {
            if (store.controlTimer(timer.id, "expire")) alert(timer.kind);
        } catch (IOException e) {
            Log.e("RestService", "Saving timer finish failed", e);
            handler.postDelayed(deadline, 3000);
            return;
        }
        update();
    }

    private Notification notification(Timer timer) {
        Notification.Builder builder = new Notification.Builder(this, TIMER_CHANNEL)
                .setSmallIcon(R.drawable.ic_workout)
                .setContentIntent(openApp())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentTitle("健身计时")
                .setShowWhen(false);
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        if (timer == null) return builder.build();
        Training.Workout workout = store.state.active;
        Training.Position current = workout.current();
        long remaining = store.remaining(timer);
        String detail = switch (timer.kind) {
            case CARDIO -> workout.plan.movements.get(current.movement()).name;
            case MOVEMENT_REST -> "休息结束后选择下一项动作";
            case SET_REST -> workout.plan.movements.get(current.movement()).name
                    + " · 第 " + (current.set() + 1) + " 组";
        };
        builder.setContentTitle(title(timer.kind))
                .setContentText(timer.paused > 0 ? "已暂停 · " + format(remaining) + " · " + detail : detail)
                .addAction(new Notification.Action.Builder(null, timer.paused > 0 ? "继续" : "暂停",
                        action(timer, "toggle")).build());
        if (timer.kind != TimerKind.CARDIO) {
            builder.addAction(new Notification.Action.Builder(null, "＋15 秒", action(timer, "extend")).build())
                    .addAction(new Notification.Action.Builder(null, "跳过", action(timer, "skip")).build());
        }
        if (timer.paused == 0 && remaining > 0) {
            builder.setWhen(System.currentTimeMillis() + remaining)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true);
            if (Build.VERSION.SDK_INT >= 36) {
                Bundle extras = new Bundle();
                extras.putBoolean(REQUEST_PROMOTED_ONGOING, true);
                builder.addExtras(extras);
            }
        }
        return builder.build();
    }

    private PendingIntent openApp() {
        Intent intent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent action(Timer timer, String action) {
        Intent intent = new Intent(this, RestService.class).setAction(action)
                .setData(new Uri.Builder().scheme("workouttimer").authority(action)
                        .appendPath(timer.id).build());
        return PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    private void alert(TimerKind kind) {
        if (!notifications.areNotificationsEnabled() || (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED)) {
            if (store.timerAlert != null) store.timerAlert.accept(kind);
            return;
        }
        boolean vibrate = store.state.vibrate;
        boolean sound = store.state.sound;
        String tone = store.state.tone;
        String channelId = "rest_complete_" + (vibrate ? "v" : "0") + (sound ? "s" : "0")
                + (sound && !tone.equals("system") ? "_" + tone : "");
        NotificationChannel channel = new NotificationChannel(channelId,
                "计时结束 · " + (vibrate ? "震动" : "") + (vibrate && sound ? "＋" : "")
                        + (sound ? toneLabel(tone) : "")
                        + (!vibrate && !sound ? "静音" : ""), NotificationManager.IMPORTANCE_DEFAULT);
        channel.enableVibration(vibrate);
        if (vibrate) channel.setVibrationPattern(new long[]{0, 250, 130, 250});
        channel.setSound(sound ? soundUri(tone)
                : null, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build());
        notifications.createNotificationChannel(channel);
        NotificationChannel active = notifications.getNotificationChannel(channelId);
        if (active == null || active.getImportance() == NotificationManager.IMPORTANCE_NONE) {
            if (store.timerAlert != null) store.timerAlert.accept(kind);
            return;
        }
        notifications.notify(ALERT_ID, new Notification.Builder(this, channelId)
                .setSmallIcon(R.drawable.ic_workout)
                .setContentTitle(title(kind) + "结束")
                .setContentText(finishedMessage(kind))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .setTimeoutAfter(30_000)
                .build());
    }

    static String title(TimerKind kind) {
        return switch (kind) {
            case CARDIO -> "有氧计时";
            case SET_REST -> "组间休息";
            case MOVEMENT_REST -> "动作间歇";
        };
    }

    static String finishedMessage(TimerKind kind) {
        return switch (kind) {
            case CARDIO -> "有氧训练已记录";
            case SET_REST -> "可以开始下一组";
            case MOVEMENT_REST -> "可以选择下一项动作";
        };
    }

    private Uri soundUri(String tone) {
        if (tone.equals("system")) return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        return new Uri.Builder().scheme("android.resource").authority(getPackageName())
                .appendPath("raw").appendPath("rest_" + tone).build();
    }

    static String toneLabel(String tone) {
        return switch (tone) {
            case "short" -> "短提示音";
            case "double" -> "双提示音";
            default -> "系统提示音";
        };
    }

    static String format(long millis) {
        long seconds = (millis + 999) / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(deadline);
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
