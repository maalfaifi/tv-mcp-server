package app.androidtv.mcpserver.android;

import app.androidtv.mcpserver.core.TestMain;

/** Runs the tests of the Android side. */
public final class AndroidTestMain {
    public static void main(String[] args) throws Exception {
        TestMain.run(NodeCaptureTest.class, TvAccessibilityServiceTest.class, AccessibilityEditorTest.class);
    }
}
