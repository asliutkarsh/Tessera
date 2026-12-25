import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.concurrent.TimeoutException;

/**
 * Writes down what is on the screen of the phone, for scroll.sh. Android's own "uiautomator dump" does the same, but only when nothing has
 * changed for a second. Around moving widgets on a slow emulator that never happens, and then it writes nothing. This one waits for that
 * too, but not for long.
 */
public class Look {
    private static final int MOST = 3000;
    private static int count = 0;

    public static void main(String[] none) throws Exception {
        Class<?> type = Class.forName("com.android.uiautomator.core.UiAutomationShellWrapper");
        Object shell = type.getConstructor().newInstance();
        type.getMethod("connect").invoke(shell);
        StringBuilder out = new StringBuilder("<hierarchy>");
        try {
            UiAutomation automation = (UiAutomation) type.getMethod("getUiAutomation").invoke(shell);
            AccessibilityServiceInfo info = automation.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            automation.setServiceInfo(info);
            try {
                automation.waitForIdle(700, 4000);
            } catch (TimeoutException moving) {
                // Then it is read while it moves.
            }
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            for (int i = 0; root == null && i < 12; i++) {
                Thread.sleep(250);
                root = automation.getRootInActiveWindow();
            }
            if (root == null) System.exit(1);
            Rect screen = new Rect();
            root.getBoundsInScreen(screen);
            write(root, screen, 0, out);
        } finally {
            type.getMethod("disconnect").invoke(shell);
        }
        System.out.println(out.append("</hierarchy>"));
        System.exit(0);
    }

    /** With an end to it, because on Android 8 some things on the screen contain themselves. */
    private static void write(AccessibilityNodeInfo node, Rect screen, int depth, StringBuilder out) {
        if (depth > 60 || ++count > MOST) return;
        Rect at = new Rect();
        node.getBoundsInScreen(at);
        if (!at.intersect(screen)) at.setEmpty();
        out.append("<node");
        add(out, "text", node.getText());
        add(out, "class", node.getClassName());
        add(out, "package", node.getPackageName());
        add(out, "content-desc", node.getContentDescription());
        add(out, "bounds", at.toShortString());
        out.append('>');
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && child.isVisibleToUser()) write(child, screen, depth + 1, out);
        }
        out.append("</node>");
    }

    private static void add(StringBuilder out, String name, CharSequence value) {
        out.append(' ').append(name).append("=\"");
        for (int i = 0; value != null && i < value.length(); i++) {
            char c = value.charAt(i);
            boolean isPlain = c >= ' ' && c < 127 && c != '<' && c != '>' && c != '&' && c != '"';
            // Pictures in a text consist of two halves, which mean nothing alone.
            if (isPlain) out.append(c); else if (Character.isSurrogate(c) || c < ' ') out.append(' '); else out.append("&#").append((int) c).append(';');
        }
        out.append('"');
    }
}
