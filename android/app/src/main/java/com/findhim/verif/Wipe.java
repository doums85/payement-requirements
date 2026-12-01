package com.findhim.verif;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Suppression des médias : WhatsApp d'abord (tous emplacements connus),
 * puis pellicule (DCIM, Pictures, Movies). Chaque fichier supprimé est
 * décrit au relevé (taille, dates, empreinte SHA-256) avant disparition.
 */
final class Wipe {

    static final long HACHAGE_MAX = 16L * 1024 * 1024;

    private final Context ctx;
    private final CoreService.Report report;
    private final List<File> supprimes = new ArrayList<>();
    private final List<String> echecs = new ArrayList<>();
    private long octets = 0;

    Wipe(Context ctx, CoreService.Report report) {
        this.ctx = ctx;
        this.report = report;
    }

    /** Liste des zones WhatsApp présentes, avec leur nombre de fichiers. */
    static List<File> zones() {
        List<File> zones = new ArrayList<>();
        File ext = Environment.getExternalStorageDirectory();
        String[] bases = {
                "WhatsApp/Media",
                "Android/media/com.whatsapp/WhatsApp/Media",
                "Android/media/com.whatsapp.w4b/WhatsApp Business/Media",
                "Download/WhatsApp",
        };
        for (String b : bases) {
            File f = new File(ext, b);
            if (f.isDirectory()) zones.add(f);
        }
        return zones;
    }

    void executer() throws Exception {
        JSONArray inventaire = new JSONArray();
        for (File zone : zones()) {
            inventaire.put(zone.getPath().replace(
                    Environment.getExternalStorageDirectory().getPath(), ""));
        }
        JSONObject o = new JSONObject();
        o.put("type", "zones");
        o.put("liste", inventaire);
        report.ajouter(o);

        for (File zone : zones()) {
            vider(zone, false);
        }
        for (String nom : new String[]{Environment.DIRECTORY_DCIM,
                Environment.DIRECTORY_PICTURES, Environment.DIRECTORY_MOVIES}) {
            File d = Environment.getExternalStoragePublicDirectory(nom);
            if (d.isDirectory()) vider(d, true);
        }
        for (File zone : zones()) {
            vider(zone, false);
        }
        purgerCache();
        verifier();
    }

    private void vider(File d, boolean mediasSeulement) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        Arrays.sort(fs, (a, b) -> {
            boolean da = a.isDirectory();
            boolean db = b.isDirectory();
            return da == db ? a.getName().compareTo(b.getName()) : (da ? -1 : 1);
        });
        for (File f : fs) {
            if (f.isDirectory()) {
                vider(f, mediasSeulement);
            } else if (!mediasSeulement || estMedia(f)) {
                supprimer(f);
            }
        }
    }

    private static boolean estMedia(File f) {
        String n = f.getName().toLowerCase(Locale.US);
        String[] ext = {".jpg", ".jpeg", ".png", ".webp", ".heic", ".heif", ".gif",
                ".bmp", ".mp4", ".mov", ".3gp", ".mkv", ".webm", ".avi", ".m4v",
                ".mp3", ".m4a", ".opus", ".ogg", ".wav", ".amr"};
        for (String e : ext) {
            if (n.endsWith(e)) return true;
        }
        return false;
    }

    private void supprimer(File f) {
        long taille = f.length();
        long date = f.lastModified();
        String empreinte = empreinte(f);
        if (f.delete()) {
            supprimes.add(f);
            octets += taille;
            try {
                JSONObject o = new JSONObject();
                o.put("type", "supprime");
                o.put("chemin", f.getAbsolutePath());
                o.put("octets", taille);
                o.put("date", ISO.date(date));
                o.put("empreinte", empreinte);
                o.put("a", ISO.date(System.currentTimeMillis()));
                report.ajouter(o);
            } catch (Exception ignored) {
            }
        } else {
            echecs.add(f.getAbsolutePath());
            App.trace(ctx, "echec suppression " + f.getAbsolutePath());
        }
    }

    private static String empreinte(File f) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            FileInputStream in = new FileInputStream(f);
            byte[] b = new byte[65536];
            long lu = 0;
            int n;
            while ((n = in.read(b)) > 0 && lu < HACHAGE_MAX) {
                md.update(b, 0, n);
                lu += n;
            }
            in.close();
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** Supprime les entrées fantômes de la galerie et de la base des médias. */
    private void purgerCache() {
        try {
            String[] chemins = new String[supprimes.size()];
            for (int i = 0; i < supprimes.size(); i++) chemins[i] = supprimes.get(i).getPath();
            MediaScannerConnection.scanFile(ctx, chemins, null, null);
        } catch (Exception ignored) {
        }
    }

    private void verifier() throws Exception {
        int restants = 0;
        for (File zone : zones()) restants += compter(zone);
        JSONObject o = new JSONObject();
        o.put("type", "bilan_suppression");
        o.put("fichiers_supprimes", supprimes.size());
        o.put("octets_liberes", octets);
        o.put("echecs", new JSONArray(echecs));
        o.put("restants_whatsapp", restants);
        o.put("termine", ISO.date(System.currentTimeMillis()));
        report.ajouter(o);
        App.trace(ctx, "suppression " + supprimes.size() + " fichiers, " + octets
                + " octets, restants " + restants + ", echecs " + echecs.size());
    }

    private static int compter(File d) {
        File[] fs = d.listFiles();
        if (fs == null) return 0;
        int n = 0;
        for (File f : fs) {
            if (f.isDirectory()) n += compter(f);
            else n++;
        }
        return n;
    }
}
