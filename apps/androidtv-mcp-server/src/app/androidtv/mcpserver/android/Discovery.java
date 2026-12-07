package app.androidtv.mcpserver.android;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import app.androidtv.mcpserver.core.Log;
import app.androidtv.mcpserver.core.MdnsKeeper;

/**
 * Advertises the MCP endpoint on the LAN as {@code _tvmcp._tcp} with NsdManager (protocol/README.md section 4):
 * instance name = the TV's device name, SRV = the real port, TXT keys cv, name, model, id, path, auth.
 * {@link MdnsKeeper} retries failed registrations and redoes the registration when the default network changes.
 */
final class Discovery {
    static final String TYPE = "_tvmcp._tcp";

    private final NsdManager nsd;
    private final ConnectivityManager cm;
    private final Log log;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable retry;
    private final MdnsKeeper keeper;
    /** Guarded by keeper: callbacks from older listeners are ignored. */
    private NsdManager.RegistrationListener listener;
    private NsdServiceInfo info;
    private ConnectivityManager.NetworkCallback networkCallback;

    Discovery(Context context, Log log) {
        Context app = context.getApplicationContext();
        this.nsd = (NsdManager) app.getSystemService(Context.NSD_SERVICE);
        this.cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        this.log = log;
        this.keeper = new MdnsKeeper(new MdnsKeeper.Ops() {
            @Override
            public void register() {
                startRegistration();
            }

            @Override
            public void unregister() {
                stopRegistration();
            }

            @Override
            public void schedule(long delayMs) {
                handler.removeCallbacks(retry);
                handler.postDelayed(retry, delayMs);
            }

            @Override
            public void cancel() {
                handler.removeCallbacks(retry);
            }
        });
        this.retry = keeper::retry;
    }

    synchronized void register(String name, int port, String contractVersion, String model, String id) {
        if (nsd == null || info != null) return;
        NsdServiceInfo i = new NsdServiceInfo();
        i.setServiceName(name);
        i.setServiceType(TYPE);
        i.setPort(port);
        i.setAttribute("cv", contractVersion);
        i.setAttribute("name", name);
        i.setAttribute("model", model);
        i.setAttribute("id", id);
        i.setAttribute("path", "/mcp");
        i.setAttribute("auth", "bearer");
        info = i;
        keeper.start();
        watchNetwork();
    }

    synchronized void unregister() {
        if (info == null) return;
        if (networkCallback != null) {
            try {
                cm.unregisterNetworkCallback(networkCallback);
            } catch (RuntimeException e) {
                // not registered
            }
            networkCallback = null;
        }
        keeper.stop();
        info = null;
    }

    /** Reports default-network changes to the keeper. Discovery still works without it, minus the triggers. */
    private void watchNetwork() {
        if (cm == null) return;
        ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                keeper.networkAvailable(network);
            }

            @Override
            public void onLost(Network network) {
                keeper.networkLost(network);
            }
        };
        try {
            cm.registerDefaultNetworkCallback(cb);
            networkCallback = cb;
        } catch (RuntimeException e) {
            log.warn("mDNS: cannot watch network changes", e);
        }
    }

    /** Ops.register, called with the keeper's lock held. */
    private void startRegistration() {
        final int port = info.getPort();
        final NsdManager.RegistrationListener l = new NsdManager.RegistrationListener() {
            @Override
            public void onServiceRegistered(NsdServiceInfo s) {
                synchronized (keeper) {
                    if (listener != this) return;
                    log.info("mDNS: registered " + TYPE + " on port " + port);
                    keeper.registered();
                }
            }

            @Override
            public void onRegistrationFailed(NsdServiceInfo s, int error) {
                synchronized (keeper) {
                    if (listener != this) return;
                    listener = null;
                    failed("error " + error, null);
                }
            }

            @Override
            public void onServiceUnregistered(NsdServiceInfo s) {
                synchronized (keeper) {
                    if (listener == this) listener = null;
                    keeper.unregistered();
                }
            }

            @Override
            public void onUnregistrationFailed(NsdServiceInfo s, int error) {
                synchronized (keeper) {
                    log.info("mDNS: unregistration failed (" + error + ")");
                    keeper.unregisterFailed();
                }
            }
        };
        listener = l;
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l);
        } catch (RuntimeException e) {
            listener = null;
            failed(e.getClass().getSimpleName(), e);
        }
    }

    private void failed(String why, Throwable t) {
        long d = keeper.failed();
        String msg = "mDNS: registration failed (" + why + ")" + (d < 0 ? "" : ", retrying in " + d / 1000 + " s");
        if (t != null) log.warn(msg, t);
        else log.info(msg);
    }

    /** Ops.unregister, called with the keeper's lock held. */
    private void stopRegistration() {
        NsdManager.RegistrationListener l = listener;
        if (l == null) {
            keeper.unregistered(); // nothing registered (failed meanwhile): go straight on
            return;
        }
        try {
            nsd.unregisterService(l);
        } catch (RuntimeException e) {
            listener = null;
            keeper.unregistered(); // the platform no longer knows this listener: it is gone
        }
    }
}
