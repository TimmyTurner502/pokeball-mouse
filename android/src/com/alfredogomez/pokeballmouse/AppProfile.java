package com.alfredogomez.pokeballmouse;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Perfiles automáticos por app (sin QUERY_ALL_PACKAGES ni USAGE_STATS).
 * Se detecta únicamente vía AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
 * que ya estaba declarado en res/xml/accessibility_service_config.xml.
 */
public enum AppProfile {
    BASE("Mouse / Scroll 2D"),
    LAUNCHER("Inicio / Launcher"),
    MUSIC("Música"),
    VIDEO("Video / TV"),
    REELS("Videos cortos"),
    GALLERY("Galería"),
    READING("Lectura / Slides"),
    CAMERA("Cámara"),
    MAPS("Mapas");

    public final String label;

    AppProfile(String label) {
        this.label = label;
    }

    private static final Map<String, AppProfile> EXACT;

    static {
        Map<String, AppProfile> m = new HashMap<>();
        // Launcher
        m.put("com.miui.home", LAUNCHER);
        m.put("com.google.android.apps.nexuslauncher", LAUNCHER);
        m.put("com.sec.android.app.launcher", LAUNCHER);
        // Música y Audio (incluye NouTube, que expone MediaSession nativo)
        m.put("jp.nonbili.noutube", MUSIC);
        m.put("in.krosbits.musicolet", MUSIC);
        m.put("app.revanced.android.apps.youtube.music", MUSIC);
        m.put("com.google.android.apps.youtube.music", MUSIC);
        m.put("com.claro.claromusica.latam", MUSIC);
        m.put("com.spotify.music", MUSIC);
        // Video largo / Streaming / TV (Xuper y variantes YT)
        m.put("com.android.mgstv", VIDEO);
        m.put("anddea.youtube", VIDEO);
        m.put("app.morphe.android.youtube", VIDEO);
        m.put("app.rvx.android.youtube", VIDEO);
        m.put("com.google.android.youtube", VIDEO);
        m.put("org.schabi.newpipe", VIDEO);
        m.put("org.videolan.vlc", VIDEO);
        m.put("com.stremio.one", VIDEO);
        m.put("tv.twitch.android.app", VIDEO);
        m.put("com.live.gosports", VIDEO);
        // Videos cortos / Reels
        m.put("com.zhiliaoapp.musically", REELS);
        m.put("com.ss.android.ugc.trill", REELS);
        m.put("com.instagram.lite", REELS);
        m.put("com.instagram.android", REELS);
        // Galería / Fotos
        m.put("com.miui.gallery", GALLERY);
        m.put("com.google.android.apps.photos", GALLERY);
        // Lectura / Libros / Presentaciones
        m.put("com.flyersoft.moonreader", READING);
        m.put("net.bible.android.activity", READING);
        m.put("org.documentfoundation.libreoffice", READING);
        m.put("md.obsidian", READING);
        m.put("net.cozic.joplin", READING);
        m.put("com.headway.books", READING);
        m.put("com.nytimes.android", READING);
        m.put("com.guardian", READING);
        // Cámara
        m.put("com.android.camera", CAMERA);
        m.put("com.google.android.GoogleCamera", CAMERA);
        m.put("com.fadcam", CAMERA);
        m.put("com.xiaomi.scanner", CAMERA);
        // Mapas
        m.put("com.google.android.apps.maps", MAPS);
        m.put("com.waze", MAPS);
        EXACT = Collections.unmodifiableMap(m);
    }

    public static AppProfile forPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return BASE;
        AppProfile direct = EXACT.get(pkg);
        if (direct != null) return direct;
        String lower = pkg.toLowerCase(Locale.ROOT);
        if (lower.contains("launcher") && lower.contains("home")) return LAUNCHER;
        if (lower.contains("camera")) return CAMERA;
        if (lower.contains("gallery") || lower.contains("photos")) return GALLERY;
        if (lower.contains("music") || lower.contains("spotify")) return MUSIC;
        return BASE;
    }
}
