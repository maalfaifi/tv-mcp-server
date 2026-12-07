package app.androidtv.mcpserver.core;

import java.util.Map;

/** The node dump format: round trip, defaults omitted, sensitive text masked on read. */
public class UiJsonTest {
    static UiScreen screen() {
        UiScreen s = new UiScreen();
        s.takenAtMs = 1796554592888L;
        s.eventPackage = "com.example";
        s.eventActivity = "com.example.Main";
        s.imePackage = "com.google.android.inputmethod.latin";
        UiScreen.Window w = new UiScreen.Window();
        w.id = 7;
        w.title = "Example";
        w.focused = true;
        w.active = true;
        w.bounds = new int[] {0, 0, 1920, 1080};
        w.packageName = "com.example";
        UiNode root = new UiNode();
        root.id = "ffffffff7ffffffe";
        root.className = "android.widget.FrameLayout";
        root.bounds = new int[] {0, 0, 1920, 1080};
        UiNode field = new UiNode();
        field.id = "a1";
        field.className = "android.widget.EditText";
        field.editable = true;
        field.focusable = true;
        field.password = true;
        field.text = "hunter2"; // as if a buggy capture forgot to mask
        field.hint = "Password";
        field.actions = UiNode.ACT_FOCUS | UiNode.ACT_SET_TEXT;
        field.bounds = new int[] {10, 10, 400, 60};
        root.children.add(field);
        UiNode list = new UiNode();
        list.id = "a2";
        list.className = "androidx.recyclerview.widget.RecyclerView";
        list.collectionRows = 8;
        list.collectionCols = 1;
        list.scrollable = true;
        list.visible = false;
        root.children.add(list);
        w.root = root;
        s.windows.add(w);
        return s;
    }

    public void testRoundTripAndMasking() throws Exception {
        String json = Json.write(UiJson.write(screen()));
        UiScreen back = UiJson.read(Json.parse(json));
        T.eq("com.example.Main", back.eventActivity);
        T.eq(1, back.windows.size());
        UiScreen.Window w = back.windows.get(0);
        T.eq(7, w.id);
        T.eq("Example", w.title);
        UiNode field = w.root.children.get(0);
        T.eq(UiNode.MASK, field.text);
        T.eq("Password", field.hint);
        T.check(field.editable && field.password && field.isSensitive(), "flags survive");
        T.check(field.has(UiNode.ACT_SET_TEXT) && !field.has(UiNode.ACT_CLICK), "actions survive");
        UiNode list = w.root.children.get(1);
        T.eq(8, list.collectionRows);
        T.check(!list.visible && list.scrollable && list.isCollection(), "list flags");
        // Re-serialized, the result is stable (and the secret is gone for good).
        String again = Json.write(UiJson.write(back));
        T.check(!again.contains("hunter2"), "secret never written");
        T.eq(again, Json.write(UiJson.write(UiJson.read(Json.parse(again)))));
    }

    public void testDefaultsAreOmitted() {
        Map<String, Object> m = UiJson.write(screen());
        String json = Json.write(m);
        T.check(!json.contains("\"long_clickable\""), "false flags omitted");
        T.check(!json.contains("\"input_type\""), "zero input type omitted");
    }

    public void testPasswordInputTypes() {
        T.check(UiNode.isPasswordInputType(0x81), "text password");
        T.check(UiNode.isPasswordInputType(0x91), "visible password");
        T.check(UiNode.isPasswordInputType(0xe1), "web password");
        T.check(UiNode.isPasswordInputType(0x12), "numeric PIN");
        T.check(!UiNode.isPasswordInputType(0x01), "plain text");
        T.check(!UiNode.isPasswordInputType(0x02), "plain number");
        T.eq("", UiNode.mask(""));
        T.eq(UiNode.MASK, UiNode.mask("1"));
        T.eq(UiNode.MASK, UiNode.mask("a much longer secret value"));
    }
}
