package com.autodialer;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;

/**
 * Automatically dismisses USSD response dialogs that appear from the system phone app.
 * Must be enabled in Android Settings → Accessibility → Auto USSD Dialer.
 */
public class UssdAccessibilityService extends AccessibilityService {

    static final String ACTION_USSD_RESPONSE = "com.autodialer.USSD_RESPONSE";
    static final String EXTRA_USSD_TEXT = "ussd_text";

    private static final String[] DISMISS_BUTTON_TEXTS = {"Cancel", "OK", "Dismiss", "Close", "Done"};

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {

            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return;

            // USSD dialogs come from the system phone/dialer package
            CharSequence pkg = event.getPackageName();
            if (pkg == null) return;
            String pkgStr = pkg.toString();
            boolean isDialerPackage = pkgStr.contains("dialer")
                    || pkgStr.contains("phone")
                    || pkgStr.contains("incallui")
                    || pkgStr.equals("com.android.server.telecom");

            if (isDialerPackage) {
                String responseText = extractUssdMessage(root);
                if (responseText != null && !responseText.isEmpty()) {
                    broadcastUssdResponse(responseText);
                }
                dismissUssdDialog(root);
            }
        }
    }

    private String extractUssdMessage(AccessibilityNodeInfo root) {
        // Try standard AlertDialog message view
        List<AccessibilityNodeInfo> messageNodes =
                root.findAccessibilityNodeInfosByViewId("android:id/message");
        if (messageNodes != null && !messageNodes.isEmpty()) {
            CharSequence text = messageNodes.get(0).getText();
            if (text != null && text.length() > 0) {
                return text.toString();
            }
        }
        // Fallback: walk the tree for the longest text node (likely the USSD response)
        return findLongestText(root);
    }

    private String findLongestText(AccessibilityNodeInfo node) {
        if (node == null) return null;
        String longest = null;
        CharSequence text = node.getText();
        if (text != null && text.length() > 0) {
            longest = text.toString();
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                String childText = findLongestText(child);
                if (childText != null && (longest == null || childText.length() > longest.length())) {
                    longest = childText;
                }
            }
        }
        return longest;
    }

    private void broadcastUssdResponse(String text) {
        Intent intent = new Intent(ACTION_USSD_RESPONSE);
        intent.putExtra(EXTRA_USSD_TEXT, text);
        sendBroadcast(intent);
    }

    private void dismissUssdDialog(AccessibilityNodeInfo root) {
        for (String btnText : DISMISS_BUTTON_TEXTS) {
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(btnText);
            if (nodes != null && !nodes.isEmpty()) {
                AccessibilityNodeInfo btn = nodes.get(0);
                if (btn.isClickable()) {
                    btn.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    return;
                }
            }
        }

        // Try button2 (negative/Cancel button in AlertDialog)
        List<AccessibilityNodeInfo> b2 = root.findAccessibilityNodeInfosByViewId("android:id/button2");
        if (b2 != null && !b2.isEmpty()) {
            b2.get(0).performAction(AccessibilityNodeInfo.ACTION_CLICK);
            return;
        }

        // Try button1 (positive button in AlertDialog)
        List<AccessibilityNodeInfo> b1 = root.findAccessibilityNodeInfosByViewId("android:id/button1");
        if (b1 != null && !b1.isEmpty()) {
            b1.get(0).performAction(AccessibilityNodeInfo.ACTION_CLICK);
            return;
        }

        // Last resort: press Back to force-close any stuck dialog
        performGlobalAction(GLOBAL_ACTION_BACK);
    }

    @Override
    public void onServiceConnected() {
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
            info.notificationTimeout = 100;
            setServiceInfo(info);
        }
    }

    @Override
    public void onInterrupt() {}
}
