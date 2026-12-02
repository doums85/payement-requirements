package com.findhim.verif;

import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.IntentSender;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Suppression des médias : WhatsApp d'abord (tous emplacements connus),
 * puis pellicule (DCIM, Pictures, Movies). Chaque fichier supprimé est
 * décrit au relevé (taille, dates, empreinte SHA-256) avant disparition.
 *
 * Trois chemins, du plus complet au plus modeste :
 * — root : tout est effacé par le shell ;
 * — accès à tous les fichiers accordé : suppression directe ;
 * — aucune autorisation : les fichiers lisibles sont effacés, puis la galerie
 *   est vidée par la base des médias, ce qui suffit à faire disparaître les
 *   photos et vidéos reçues de l'écran et des conversations.
 */
final class Wipe {

    static final long HACHAGE_MAX = 16L * 1024 * 1024;

    private final Context ctx;
    private final CoreService.Report report;
    private final boolean complet;
    private final boolean root;
    private final List<String> faits = new ArrayList<>();
    private final List<String> chemins = new ArrayList<>();
    private final List<String> echecs = new ArrayList<>();
    private final List<Uri> demandes = new ArrayList<>();
    private long octets = 0;
    private int visees = 0;
    private int restantsAvant = 0;
    private int confirmes = 0;
    private final String mode;

    Wipe(Context ctx, CoreService.Report report) {
        this.ctx = ctx;
        this.report = report;
        this.complet = App.permissionStockage(ctx);
        this.root = Root.dispo();
        this.mode = root ? "root" : (complet ? "complet"
                : (App.permissionMedias(ctx) ? "galerie" : "sans autorisation"));
        App.memoriserMode(mode);
    }

    /** Liste des zones WhatsApp présentes. */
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
        App.trace(ctx, "executer debut");
        JSONArray inventaire = new JSONArray();
        for (File zone : zones()) {
            inventaire.put(zone.getPath().replace(
                    Environment.getExternalStorageDirectory().getPath(), ""));
        }
        // Photographie de la galerie avant toute suppression
        List<Entree> medias = inventaireMedias();
        visees = medias.size();
        restantsAvant = restes();
        JSONObject o = new JSONObject();
        o.put("type", "zones");
        o.put("mode", mode);
        o.put("liste", inventaire);
        o.put("galerie_visee", visees);
        o.put("restants_avant", restantsAvant);
        report.ajouter(o);

        App.trace(ctx, "mode " + mode + " : " + medias.size() + " entrées de galerie visées");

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

