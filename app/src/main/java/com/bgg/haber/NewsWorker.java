package com.bgg.haber;

import android.app.*;
import android.content.*;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import java.util.List;

public class NewsWorker extends Worker {
    public NewsWorker(Context c, WorkerParameters p) { super(c, p); }

    @Override public Result doWork() {
        try {
            List<Feed.Item> list = Feed.load("Tümü");
            if (list.isEmpty()) return Result.success();
            Feed.Item top = list.get(0);
            Context c = getApplicationContext();
            SharedPreferences prefs = c.getSharedPreferences("haber", Context.MODE_PRIVATE);
            long last = prefs.getLong("last", 0);
            if (top.time <= last) return Result.success();
            prefs.edit().putLong("last", top.time).apply();
            if (last == 0) return Result.success();
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("haber", "Yeni haberler", NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            nm.notify(1, new Notification.Builder(c, "haber")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Yeni haber")
                .setContentText(top.title)
                .setStyle(new Notification.BigTextStyle().bigText(top.title))
                .setContentIntent(open).setAutoCancel(true).build());
            return Result.success();
        } catch (Exception e) {
            return Result.retry();
        }
    }
}
