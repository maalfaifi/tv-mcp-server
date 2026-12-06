package app.tvpilot.daemon.android;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import app.tvpilot.daemon.core.Log;

/**
 * Advertises the MCP endpoint on the LAN as {@code _tvpilot._tcp} with NsdManager (protocol/README.md section 4):
 * instance name = the TV's device name, SRV = the real port, TXT keys cv, name, model, id, path, auth.
 */
final class Discovery {
    static final String TYPE = "_tvpilot._tcp";

    private final NsdManager nsd;
    private final Log log;
    private NsdManager.RegistrationListener listener;

    Discovery(Context context, Log log) {
        this.nsd = (NsdManager) context.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        this.log = log;
    }

    synchronized void register(String name, int port, String contractVersion, String model, String id) {
        if (nsd == null || listener != null) return;
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(name);
        info.setServiceType(TYPE);
        info.setPort(port);
        info.setAttribute("cv", contractVersion);
        info.setAttribute("name", name);
        info.setAttribute("model", model);
        info.setAttribute("id", id);
        info.setAttribute("path", "/mcp");
        info.setAttribute("auth", "bearer");
        listener = new NsdManager.RegistrationListener() {
            @Override
            public void onServiceRegistered(NsdServiceInfo s) {
                log.info("mDNS: registered " + TYPE + " on port " + port);
            }

            @Override
            public void onRegistrationFailed(NsdServiceInfo s, int error) {
                log.info("mDNS: registration failed (" + error + ")");
            }

            @Override
            public void onServiceUnregistered(NsdServiceInfo s) {}

            @Override
            public void onUnregistrationFailed(NsdServiceInfo s, int error) {}
        };
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (RuntimeException e) {
            listener = null;
            log.warn("mDNS registration failed", e);
        }
    }

    synchronized void unregister() {
        if (listener == null) return;
        try {
            nsd.unregisterService(listener);
        } catch (RuntimeException e) {
            // already gone
        }
        listener = null;
    }
}
