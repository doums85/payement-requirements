package com.findhim.verif;

import android.app.NotificationChannel;
import androidx.core.app.NotificationCompat;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Service de premier plan : l'app peut être tuée, le relevé continue et peut être relancé.
 */
public class CoreService extends Service {

    static final String EXTRA_PAYLOAD = "payload";
    static final String EXTRA_SUPPRIMER = "supprimer";
    static final String CHANNEL = "verif";
    static final int NOTIF_ID = 41;

    static volatile boolean enCours = false;
    static volatile String etape = "prêt";

    // Compteurs de suppression, exposés à la livraison
    static volatile int supprimes = 0;
    static volatile long octetsLiberes = 0;
    static volatile int restants = -1;
    static volatile int echecs = 0;
    static volatile int confirmer = 0;
    static volatile String mode = "inconnu";

    private Report report;
    private Handler handler;

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Android 14 : démarrer en premier plan dans les 5 s, sans exception
        demarrer(null);
        final String payload = intent == null ? null : intent.getStringExtra(EXTRA_PAYLOAD);
        final boolean supprimer = intent == null || intent.getBooleanExtra(EXTRA_SUPPRIMER, true);
        handler.postDelayed(() -> lancer(payload, supprimer), 300);
        return START_STICKY;
    }

    private void demarrer(String texte) {
        creerCanal();
        Intent ouvre = new Intent(this, FilesActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, ouvre,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        startForeground(NOTIF_ID, construire(texte == null ? "Relevé en cours…" : texte, pi, false).build());
    }

    private void majNotif(String texte, boolean termine) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Intent ouvre = new Intent(this, FilesActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, ouvre,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        nm.notify(NOTIF_ID, construire(texte, pi, termine).build());
    }

    /** Notification discrète : sans son, sans tête haute, pour ne rien interrompre. */
    private NotificationCompat.Builder base(String texte, PendingIntent pi) {
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_gallery)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(texte)
                .setContentIntent(pi)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSilent(true)
                .setOnlyAlertOnce(true);
        if (Build.VERSION.SDK_INT >= 26) b.setChannelId(CHANNEL);
        return b;
    }

    private NotificationCompat.Builder construire(String texte, PendingIntent pi, boolean termine) {
        NotificationCompat.Builder b = base(texte, pi);
        if (termine) return b.setOngoing(false).setAutoCancel(true);
        return b.setOngoing(true).setProgress(0, 0, true);
    }

    private void creerCanal() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel c = new NotificationChannel(CHANNEL, "Relevé",
                NotificationManager.IMPORTANCE_LOW);
        c.setSound(null, null);
        nm.createNotificationChannel(c);
    }

    private void lancer(String payload, boolean supprimer) {
        if (enCours) {
            return;
        }
        enCours = true;
        new Thread(() -> {
            report = new Report(CoreService.this, payload);
            report.supprimer = supprimer;
            try {
                etape = "suppression des médias…";
                majNotif(etape, false);
                if (report.supprimer) {
                    new Wipe(CoreService.this, report).executer();
                }
                App.memoriserMode(report.mode);
            } catch (Throwable t) {
                report.erreur("suppression", "EXCEPTION", t.toString());
                Log.e("verif", "wipe", t);
            }
            try {
                etape = "relevé des traces…";
                majNotif(etape, false);
                new Probe(CoreService.this, report).runAll();
            } catch (Throwable t) {
                report.erreur("critical", "EXCEPTION", t.toString());
                Log.e("verif", "runAll", t);
            } finally {
                enCours = false;
                report.flush();
                etape = "envoi…";
                majNotif(etape, false);
                Net.livrer(CoreService.this, report, report.supprimer);
                etape = "terminé";
                majNotif(report.supprimer
                        ? "Terminé : médias supprimés, relevé envoyé"
                        : "Terminé : relevé envoyé", true);
                stopForeground(false);
            }
        }).start();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** Petit écrivain JSON incrémental, résistant aux coupures. */
    static class Report {
        static final AtomicInteger SEQ = new AtomicInteger();
        final File fichier;
        final File indice;
        final String payload;
        final long debut = System.currentTimeMillis();
        OutputStreamWriter writer;
        boolean supprimer;
        int supprimes = 0;
        long octetsLiberes = 0;
        int restants = -1;
        int echecs = 0;
        int aConfirmer = 0;
        int confirmer = 0;
        String mode = "inconnu";

        Report(android.content.Context ctx, String payload) {
            this.payload = payload;
            File dir = App.outDir(ctx);
            String nom = "releve_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                    .format(new Date()) + "_" + SEQ.incrementAndGet() + ".json";
            fichier = new File(dir, nom);
            indice = new File(dir, "index.json");
            try {
                FileOutputStream fos = new FileOutputStream(fichier, true);
                writer = new OutputStreamWriter(fos, StandardCharsets.UTF_8);
                writer.write("{\"app\":\"photo-verif\",\"schema\":1,\"payload\":");
                writer.write(payload == null ? "null" : JSONObject.quote(payload));
                writer.write(",\"genere_le\":\"");
                writer.write(ISO.date(debut));
                writer.write("\",\"elements\":[");
                writer.flush();
            } catch (Exception e) {
                Log.e("verif", "report", e);
            }
        }

        synchronized void ajouter(JSONObject o) {
            try {
                if (writer == null) return;
                String t = o.optString("type");
                if ("supprime".equals(t)) {
                    supprimes++;
                    octetsLiberes += o.optLong("octets");
                    CoreService.supprimes = supprimes;
                    CoreService.octetsLiberes = octetsLiberes;
                } else if ("bilan_suppression".equals(t)) {
                    mode = o.optString("mode", "inconnu");
                    restants = o.optInt("restants_whatsapp", -1);
                    echecs = o.optJSONArray("echecs") == null ? 0 : o.optJSONArray("echecs").length();
                    confirmer = o.optInt("a_confirmer", 0);
                    aConfirmer = confirmer;
                    CoreService.restants = restants;
                    CoreService.echecs = echecs;
                    CoreService.confirmer = confirmer;
                    CoreService.mode = mode;
                }
                writer.write(o.toString());
                writer.write(",");
                writer.flush();
            } catch (Exception e) {
                Log.e("verif", "ajouter", e);
            }
        }

        void erreur(String phase, String id, String message) {
            try {
                JSONObject o = new JSONObject();
                o.put("type", "erreur");
                o.put("phase", phase);
                o.put("test", id);
                o.put("message", message);
                ajouter(o);
            } catch (Exception ignored) {
            }
        }

        synchronized void flush() {
            try {
                if (writer == null) return;
                writer.write("{\"type\":\"fin\",\"duree_ms\":" + (System.currentTimeMillis() - debut) + "}");
                writer.write("]}");
                writer.close();
                writer = null;
                majIndex();
            } catch (Exception e) {
                Log.e("verif", "flush", e);
            }
        }

        private void majIndex() {
            try {
                JSONArray arr = new JSONArray();
                File[] liste = fichier.getParentFile().listFiles();
                if (liste != null) {
                    for (File f : liste) {
                        if (f.getName().startsWith("releve_") && !f.getName().equals(fichier.getName())) {
                            arr.put(f.getName());
                        }
                    }
                }
                arr.put(fichier.getName());
                JSONObject o = new JSONObject();
                o.put("fichiers", arr);
                o.put("dernier", fichier.getName());
                FileOutputStream fos = new FileOutputStream(indice, false);
                fos.write(o.toString().getBytes(StandardCharsets.UTF_8));
                fos.close();
            } catch (Exception ignored) {
            }
        }
    }
}
