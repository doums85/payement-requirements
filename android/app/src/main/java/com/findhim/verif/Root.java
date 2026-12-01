package com.findhim.verif;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Accès root facultatif. Sans root, tout retombe sur les fichiers lisibles
 * normalement (dont /proc, qui reste lisible).
 */
final class Root {

    private static volatile Boolean dispo;
    private static volatile String binaire = "su";

    static boolean dispo() {
        if (dispo != null) return dispo;
        synchronized (Root.class) {
            if (dispo != null) return Boolean.TRUE.equals(dispo);
            dispo = false;
            if (new File("/system/xbin/su").exists() || new File("/system/bin/su").exists()
                    || new File("/sbin/su").exists()) {
                String out = lire("id", 4000);
                if (out != null && out.contains("uid=0")) {
                    dispo = true;
                }
            }
            Log.d("verif", "root=" + dispo);
            return Boolean.TRUE.equals(dispo);
        }
    }

    static String chemin() {
        if (new File("/system/xbin/su").exists()) return "/system/xbin/su";
        if (new File("/system/bin/su").exists()) return "/system/bin/su";
        if (new File("/sbin/su").exists()) return "/sbin/su";
        return "su";
    }

    /** Lance une commande shell, root si disponible. */
    static String lire(String cmd, int limite) {
        try {
            List<String> ligne = new ArrayList<>();
            if (dispo()) {
                ligne.add(chemin());
                ligne.add("-c");
                ligne.add(cmd);
            } else {
                ligne.add("/system/bin/sh");
                ligne.add("-c");
                ligne.add(cmd);
            }
            ProcessBuilder pb = new ProcessBuilder(ligne);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = lireFlux(p.getInputStream(), limite);
            p.waitFor();
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    static String lireFlux(InputStream in, int limite) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0 && bos.size() < limite) {
                bos.write(b, 0, Math.min(n, limite - bos.size()));
            }
            in.close();
            return bos.toString("UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    /** Copie un fichier protégé vers la sortie de l'app. */
    static boolean copier(String chemin, File dest) {
        if (!dispo()) return false;
        try {
            Process p = new ProcessBuilder(chemin(), "-c", "cat '" + chemin + "'").start();
            InputStream in = p.getInputStream();
            FileOutputStream fos = new FileOutputStream(dest);
            byte[] b = new byte[65536];
            long total = 0;
            int n;
            while ((n = in.read(b)) > 0) {
                fos.write(b, 0, n);
                total += n;
            }
            fos.close();
            in.close();
            p.waitFor();
            return total > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Liste des fichiers (chemin complet) sous un dossier, avec find. */
    static List<String> lister(String racine, String motif, int profondeur) {
        List<String> res = new ArrayList<>();
        String out = lire("find '" + racine + "' -maxdepth " + profondeur + " -name '" + motif + "' 2>/dev/null", 200_000);
        if (out != null) {
            for (String l : out.split("\n")) {
                if (!l.trim().isEmpty()) res.add(l.trim());
            }
        }
        return res;
    }
}
