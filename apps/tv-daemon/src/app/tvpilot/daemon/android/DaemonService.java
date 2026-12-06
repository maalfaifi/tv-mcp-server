package app.tvpilot.daemon.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.IBinder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import app.tvpilot.daemon.R;
import app.tvpilot.daemon.core.BearerAuth;
import app.tvpilot.daemon.core.Daemon;
import app.tvpilot.daemon.core.Bundle;
import app.tvpilot.daemon.core.HttpServer;
import app.tvpilot.daemon.core.Log;
import app.tvpilot.daemon.core.McpHttpHandler;
import app.tvpilot.daemon.core.McpServer;
import app.tvpilot.daemon.core.Secrets;

/**
 * Foreground service hosting the MCP server on 0.0.0.0:{@link #PORT}. Started by the launcher activity and on
 * boot; sticky so Android restarts it if the process is killed.
 */
public final class DaemonService extends Service {
    static final int PORT = 8765;
    static final String BUNDLE_ASSET = "tools.json";
    private static final String CHANNEL = "daemon";
    private static final int NOTIFICATION_ID = 1;

    /** Shown by the activity: null error and running = true when serving. */
    static final class Status {
        final boolean running;
        final String error;

        Status(boolean running, String error) {
            this.running = running;
            this.error = error;
        }
    }

    private static volatile Status status = new Status(false, null);

    private final Log log = new AndroidLog();
    private HttpServer server;
    private boolean destroyed;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, DaemonService.class));
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, DaemonService.class));
    }

    static Status status() {
        return status;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NOTIFICATION_ID, notification());
        // Reading the asset and binding the socket stay off the main thread.
        new Thread(this::startServer, "tvpilot-start").start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        synchronized (this) {
            destroyed = true;
            if (server != null) server.stop();
            server = null;
        }
        status = new Status(false, null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private synchronized void startServer() {
        if (server != null || destroyed) return;
        try {
            Bundle bundle = Bundle.parse(readAsset(BUNDLE_ASSET));
            final String token = Secrets.token(getFilesDir()); // created on first start, reused after
            BearerAuth auth = new BearerAuth(() -> token);
            final String version = versionName();
            final DeviceInfoProvider device = new DeviceInfoProvider(this, version);
            McpServer mcp = Daemon.mcpServer(bundle, version, device::get, new AndroidDevice(this), log);
            HttpServer.Config config = new HttpServer.Config();
            config.port = PORT;
            HttpServer s = new HttpServer(config, new McpHttpHandler(mcp, auth), log);
            s.start();
            server = s;
            status = new Status(true, null);
        } catch (Exception e) {
            log.warn("daemon failed to start", e);
            status = new Status(false, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "unknown";
        }
    }

    private byte[] readAsset(String name) throws IOException {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private Notification notification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "TVPilot daemon", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("TVPilot")
                .setContentText("MCP server on port " + PORT)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }
}
