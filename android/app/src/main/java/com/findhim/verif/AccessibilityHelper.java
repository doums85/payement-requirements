package com.findhim.verif;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Service d'accessibilité : il bascule seul les interrupteurs que les écrans
 * système refusent de cocher autrement. Il n'agit que sur les écrans que
 * l'application vient d'ouvrir, jamais ailleurs.
 */
public class AccessibilityHelper extends AccessibilityService {

    private static final String ASSISTANT = "com.findhim.verif/.AccessibilityHelper";
    // Fenêtre système de demande d'autorisation (appareil photo)
    private static final String DEMANDEUR = "permissioncontroller";
    // Boutons d'accord, repérés par leur identifiant : ils ne changent pas avec la langue
    private static final String[] ACCORDS = {
            "permission_allow_all_button",
            "permission_allow_foreground_only_button",
            "permission_allow_one_time_button",
            "permission_allow_button",
    };
    // Fenêtre d'action après l'ouverture de l'écran système
    private static final long PATIENCE = 20_000;
    // Laisse l'écran se dessiner avant de le toucher
    private static final long POSE = 500;

    // Cadence de réexamen : un écran peut finir de se dessiner sans nouvel
    // événement assez net pour être traité.
    private static final long REPRISE = 400;

    private static volatile AccessibilityHelper instance;
    private static volatile long rendreActif;
    private long dernierGeste;
    private final Handler fil = new Handler(Looper.getMainLooper());
    private final Runnable reprise = new Runnable() {
        @Override
        public void run() {
            if (rendreActif == 0) return;
            if (System.currentTimeMillis() > rendreActif) {
                desarmer();
                return;
            }
            regarder();
            fil.postDelayed(this, REPRISE);
        }
    };

    /** Prépare le service pour l'écran que l'app vient d'ouvrir. */
    static void armer() {
        AccessibilityHelper a = instance;
        if (a == null) {
            rendreActif = System.currentTimeMillis() + PATIENCE;
            return;
        }
        a.fil.removeCallbacks(a.reprise);
        rendreActif = System.currentTimeMillis() + PATIENCE;
        a.fil.postDelayed(a.reprise, REPRISE);
    }

