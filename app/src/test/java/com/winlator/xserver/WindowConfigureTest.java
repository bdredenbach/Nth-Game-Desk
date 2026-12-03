package com.winlator.xserver;

import com.winlator.core.Bitmask;
import com.winlator.xserver.events.Event;
import com.winlator.xserver.events.Expose;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
public class WindowConfigureTest {
    private static Window window(int id, boolean output) {
        Window window = new Window(id, null, 0, 0, 480, 640, null) {
            @Override public boolean isInputOutput() { return output; }
        };
        window.attributes.setMapped(true);
        return window;
    }

    private static void listen(Window window, int mask, String name, List<String> received) {
        window.addEventListener(new EventListener(null, new Bitmask(mask)) {
            @Override public void sendEvent(Event event) {
                received.add(name + (event instanceof Expose ? " repaint" : " configure"));
            }
        });
    }

    @Test public void publishesTheNewGeometryBeforeExposingAVisibleWindowToItsSubscribers() {
        Window parent = window(1, true);
        Window child = window(2, true);
        parent.addChild(child);
        List<String> received = new ArrayList<>();
        listen(child, Event.STRUCTURE_NOTIFY, "child", received);
        listen(parent, Event.SUBSTRUCTURE_NOTIFY, "parent", received);
        listen(child, Event.EXPOSURE, "child", received);
        listen(child, Event.PROPERTY_CHANGE, "unrelated", received);

        WindowManager.notifyConfigured(child, true);
        assertEquals(Arrays.asList("child configure", "parent configure", "child repaint"), received);
        received.clear();
        WindowManager.notifyConfigured(child, false);
        assertEquals(Arrays.asList("child configure", "parent configure"), received);

        received.clear();
        parent.attributes.setMapped(false);
        WindowManager.notifyConfigured(child, true);
        assertEquals(Arrays.asList("child configure", "parent configure"), received);
    }
}
