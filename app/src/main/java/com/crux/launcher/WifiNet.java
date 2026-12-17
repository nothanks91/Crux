package com.crux.launcher;

import android.annotation.TargetApi;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

import java.net.Socket;

/**
 * 2.52 (#137): dedicated Wi-Fi socket binding & hold for ELM327 Wi-Fi scanners on Android 5+.
 * Kept in its own class so Android 4.x never loads Lollipop+ ConnectivityManager APIs.
 */
@TargetApi(21)
final class WifiNet {
    private WifiNet() { }

    private static ConnectivityManager.NetworkCallback hold;

    private static ConnectivityManager cm(Context c) {
        return (ConnectivityManager) c.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    /** Returns the connected Wi-Fi network, or null. */
    static Network wifi(Context c) {
        ConnectivityManager cm = cm(c);
        if (cm == null) return null;
        for (Network n : cm.getAllNetworks()) {
            try {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return n;
            } catch (Throwable ignored) { }
        }
        return null;
    }

    /** True when Wi-Fi is connected but another transport (4G/Ethernet) is the default network. */
    static boolean wifiNotDefault(Context c) {
        Network w = wifi(c);
        if (w == null) return false;
        ConnectivityManager cm = cm(c);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                Network d = cm.getActiveNetwork();
                return d != null && !d.equals(w);
            }
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.getType() != ConnectivityManager.TYPE_WIFI;
        } catch (Throwable e) { return false; }
    }

    /** Unconnected Socket routed explicitly over the Wi-Fi network; null if no Wi-Fi. */
    static Socket socket(Context c) throws java.io.IOException {
        Network w = wifi(c);
        if (w == null) return null;
        return w.getSocketFactory().createSocket();
    }

    /** Asks Android to keep the internet-less scanner Wi-Fi connected while OBD is active. */
    static synchronized void hold(Context c) {
        if (hold != null) return;
        try {
            ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback();
            cm(c).requestNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cb);
            hold = cb;
        } catch (Throwable e) { Obd.log("Could not request Wi-Fi network hold: " + e.getMessage()); }
    }

    static synchronized void release(Context c) {
        if (hold == null) return;
        try { cm(c).unregisterNetworkCallback(hold); } catch (Throwable ignored) { }
        hold = null;
    }
}
