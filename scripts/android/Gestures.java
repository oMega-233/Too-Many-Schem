package tms.test;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;

/** Inject a real two-pointer sequence through Android's input dispatcher. */
public final class Gestures extends Instrumentation {
    private Bundle args;

    @Override public void onCreate(Bundle options) {
        args = options;
        start();
    }

    @Override public void onStart() {
        int x = Integer.parseInt(args.getString("x"));
        int y = Integer.parseInt(args.getString("y"));
        UiAutomation ui = getUiAutomation();
        long start = SystemClock.uptimeMillis();
        send(ui, start, x, y, 40, MotionEvent.ACTION_DOWN, 1);
        send(ui, start, x, y, 40, MotionEvent.ACTION_POINTER_DOWN | 256, 2);
        for (int d = 50; d <= 120; d += 10) {
            SystemClock.sleep(22);
            send(ui, start, x, y, d, MotionEvent.ACTION_MOVE, 2);
        }
        send(ui, start, x, y, 120, MotionEvent.ACTION_POINTER_UP | 256, 2);
        send(ui, start, x, y, 120, MotionEvent.ACTION_UP, 1);
        finish(0, new Bundle());
    }

    private void send(UiAutomation ui, long start, int x, int y, int distance, int action, int count) {
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            properties[i] = new MotionEvent.PointerProperties();
            properties[i].id = i;
            properties[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = x + (i == 0 ? -distance : distance);
            coords[i].y = y;
            coords[i].pressure = 1;
            coords[i].size = 1;
        }
        MotionEvent event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, count, properties,
            coords, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        if (!ui.injectInputEvent(event, true)) throw new AssertionError("Input not dispatched");
        event.recycle();
    }
}
