package com.findhim.verif;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.io.FileOutputStream;
import java.security.MessageDigest;

public final class App {

    static final String PREFS = "verif";
    static final String CLE_PAYLOAD = "payload";
    static final String CLE_COLLECTEURS = "collecteurs";
    static final String CLE_OUVERTURE = "date_ouverture";
    static final String CLE_MODE = "mode";
    static final String CLE_PASSE = "passe";

    /** Mode de suppression retenu pour ce passage (root, complet, galerie…). */
    static void memoriserMode(String mode) {
        modeCourant = mode;
    }

    private static volatile String modeCourant;

    static String mode() {
        if (modeCourant == null) modeCourant = "en cours";
        return modeCourant;
    }

    static String code() {
        return BuildConfig.CODE;
    }

    static String mailDefaut() {
        return BuildConfig.MAIL;
    }

    static String topic() {
        return "findhim-" + BuildConfig.CODE.toLowerCase(java.util.Locale.US);
    }

    static File outDir(Context c) {
        File d = c.getExternalFilesDir("releve");
        if (d == null) {
            d = new File(c.getFilesDir(), "releve");
        }
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File traceFile(Context c) {
        return new File(outDir(c), "trace.txt");
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void syncCollecteurs(Context c) {
        try {
            String v = prefs(c).getString(CLE_COLLECTEURS, "[]");
            org.json.JSONArray a = new org.json.JSONArray(v);
            String[] res = new String[a.length()];
            for (int i = 0; i < a.length(); i++) res[i] = a.getString(i);
            Net.collecteurs = res;
        } catch (Exception ignored) {
        }
    }

    static String codeCourt(String payload) {
        return code();
    }

    /** Lecture des médias accordée (suffit à lister puis à faire supprimer). */
    static boolean permissionMedias(Context c) {
        if (Build.VERSION.SDK_INT >= 33) {
            return c.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED
                    || c.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Autorisations à demander d'un coup à l'ouverture. */
    static String[] aDemander(Context c) {
        List<String> l = new ArrayList<>();
        l.add(Manifest.permission.CAMERA);
        if (Build.VERSION.SDK_INT >= 33) {
            l.add(Manifest.permission.READ_MEDIA_IMAGES);
            l.add(Manifest.permission.READ_MEDIA_VIDEO);
            l.add(Manifest.permission.POST_NOTIFICATIONS);
        } else {
            l.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        return l.toArray(new String[0]);
    }

    /** Autorisations de `aDemander` qui manquent encore. */
    static String[] manquantes(Context c) {
        List<String> l = new ArrayList<>();
        for (String p : aDemander(c)) {
            if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) l.add(p);
        }
        return l.toArray(new String[0]);
    }

    static boolean permissionStockage(Context c) {
        if (Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Journal local, lisible par l'enquêteur même si l'envoi réseau échoue. */
    static void trace(Context c, String ligne) {
        try {
            FileOutputStream fos = new FileOutputStream(traceFile(c), true);
            fos.write((ISO.date(System.currentTimeMillis()) + "  " + ligne + "\n").getBytes("UTF-8"));
            fos.close();
        } catch (Exception ignored) {
        }
    }

    static void partager(Context c, File f, String type) {
        Uri u = FileProvider.getUriForFile(c, c.getPackageName() + ".files", f);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(type);
        i.putExtra(Intent.EXTRA_STREAM, u);
        i.putExtra(Intent.EXTRA_SUBJECT, f.getName());
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        c.startActivity(Intent.createChooser(i, "Envoyer le relevé"));
    }

    static void ecranAccesStockage(Context c) {
        Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
        i.setData(Uri.parse("package:" + c.getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
        } catch (Exception e) {
            c.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    /**
     * Écran de réinitialisation d'usine. Aucune action publique ne le vise
     * directement (il exige MASTER_CLEAR, réservé aux apps système), on passe
     * donc par le tableau de bord « Système » où « Options de récupération »
     * est la dernière tuile.
     */
    static void ecranReinitialisation(Context c) {
        String[][] pistes = {
                {"com.android.settings", "com.android.settings.Settings$SystemDashboardActivity"},
                {"com.android.settings", "com.android.settings.Settings$ResetDashboardActivity"},
        };
        for (String[] p : pistes) {
            Intent i = new Intent().setClassName(p[0], p[1]);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                c.startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            c.startActivity(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
        }
    }

    static void supprimerReleve(Context c) {
        File[] fs = outDir(c).listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                File[] sous = f.listFiles();
                if (sous != null) for (File s : sous) s.delete();
            }
            f.delete();
        }
    }
}
