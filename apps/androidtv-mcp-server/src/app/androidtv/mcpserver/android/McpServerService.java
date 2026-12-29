package app.androidtv.mcpserver.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.HttpsURLConnection;

import app.androidtv.mcpserver.R;
import app.androidtv.mcpserver.core.BearerAuth;
import app.androidtv.mcpserver.core.ServerFactory;
import app.androidtv.mcpserver.core.Bundle;
import app.androidtv.mcpserver.core.HttpServer;
import app.androidtv.mcpserver.core.Json;
import app.androidtv.mcpserver.core.Log;
import app.androidtv.mcpserver.core.McpHttpHandler;
import app.androidtv.mcpserver.core.McpServer;
import app.androidtv.mcpserver.core.Secrets;
import app.androidtv.mcpserver.core.relay.RelayHttp;
import app.androidtv.mcpserver.core.relay.RelayLink;
import app.androidtv.mcpserver.core.relay.RelayStore;
import app.androidtv.mcpserver.core.relay.WebSocketClient;

/**
 * Foreground service hosting the MCP server on 0.0.0.0:{@link #PORT}, and the relay link (A25) when a relay URL is
 * configured. Started by the launcher activity, on boot and by {@link TvAccessibilityService}; sticky so Android
 * restarts it if the process is killed.
 */
public final class McpServerService extends Service {
    static final int PORT = 8765;
    static final String BUNDLE_ASSET = "tools.json";
    /** The relay URL baked in by build.sh (TVMCP_RELAY_URL); empty = none. */
    static final String RELAY_URL_ASSET = "relay_url";
    private static final String CHANNEL = "server";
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
    /** The relay link; null without a relay URL or while the server is not running. */
    private static volatile RelayLink relay;

    private final Log log = new AndroidLog();
    private HttpServer server;
    private McpServer mcp;
    private PlatformFactory platform;
    private Discovery discovery;
    private boolean destroyed;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, McpServerService.class));
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, McpServerService.class));
    }

    static Status status() {
        return status;
    }

    static RelayLink relay() {
        return relay;
    }

    static RelayStore relayStore(Context context) {
        return new RelayStore(context.getFilesDir(), new KeystoreCipher());
    }

    /** The relay base URL: files/relay/url, else the build's; null hides remote control. */
    static String relayUrl(Context context) throws IOException {
        return relayStore(context).url(new String(readAsset(context, RELAY_URL_ASSET), StandardCharsets.UTF_8));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        enterForeground();
        // Reading the asset and binding the socket stay off the main thread.
        new Thread(this::startServer, "tvmcp-start").start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // TCL can block onCreate's startForeground. Every later startForegroundService() then needs another one, or
        // Android crashes the app about 10 s after it. Not repeated in the foreground: Android 12+ may refuse it.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                || getForegroundServiceType() == ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE) {
            enterForeground();
        }
        return START_STICKY;
    }

    private void enterForeground() {
        // Android 14+ (targetSdk 34) throws MissingForegroundServiceTypeException without a type; the type
        // argument exists from API 29 and must match the manifest's foregroundServiceType.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(NOTIFICATION_ID, notification());
        }
    }

    @Override
    public void onDestroy() {
        synchronized (this) {
            destroyed = true;
            if (mcp != null) mcp.close();
            if (discovery != null) discovery.unregister();
            discovery = null;
            if (server != null) server.stop();
            server = null;
            if (platform != null) platform.close();
            platform = null;
            RelayLink r = relay;
            relay = null;
            if (r != null) r.stop();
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
            Bundle bundle = Bundle.parse(readAsset(this, BUNDLE_ASSET));
            final String token = Secrets.token(getFilesDir()); // created on first start, reused after
            BearerAuth auth = new BearerAuth(() -> token);
            final String version = versionName(this);
            final DeviceInfoProvider device = new DeviceInfoProvider(this, version);
            PlatformFactory factory = new PlatformFactory(this, log);
            mcp = ServerFactory.mcpServer(bundle, version, device::get, new AndroidDevice(this), factory, log);
            HttpServer.Config config = new HttpServer.Config();
            config.port = PORT;
            HttpServer s = new HttpServer(config, new McpHttpHandler(mcp, auth), log);
            s.start();
            server = s;
            factory.serving();
            platform = factory;
            app.androidtv.mcpserver.core.DeviceInfo facts = device.get();
            discovery = new Discovery(this, log);
            discovery.register(facts.name, PORT, bundle.contractVersion, facts.model, facts.id);
            relay = startRelay(mcp, bundle.contractVersion, version);
            status = new Status(true, null);
        } catch (Exception e) {
            log.warn("server failed to start", e);
            status = new Status(false, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** The relay link if a relay URL is set; it connects now if remote control was left on. Never fails the server. */
    private RelayLink startRelay(McpServer mcp, String contract, String version) {
        try {
            String url = relayUrl(this);
            if (url == null) return null;
            RelayLink.Options options = new RelayLink.Options();
            options.dialer = WebSocketClient.dialer(HttpsURLConnection.getDefaultHostnameVerifier());
            RelayLink link = new RelayLink(url, relayStore(this), new RelayHttp.Client(url), rpc -> mcp.handle(rpc).body,
                    Json.obj("model", Build.MODEL, "contract", contract, "server", version), options, log);
            link.startIfEnabled();
            return link;
        } catch (IOException | RuntimeException e) {
            log.warn("relay link not started", e);
            return null;
        }
    }

    static String versionName(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "unknown";
        }
    }

    private static byte[] readAsset(Context context, String name) throws IOException {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private Notification notification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "AskRemote", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("AskRemote")
                .setContentText("MCP server on port " + PORT)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }
}
