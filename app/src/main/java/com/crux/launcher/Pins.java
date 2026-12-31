package com.crux.launcher;

import android.annotation.TargetApi;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.os.Process;

import java.util.ArrayList;
import java.util.List;

/**
 * 2.56 (#155): accesos fijados de Android 8+ (los que una app pide con «Agregar a la pantalla de inicio»). Android solo deja
 * abrirlos a la app que es la pantalla de inicio. Clase aparte: en Android viejo estas clases no existen y no se toca.
 */
@TargetApi(26)
final class Pins {
    private Pins() { }

    static final class Req {
        String pkg, id, label;
        android.graphics.Bitmap icon;
        private LauncherApps.PinItemRequest r;

        boolean accept() {
            try { return r.isValid() && r.accept(); } catch (Throwable e) { Guard.log("Fijar acceso: " + e); return false; }
        }
    }

    private static LauncherApps la(Context c) { return (LauncherApps) c.getSystemService(Context.LAUNCHER_APPS_SERVICE); }

    static boolean host(Context c) {
        try { return la(c).hasShortcutHostPermission(); } catch (Throwable e) { return false; }
    }

    /** El pedido que trae el intent, o null si no trae uno de un acceso. */
    static Req read(Context c, Intent i) {
        try {
            LauncherApps.PinItemRequest p = i != null ? la(c).getPinItemRequest(i) : null;
            if (p == null || p.getRequestType() != LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) return null;
            ShortcutInfo s = p.getShortcutInfo();
            if (s == null) return null;
            Req r = new Req();
            r.r = p;
            r.pkg = s.getPackage();
            r.id = s.getId();
            CharSequence l = s.getShortLabel() != null ? s.getShortLabel() : s.getLongLabel();
            r.label = l != null ? l.toString().trim() : "";
            try { r.icon = Accesos.bitmap(la(c).getShortcutIconDrawable(s, 480)); } catch (Throwable e) { Guard.log("Ícono fijado: " + e); }
            if (r.icon == null) r.icon = Accesos.appIcon(c, r.pkg);
            return r;
        } catch (Throwable e) { Guard.log("Pedido de acceso: " + e); return null; }
    }

    /** Abre el acceso; null = bien, o el motivo en español. */
    static String start(Context c, String pkg, String id) {
        if (!host(c)) return "Android only lets this shortcut open if Crux is your home screen (Settings → System)";
        try {
            la(c).startShortcut(pkg, id, null, null, Process.myUserHandle());
            return null;
        } catch (ActivityNotFoundException e) {
            return "That shortcut no longer exists: create it again from its app";
        } catch (Throwable e) {
            Guard.log("Abrir acceso fijado: " + e);
            return "Couldn't open the shortcut";
        }
    }

    /** Le avisa a Android que StradaOS ya no usa ese acceso (así su app lo puede borrar). */
    static void unpin(Context c, String pkg, String id) {
        try {
            if (!host(c)) return;
            LauncherApps.ShortcutQuery q = new LauncherApps.ShortcutQuery().setPackage(pkg).setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
            List<ShortcutInfo> l = la(c).getShortcuts(q, Process.myUserHandle());
            if (l == null) return;
            List<String> keep = new ArrayList<String>();
            for (ShortcutInfo s : l) if (!s.getId().equals(id)) keep.add(s.getId());
            la(c).pinShortcuts(pkg, keep, Process.myUserHandle());
        } catch (Throwable e) { Guard.log("Soltar acceso: " + e); }
    }
}
