package app.androidtv.mcpserver.core;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** One task per server, independent of the navigation lock. Never retain or log the goal. */
final class TaskTools {
    static final int TIMEOUT_MS = 120_000;
    private final Device device;
    private final LongSupplier clock;
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, r -> {
        Thread thread = new Thread(r, "tvmcp-task-watchdog");
        thread.setDaemon(true);
        return thread;
    });
    private String id;
    private long deadline;
    private ScheduledFuture<?> alarm;

    TaskTools(Device device, LongSupplier clock) {
        this.device = device;
        this.clock = clock;
        timer.setRemoveOnCancelPolicy(true);
    }

    synchronized ToolResult start(Map<String, Object> args) {
        try {
            Args a = new Args("task_start", args, "goal");
            if (a.string("goal", true, 256).trim().isEmpty()) throw a.bad("goal cannot be blank");
        } catch (TvState.Failure e) {
            return e.result;
        }
        expire();
        if (timer.isShutdown()) return ToolResult.error(ErrorCode.CANCELLED, "Server stopped.");
        if (id != null) return ToolResult.error(ErrorCode.DEVICE_BUSY, "Another task is active.");
        id = UUID.randomUUID().toString();
        device.setTaskActive(true);
        return renew();
    }

    synchronized ToolResult update(Map<String, Object> args, boolean end) {
        String requested;
        String status = null;
        try {
            Args a = end ? new Args("task_end", args, "task_id", "status")
                    : new Args("task_heartbeat", args, "task_id");
            requested = a.string("task_id", true, 64);
            if (end) status = a.oneOf("status", null, Arrays.asList("success", "failure", "cancelled"), true);
        } catch (TvState.Failure e) {
            return e.result;
        }
        expire();
        if (!requested.equals(id)) return ToolResult.error(ErrorCode.TARGET_STALE, "Task ID is no longer active.");
        if (!end) return renew();
        finish();
        return ToolResult.ok("Task ended: " + status + ".", Json.obj("task_id", requested, "status", status));
    }

    private ToolResult renew() {
        deadline = clock.getAsLong() + TIMEOUT_MS;
        if (alarm != null) alarm.cancel(false);
        alarm = timer.schedule(this::expire, TIMEOUT_MS, TimeUnit.MILLISECONDS);
        return ToolResult.ok("Active task_id: " + id + ". Timeout: 120 seconds.",
                Json.obj("task_id", id, "timeout_ms", TIMEOUT_MS));
    }

    // A cancelled callback can already be waiting for this lock. Check the current deadline.
    synchronized void expire() {
        if (id != null && clock.getAsLong() >= deadline) finish();
    }

    private void finish() {
        alarm.cancel(false);
        alarm = null;
        id = null;
        device.setTaskActive(false);
    }

    synchronized void close() {
        if (id != null) finish();
        timer.shutdownNow();
    }
}
