package app.androidtv.mcpserver.core.legacy;

import app.androidtv.mcpserver.core.KeyTool;
import app.androidtv.mcpserver.core.T;
import app.androidtv.mcpserver.core.legacy.adb.AdbException;

/** The long-lived key injector client: start, reuse, restart, fallback. */
public class KeyServerClientTest {
    private final FakeLocalAdb adb = new FakeLocalAdb();
    private final KeyTool.InputCommand input = new KeyTool.InputCommand(adb);
    private final KeyServerClient client = new KeyServerClient(adb, "/data/app/x/base.apk", input);

    public void testStartsOnceSkippingDebugLinesAndReusesTheHelper() throws Exception {
        FakeLocalAdb.FakePipe[] pipe = {null};
        adb.pipes = s -> pipe[0] = new FakeLocalAdb.FakePipe("Init wrapper sys mutex successful.\nopen mma dev failed\nready\n");
        client.send(20, 2, false);
        client.send(22, 1, true);
        T.eq("server", client.lastPath);
        T.eq(1, adb.ran.size()); // one exec of the helper, nothing else
        T.eq("exec:CLASSPATH=/data/app/x/base.apk app_process / app.androidtv.mcpserver.shell.legacy.KeyServer", adb.ran.get(0));
        T.eq("[key 20 2 0 513, key 22 1 1 513]", pipe[0].written.toString());
    }

    public void testNoAnswerMeansMaybeSent() throws Exception {
        FakeLocalAdb.FakePipe p = new FakeLocalAdb.FakePipe("ready\n");
        p.reply = line -> ""; // swallows the line, never answers
        adb.pipes = s -> p;
        AdbException e = T.throwsA(AdbException.class, () -> client.send(20, 1, false));
        T.check(e.started && e.timedOut, "may have been pressed");
        p.reply = line -> null;
    }

    public void testHelperExitAfterWriteMeansMaybeSent() throws Exception {
        FakeLocalAdb.FakePipe p = new FakeLocalAdb.FakePipe("ready\n");
        p.reply = line -> null;
        adb.pipes = s -> p;
        AdbException e = T.throwsA(AdbException.class, () -> client.send(20, 1, false));
        T.check(e.started && !e.timedOut, "exited after the line");
        // Next call starts a fresh helper.
        adb.pipes = s -> new FakeLocalAdb.FakePipe("ready\n");
        client.send(20, 1, false);
        T.eq("server", client.lastPath);
    }

    public void testWriteToAClosedHelperSendsNothing() throws Exception {
        FakeLocalAdb.FakePipe p = new FakeLocalAdb.FakePipe("ready\n");
        adb.pipes = s -> p;
        client.send(20, 1, false);
        p.closed = true; // gone between calls, and not noticed: isClosed() is now true, so a new helper starts
        FakeLocalAdb.FakePipe q = new FakeLocalAdb.FakePipe("ready\n");
        adb.pipes = s -> q;
        client.send(21, 1, false);
        T.eq("[key 21 1 0 513]", q.written.toString());
    }

    public void testFallsBackToInputWhenTheHelperCannotStart() throws Exception {
        adb.pipes = s -> new FakeLocalAdb.FakePipe("error no-input-manager\n");
        client.send(20, 3, false);
        T.eq("input", client.lastPath);
        T.eq("shell:input keyevent 20 20 20", adb.last());
        int opens = adb.ran.size();
        client.send(19, 1, false); // no new start attempt within a minute
        T.eq(opens + 1, adb.ran.size());
        T.eq("shell:input keyevent 19", adb.last());
    }

    public void testRefusedServiceFallsBack() throws Exception {
        adb.pipes = s -> null;
        client.send(20, 1, false);
        T.eq("input", client.lastPath);
        T.eq("shell:input keyevent 20", adb.last());
    }

    public void testNotConnectedPropagates() {
        adb.status = new LocalAdb.Status(LocalAdb.WAITING_FOR_USER, "prompt");
        T.throwsA(LocalAdb.NotConnected.class, () -> client.send(20, 1, false));
    }

    public void testDpadKeysComeFromADpadOthersFromAKeyboard() {
        for (int code : new int[] {19, 20, 21, 22, 23}) T.eq(0x201, KeyServerClient.source(code));
        for (int code : new int[] {4, 3, 82, 85, 67, 24, 164, 66}) T.eq(0x101, KeyServerClient.source(code));
    }
}