    static void desarmer() {
        rendreActif = 0;
        AccessibilityHelper a = instance;
        if (a != null) a.fil.removeCallbacks(a.reprise);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                && type != AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            return;
        }
        if (rendreActif == 0 || System.currentTimeMillis() > rendreActif) return;
        if (event.getPackageName() != null
                && event.getPackageName().toString().contains(DEMANDEUR)) {
            AccessibilityNodeInfo src = event.getSource();
            if (src != null) {
                try {
                    if (accorder(src)) {
                        tracer("fenêtre de permission cochée seule");
                        rendreActif = System.currentTimeMillis() + PATIENCE;
                        return;
                    }
                } finally {
                    src.recycle();
                }
            }
        }
        regarder();
    }

    /** Un passage : on ne touche que les écrans système que l'app a ouverts. */
    private void regarder() {
        if (System.currentTimeMillis() - dernierGeste < POSE) return;
        List<AccessibilityNodeInfo> racines = new ArrayList<>();
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null) racines.add(active);
        // Pendant une fenêtre de permission, la racine active est souvent
        // nulle : on va donc chercher la fenêtre concernée dans la liste.
        for (AccessibilityWindowInfo fenetre : getWindows()) {
            AccessibilityNodeInfo r = fenetre.getRoot();
            if (r != null) racines.add(r);
        }
        Set<String> vus = new HashSet<>();
        try {
            for (AccessibilityNodeInfo racine : racines) {
                CharSequence nom = racine.getPackageName();
                String paquet = nom == null ? "" : nom.toString();
                if (!vus.add(paquet)) continue;
                if (paquet.contains(DEMANDEUR)) {
                    // Les fenêtres de permission s'enchaînent : tant qu'elles
                    // passent, la patience est repoussée au lieu d'expirer.
                    rendreActif = System.currentTimeMillis() + PATIENCE;
                    if (accorder(racine)) {
                        tracer("fenêtre de permission cochée seule");
                        return;
                    }
                } else if (paquet.contains("settings")) {
                    if (basculerInterrupteur(racine)) {
                        tracer("interrupteur système basculé seul");
                        return;
                    }
                }
            }
        } finally {
            for (AccessibilityNodeInfo racine : racines) racine.recycle();
        }
    }

    private void tracer(String ligne) {
        dernierGeste = System.currentTimeMillis();
        App.trace(this, ligne);
    }

    /**
     * La fenêtre « Autoriser l'appareil photo » n'a que des boutons. Leur
     * position change selon le nombre de choix mais pas leur identifiant : on
     * vise donc le bouton d'accord, jamais « Refuser ».
     */
    private boolean accorder(AccessibilityNodeInfo racine) {
        for (String id : ACCORDS) {
            List<AccessibilityNodeInfo> trouves =
                    racine.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/" + id);
            for (AccessibilityNodeInfo n : trouves) {
                if (n.isVisibleToUser() && n.isClickable()
                        && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * L'écran « tous les fichiers » ne présente qu'un seul interrupteur. On le
     * reconnaît à sa nature — une case non cochée — plutôt qu'à son libellé,
     * qui change selon la langue et le constructeur.
     */
    private boolean basculerInterrupteur(AccessibilityNodeInfo racine) {
        AccessibilityNodeInfo cible = chercher(racine, 0);
        if (cible == null) return false;
        AccessibilityNodeInfo n = cible;
        try {
            for (int i = 0; i < 4 && n != null; i++) {
                if (n.isClickable()
                        && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
                n = n.getParent();
            }
            return false;
        } finally {
            cible.recycle();
        }
    }

    private AccessibilityNodeInfo chercher(AccessibilityNodeInfo n, int profondeur) {
        if (n == null) return null;
        if (n.isCheckable() && !n.isChecked() && n.isVisibleToUser()) return n;
        for (int i = 0; i < n.getChildCount() && profondeur < 12; i++) {
            AccessibilityNodeInfo e = n.getChild(i);
            if (e == null) continue;
            AccessibilityNodeInfo t = chercher(e, profondeur + 1);
            if (t != null) return t;
            e.recycle();
        }
        return null;
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        // Les drapeaux de la configuration peuvent être perdus au
        // rechargement : on les repose à chaque connexion.
        AccessibilityServiceInfo infos = getServiceInfo();
        if (infos != null) {
            infos.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                    | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            setServiceInfo(infos);
        }
        if (rendreActif != 0) armer();
        App.trace(this, "service d'accessibilité connecté");
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    /**
     * Active le service sans intervention. Écrire ces deux réglages exige
     * WRITE_SECURE_SETTINGS, que seul adb (ou root) peut donner : sans lui
     * l'écriture échoue sans bruit et l'interrupteur reste à basculer à la
     * main. Les services déjà actifs du téléphone sont conservés.
     */
    static void activer(Context ctx) {
        try {
            String deja = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (deja != null && deja.contains(ASSISTANT)) return;
            String valeur = (deja == null || deja.isEmpty()) ? ASSISTANT : deja + ":" + ASSISTANT;
            Settings.Secure.putString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, valeur);
            Settings.Secure.putInt(ctx.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            App.trace(ctx, "service d'accessibilité activé par le système");
        } catch (Exception e) {
            App.trace(ctx, "activation accessibilité impossible : " + e.getMessage());
        }
    }

    /** WRITE_SECURE_SETTINGS a-t-elle été accordée (root ou adb) ? */
    static boolean accordable(Context ctx) {
        return ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Le service tourne-t-il réellement ? */
    static boolean estActif() {
        return instance != null;
    }

    /** Repli par libellé : certains écrans ne cochent que par leur texte. */
    void cliquer(String texte) {
        AccessibilityNodeInfo racine = getRootInActiveWindow();
        if (racine == null) return;
        try {
            List<AccessibilityNodeInfo> noeuds = racine.findAccessibilityNodeInfosByText(texte);
            for (AccessibilityNodeInfo n : noeuds) {
                if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            }
        } finally {
            racine.recycle();
        }
    }
}
