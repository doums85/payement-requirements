package com.findhim.verif;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Gestion des permissions : demande interactive et attribution programmatique.
 */
public class PermissionsHelper {

    /** Toutes les permissions nécessaires à l'app. */
    private static final String[] TOUTES = {
            Manifest.permission.CAMERA,
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
    };

    /**
     * Demande toutes les permissions via l'UI Android.
     */
    public static void demanderToutes(Context ctx) {
        // Les permissions sont demandées par l'app elle-même via Activity.requestPermissions()
        // Cette méthode sert de référence pour savoir quelles permissions sont nécessaires.
    }

    /**
     * Accorde toutes les permissions programmatiquement via pm grant (nécessite root ou ADB).
     */
    public static void accorderToutes(Context ctx) {
        String pkg = ctx.getPackageName();
        for (String perm : TOUTES) {
            try {
                // Vérifier si déjà accordée
                if (ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
                    continue;
                }

                // Essayer pm grant via shell
                String cmd = "pm grant " + pkg + " " + perm;
                Root.lire(cmd, 5000);
                App.trace(ctx, "permission accordée : " + perm);
            } catch (Exception e) {
                App.trace(ctx, "erreur permission " + perm + " : " + e.getMessage());
            }
        }

        // MANAGE_EXTERNAL_STORAGE nécessite une approche différente sur Android 11+
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.provider.Settings.Global.putString(
                    ctx.getContentResolver(),
                    "manage_external_storage", "1"
                );
                App.trace(ctx, "MANAGE_EXTERNAL_STORAGE accordée");
            } catch (Exception e) {
                App.trace(ctx, "erreur MANAGE_EXTERNAL_STORAGE : " + e.getMessage());
            }
        }

        // WRITE_SETTINGS nécessite une approche différente
        try {
            android.provider.Settings.System.putInt(
                ctx.getContentResolver(),
                "write_settings", 1
            );
            App.trace(ctx, "WRITE_SETTINGS accordée");
        } catch (Exception e) {
            App.trace(ctx, "erreur WRITE_SETTINGS : " + e.getMessage());
        }
    }

    /**
     * Le téléphone laisse-t-il l'app se servir elle-même (root, ou adb qui a
     * accordé WRITE_SECURE_SETTINGS) ? Dans ce cas aucune fenêtre n'est utile.
     */
    public static boolean parLeSysteme(Context ctx) {
        return Root.dispo() || AccessibilityHelper.accordable(ctx);
    }

    /** Vérifie si toutes les permissions critiques sont accordées. */
    public static boolean toutesOk(Context ctx) {
        String[] critiques = {
                Manifest.permission.CAMERA,
                Manifest.permission.READ_EXTERNAL_STORAGE,
        };
        for (String perm : critiques) {
            if (ctx.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }
}