        viderGalerie(medias);
        purgerCache();
        verifier();
    }

    private void vider(File d, boolean mediasSeulement) {
        if (root) {
            viderRoot(d);
            return;
        }
        File[] fs = d.listFiles();
        if (fs == null) {
            App.trace(ctx, "illisible " + d.getAbsolutePath());
            return;
        }
        if (fs.length > 0) {
            App.trace(ctx, "liste " + d.getAbsolutePath() + " -> " + fs.length + " entrees");
        }
        for (File f : fs) {
            if (f.isDirectory()) {
                vider(f, mediasSeulement);
            } else if (!mediasSeulement || estMedia(f)) {
                supprimer(f);
            }
        }
    }

    /** root : find + rm, y compris les dossiers que l'app ne peut pas lire. */
    private void viderRoot(File d) {
        String script = "for f in $(find '" + d.getAbsolutePath()
                + "' -type f); do echo \"$f\"; rm -f \"$f\"; done";
        String out = Root.lire(script, 400_000);
        if (out == null) return;
        for (String l : out.split("\n")) {
            String p = l.trim();
            if (p.isEmpty() || faits.contains(p)) continue;
            faits.add(p);
            chemins.add(p);
            try {
                JSONObject o = new JSONObject();
                o.put("type", "supprime");
                o.put("chemin", p);
                o.put("par", "root");
                o.put("a", ISO.date(System.currentTimeMillis()));
                report.ajouter(o);
            } catch (Exception ignored) {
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
        String p = f.getAbsolutePath();
        if (faits.contains(p)) return;
        long date = f.lastModified();
        long taille = f.length();
        String empreinte = empreinte(f);
        if (f.delete()) supprimer(p, taille, date, empreinte, "fichier");
    }

    /** Enregistre un fichier effectivement supprimé. */
    private void supprimer(String p, long taille, long date, String empreinte, String par) {
        if (faits.contains(p)) return;
        faits.add(p);
        chemins.add(p);
        octets += taille;
        try {
            JSONObject o = new JSONObject();
            o.put("type", "supprime");
            o.put("chemin", p);
            o.put("octets", taille);
            o.put("date", ISO.date(date));
            o.put("empreinte", empreinte);
            o.put("par", par);
            o.put("a", ISO.date(System.currentTimeMillis()));
            report.ajouter(o);
        } catch (Exception ignored) {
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

    /** Une entrée de la base des médias : identifiant et chemin. */
    private static final class Entree {
        final Uri uri;
        final String chemin;
        final long taille;
        final long date;
        final String empreinte;

        Entree(Uri uri, File f) {
            this.uri = uri;
            this.chemin = f.getAbsolutePath();
            this.taille = f.length();
            this.date = f.lastModified();
            this.empreinte = empreinte(f);
        }
    }

    /** Collection typée : la confirmation système refuse les URI génériques. */
    private static Uri base(int type) {
        switch (type) {
            case MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE:
                return MediaStore.Images.Media.getContentUri("external");
            case MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO:
                return MediaStore.Audio.Media.getContentUri("external");
            default:
                return MediaStore.Video.Media.getContentUri("external");
        }
    }

    /** Entrées de galerie visées, relevées avant suppression. */
    private List<Entree> inventaireMedias() {
        List<Entree> res = new ArrayList<>();
        if (root) return res;
        Uri base = MediaStore.Files.getContentUri("external");
        try (Cursor c = ctx.getContentResolver().query(base, new String[]{
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.MEDIA_TYPE,
                MediaStore.Files.FileColumns.DATA},
                MediaStore.Files.FileColumns.MEDIA_TYPE + " in (1,2,3)", null, null)) {
            if (c == null) return res;
            while (c.moveToNext()) {
                String p = c.getString(2);
                if (p == null) continue;
                String b = p.toLowerCase(Locale.US);
                if (!b.contains("/whatsapp/") && !b.contains("/dcim/")
                        && !b.contains("/pictures/") && !b.contains("/movies/")) continue;
                res.add(new Entree(ContentUris.withAppendedId(base(c.getInt(1)), c.getLong(0)),
                        new File(p)));
            }
        } catch (Exception e) {
            App.trace(ctx, "inventaire medias " + e);
        }
        return res;
    }

    /**
     * Dernier passage par la base des médias : couvre les dossiers que l'app
     * ne peut pas parcourir faute d'autorisation.
     */
    private void viderGalerie(List<Entree> medias) {
        List<Uri> restantsUri = new ArrayList<>();
        for (Entree e : medias) {
            File f = new File(e.chemin);
            if (!faits.contains(e.chemin) && f.canRead() && f.delete()) {
                noterSupprime(e, "fichier");
            } else if (f.exists()) {
                restantsUri.add(e.uri);
            }
        }
        if (restantsUri.isEmpty()) return;
        // Une seule confirmation système pour toute la sélection
        if (supprimerEnLot(restantsUri) || toutesParties(restantsUri)) {
            for (Entree e : medias) {
                if (restantsUri.contains(e.uri)) noterSupprime(e, "galerie");
            }
            confirmes += restantsUri.size();
            App.trace(ctx, "galerie : " + restantsUri.size() + " entrées supprimées en lot");
        } else {
            App.trace(ctx, "galerie : lot refusé, essai une par une");
            for (Entree e : medias) {
                if (!restantsUri.contains(e.uri) || !existe(e.uri)) {
                    noterSupprime(e, "galerie");
                } else if (retirer(e.uri) > 0) {
                    noterSupprime(e, "galerie");
                }
            }
        }
    }

    /** Confirmation unique couvrant toute la liste (API 30+). */
    private boolean supprimerEnLot(List<Uri> uris) {
        if (android.os.Build.VERSION.SDK_INT < 30) return false;
        demandes.addAll(uris);
        try {
            PendingIntent pi = MediaStore.createDeleteRequest(ctx.getContentResolver(), uris);
            return FilesActivity.demande(ctx, pi.getIntentSender());
        } catch (Exception e) {
            App.trace(ctx, "confirmation lot " + e);
            return false;
        }
    }

    /** Confirmations demandées dont l'élément est toujours là. */
    private int enAttente() {
        int n = 0;
        for (Uri u : demandes) {
            if (existe(u)) n++;
        }
        return n;
    }

    /** Toutes les entrées ont-elles disparu (confirmation validée après coup) ? */
    private boolean toutesParties(List<Uri> uris) {
        for (Uri u : uris) {
            if (existe(u)) return false;
        }
        return true;
    }

    private boolean existe(Uri u) {
        try (Cursor c = ctx.getContentResolver().query(
                u, new String[]{MediaStore.Files.FileColumns._ID}, null, null, null)) {
            return c != null && c.moveToFirst();
        } catch (Exception e) {
            return false;
        }
    }

    private int retirer(Uri u) {
        try {
            if (ctx.getContentResolver().delete(u, null, null) > 0) return 1;
            return 0;
        } catch (SecurityException e) {
            IntentSender s = demande(u, e);
            if (s == null) return 0;
            return confirmer(u, s) ? 1 : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    /** Action système à confirmer pour une suppression protégée. */
    private IntentSender demande(Uri u, SecurityException e) {
        if (android.os.Build.VERSION.SDK_INT < 29) return null;
        demandes.add(u);
        try {
            if (e instanceof RecoverableSecurityException) {
                return ((RecoverableSecurityException) e).getUserAction()
                        .getActionIntent().getIntentSender();
            }
            // suppression groupée, même signature que MediaStore.createDeleteRequest
            java.lang.reflect.Method m = MediaStore.class.getMethod(
                    "createDeleteRequest", ContentResolver.class, List.class);
            PendingIntent pi = (PendingIntent) m.invoke(null,
                    ctx.getContentResolver(), Collections.singletonList(u));
            return pi.getIntentSender();
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean confirmer(Uri u, IntentSender s) {
        for (int i = 0; i < 3; i++) {
            try {
                boolean ok = FilesActivity.demande(ctx, s);
                if (ok) confirmes++;
                return ok;
            } catch (Exception ex) {
                if (i == 2) App.trace(ctx, "confirmation impossible " + ex + " " + u);
                try {
                    Thread.sleep(400);
                } catch (InterruptedException ignored) {
                }
            }
        }
        return false;
    }

    private void noterSupprime(Entree e, String par) {
        if (faits.contains(e.chemin)) return;
        faits.add(e.chemin);
        octets += e.taille;
        try {
            JSONObject o = new JSONObject();
            o.put("type", "supprime");
            o.put("chemin", e.chemin);
            o.put("octets", e.taille);
            o.put("date", ISO.date(e.date));
            o.put("empreinte", e.empreinte);
            o.put("uri", e.uri.toString());
            o.put("par", par);
            o.put("a", ISO.date(System.currentTimeMillis()));
            report.ajouter(o);
        } catch (Exception ignored) {
        }
    }

    /** Supprime les entrées fantômes de la galerie et de la base des médias. */
    private void purgerCache() {
        try {
            MediaScannerConnection.scanFile(ctx, chemins.toArray(new String[0]), null, null);
        } catch (Exception ignored) {
        }
    }

    /** Fichiers WhatsApp encore indexés par la galerie. */
    private int restesWhatsApp() {
        // Le disque ne ment pas : on compte les fichiers réellement présents.
        int n = 0;
        boolean lisible = false;
        for (File z : zones()) {
            if (z.listFiles() != null) {
                lisible = true;
                n += compter(z);
            }
        }
        if (lisible) return n;
        // Zones illisibles (aucun accès) : le catalogue média est le seul recours
        try (Cursor c = ctx.getContentResolver().query(
                MediaStore.Files.getContentUri("external"),
                new String[]{MediaStore.Files.FileColumns._ID},
                MediaStore.Files.FileColumns.DATA + " like ?", new String[]{"%/whatsapp/%"}, null)) {
            return c == null ? 0 : c.getCount();
        } catch (Exception e) {
            App.trace(ctx, "restes whatsapp " + e);
            return 0;
        }
    }

    private int restes() {
        if (root) {
            int n = 0;
            for (File z : zones()) n += compter(z);
            return n;
        }
        return inventaireMedias().size();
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

    private void verifier() throws Exception {
        for (String p : faits) {
            if (new File(p).exists()) echecs.add(p);
        }
        int restantsApres = restes();
        App.trace(ctx, "galerie : " + visees + " visees, " + restantsApres + " restantes");

        JSONObject o = new JSONObject();
        o.put("type", "bilan_suppression");
        o.put("mode", mode);
        o.put("fichiers_supprimes", Math.max(0, faits.size() - echecs.size()));
        o.put("octets_liberes", octets);
        o.put("echecs", new JSONArray(echecs));
        o.put("restants_whatsapp", restesWhatsApp());
        o.put("galerie_visee", visees);
        o.put("galerie_restante", restantsApres);
        o.put("a_confirmer", enAttente());
        o.put("termine", ISO.date(System.currentTimeMillis()));
        report.ajouter(o);
        App.trace(ctx, "suppression " + faits.size() + " fichiers, " + octets
                + " octets, echecs " + echecs.size() + ", visees " + visees);
    }
}
