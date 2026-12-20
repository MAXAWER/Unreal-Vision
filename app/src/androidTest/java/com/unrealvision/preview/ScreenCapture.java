package com.unrealvision.preview;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Standalone test APK only. Capture just this application's view tree on a clean test phone.
 * Never record system chrome, password entry, the paired device's log, or third-party apps.
 * Run once per system theme. The capture set contains the five phone entry points.
 */
public final class ScreenCapture extends Instrumentation {
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            File folder = new File(getTargetContext().getFilesDir(), "ui-check");
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IllegalStateException("No output folder");
            String[] screens = {"Main", "Settings", "MultiDisplay", "AccessSetup", "Controller"};
            for (String name : screens) {
                Intent launch = new Intent().setClassName(getTargetContext(), "com.unrealvision.phone." + name + "Activity");
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                Activity activity = startActivitySync(launch);
                try {
                    waitForIdleSync();
                    SystemClock.sleep(650);
                    waitForIdleSync();
                    final Bitmap[] capture = new Bitmap[1];
                    runOnMainSync(() -> {
                        View v = activity.findViewById(android.R.id.content);
                        if (v == null || v.getWidth() <= 0 || v.getHeight() <= 0) return;
                        capture[0] = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
                        v.draw(new Canvas(capture[0]));
                    });
                    if (capture[0] == null) throw new IllegalStateException("No view for " + name);
                    try (FileOutputStream out = new FileOutputStream(new File(folder, name + ".png"))) {
                        if (!capture[0].compress(Bitmap.CompressFormat.PNG, 100, out))
                            throw new IllegalStateException("Could not encode " + name);
                    } finally {
                        capture[0].recycle();
                    }
                } finally {
                    runOnMainSync(() -> {
                        if ("Controller".equals(name)) com.unrealvision.session.VisionSession.INSTANCE.stop();
                        if (!activity.isFinishing()) activity.finish();
                    });
                    waitForIdleSync();
                }
            }
            result.putString("capture", "complete");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable problem) {
            result.putString("capture", problem.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
