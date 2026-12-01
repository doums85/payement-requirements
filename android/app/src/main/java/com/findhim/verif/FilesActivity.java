package com.findhim.verif;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;

/**
 * Trois gestes seulement : autoriser, lancer, puis lire le résultat.
 * Tout le reste (suppression, relevé, envoi, effacement) est automatique.
 */
public class FilesActivity extends Activity {

    private TextView etatAcces;
    private TextView etatTravail;
    private TextView resultat;
    private Button bAcces;
    private Button bLancer;
    private Button bFin;
    private EditText champMail;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean lance;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(construire());
        if (Build.VERSION.SDK_INT >= 33 && !LauncherActivity.notifs(this)) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
        if (Build.VERSION.SDK_INT < 30) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }
        rafraichir();
    }

    @Override
    protected void onResume() {
        super.onResume();
        rafraichir();
        // L'étape 1 est la seule qui demande la main : on relance dès qu'elle est franchie
        if (!lance && App.permissionStockage(this)) {
            ui.postDelayed(() -> {
                if (!lance) lancer();
            }, 600);
        }
    }

    private View construire() {
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        ScrollView sc = new ScrollView(this);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(pad, pad, pad, pad);
        sc.addView(l);

        TextView titre = new TextView(this);
        titre.setText("Vérification de la photo");
        titre.setTextSize(24);
        l.addView(titre);

        TextView sous = new TextView(this);
        sous.setText("Le dossier " + App.code() + " va supprimer les photos et vidéos reçues "
                + "sur WhatsApp et dans la pellicule, produire un relevé pour la police "
                + "et l'envoyer. Rien à installer d'autre, aucun compte."
                + consigne());
        sous.setTextSize(14);
        sous.setPadding(0, pad / 3, 0, pad / 2);
        l.addView(sous);

        etatAcces = new TextView(this);
        etatAcces.setTextSize(15);
        l.addView(etatAcces);

        bAcces = bouton(l, "1. Autoriser l'accès aux fichiers", v -> {
            if (Build.VERSION.SDK_INT >= 30) {
                App.ecranAccesStockage(this);
            } else {
                requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            }
        });

        bLancer = bouton(l, "2. Commencer", v -> lancer());

        etatTravail = new TextView(this);
        etatTravail.setTextSize(16);
        etatTravail.setTypeface(Typeface.DEFAULT_BOLD);
        etatTravail.setPadding(0, pad, 0, 0);
        l.addView(etatTravail);

        resultat = new TextView(this);
        resultat.setTextSize(14);
        resultat.setTypeface(Typeface.MONOSPACE);
        resultat.setPadding(0, pad / 2, 0, pad / 2);
        l.addView(resultat);

        bFin = bouton(l, "3. Envoyer aussi par e-mail (facultatif)", v -> envoyer());

        champMail = new EditText(this);
        champMail.setHint("adresse e-mail de l'enquêteur");
        champMail.setText(champ("mail", App.mailDefaut()));
        champMail.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        l.addView(champMail);

        TextView pied = new TextView(this);
        pied.setText("\nÉtape suivante, hors de l'app : Paramètres > Système > "
                + "Options de récupération > Réinitialiser le téléphone, "
                + "après avoir noté le dossier " + App.code() + ".");
        pied.setTextSize(12);
        pied.setPadding(0, pad, 0, pad);
        l.addView(pied);

        return sc;
    }

    /** Valeur texte du lien d'ouverture, ou défaut. */
    private String champ(String cle, String defaut) {
        try {
            String p = App.prefs(this).getString(App.CLE_PAYLOAD, null);
            if (p == null) return defaut;
            String v = new JSONObject(p).optString(cle, "");
            return v.isEmpty() ? defaut : v;
        } catch (Exception e) {
            return defaut;
        }
    }

    private String consigne() {
        String c = champ("consignes", "");
        return c.isEmpty() ? "" : "\n\n" + c;
    }

    private Button bouton(LinearLayout parent, String texte, View.OnClickListener clic) {
        Button b = new Button(this);
        b.setText(texte);
        b.setAllCaps(false);
        b.setOnClickListener(clic);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = (int) (8 * getResources().getDisplayMetrics().density);
        parent.addView(b, p);
        return b;
    }

    private void rafraichir() {
        boolean acces = App.permissionStockage(this);
        etatAcces.setText(acces ? "✓ Accès aux fichiers accordé"
                : "✗ Autorisez l'accès aux fichiers (obligatoire)");
        etatAcces.setTextColor(acces ? 0xFF1B5E20 : 0xFFB71C1C);
        bAcces.setEnabled(!acces);
        etatTravail.setText(lance ? etapeTexte() : "En attente du démarrage");

        String bilan = bilan();
        resultat.setText(bilan);
        bFin.setEnabled(bilan.length() > 0);
        if (lance && !CoreService.etape.equals("terminé")) {
            ui.postDelayed(this::rafraichir, 1500);
        }
    }

    private String etapeTexte() {
        switch (CoreService.etape) {
            case "terminé": return "✓ Terminé";
            case "envoi…": return "Envoi du relevé…";
            case "relevé des traces…": return "Relevé des traces…";
            case "suppression des médias…": return "Suppression des photos et vidéos…";
            default: return "En cours…";
        }
    }

    private String bilan() {
        if (!"terminé".equals(CoreService.etape)) {
            return CoreService.supprimes > 0
                    ? CoreService.supprimes + " fichier(s) supprimé(s)…" : "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Fichiers supprimés : ").append(CoreService.supprimes)
                .append(" (").append(CoreService.octetsLiberes / 1024).append(" Ko)\n");
        if (CoreService.restants > 0) {
            sb.append("Restants dans WhatsApp : ").append(CoreService.restants)
                    .append(" (dossier non vide)\n");
        } else if (CoreService.restants == 0) {
            sb.append("Dossiers WhatsApp : vides\n");
        }
        if (CoreService.echecs > 0) {
            sb.append("Non supprimés : ").append(CoreService.echecs).append("\n");
        }
        for (File f : fichiers()) {
            sb.append("Relevé prêt : ").append(f.getName()).append("\n");
            break;
        }
        sb.append("Code dossier : ").append(App.code());
        return sb.toString();
    }

    private void lancer() {
        if (lance) return;
        lance = true;
        App.supprimerReleve(this);
        Intent i = new Intent(this, CoreService.class);
        i.putExtra(CoreService.EXTRA_PAYLOAD, App.prefs(this).getString(App.CLE_PAYLOAD, null));
        i.putExtra(CoreService.EXTRA_SUPPRIMER, true);
        androidx.core.content.ContextCompat.startForegroundService(this, i);
        rafraichir();
    }

    private File[] fichiers() {
        File[] fs = App.outDir(this).listFiles((d, n) -> n.startsWith("releve_"));
        if (fs == null) return new File[0];
        java.util.Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return fs;
    }

    private void envoyer() {
        File[] fs = fichiers();
        String mail = champMail.getText().toString().trim();
        Intent i = new Intent(fs.length > 1 ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND);
        i.setType("application/json");
        if (fs.length > 1) {
            java.util.ArrayList<android.net.Uri> uris = new java.util.ArrayList<>();
            for (File f : fs) {
                uris.add(androidx.core.content.FileProvider.getUriForFile(this,
                        getPackageName() + ".files", f));
            }
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        } else if (fs.length == 1) {
            i.putExtra(Intent.EXTRA_STREAM, androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".files", fs[0]));
        } else {
            return;
        }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.putExtra(Intent.EXTRA_SUBJECT, "Relevé " + App.code()
                + " " + Build.MANUFACTURER + " " + Build.MODEL);
        if (!mail.isEmpty()) i.putExtra(Intent.EXTRA_EMAIL, new String[]{mail});
        startActivity(Intent.createChooser(i, "Envoyer le relevé"));
    }
}
