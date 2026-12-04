package com.findhim.verif;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.TotalCaptureResult;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Capture de photos avec la caméra avant (selfie) et arrière.
 * Utilise l'API Camera2 pour un contrôle précis.
 */
public class CameraCapture {

    private final Context ctx;
    private final CoreService.Report report;
    private final File sortie;
    // Les rappels camera2 arrivent sur un fil qui possede un looper ; le
    // relevé tourne sur un fil nu : on les renvoie explicitement au principal.
    private final Handler fil = new Handler(Looper.getMainLooper());

    public CameraCapture(Context ctx, CoreService.Report report, File sortie) {
        this.ctx = ctx;
        this.report = report;
        this.sortie = sortie;
    }

    /** Capture les deux photos et les ajoute au rapport. */
    public void capturer() throws Exception {
        CameraManager manager = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) return;

        String[] ids = manager.getCameraIdList();
        if (ids.length == 0) return;

        // Trouver les caméras avant et arrière
        String idArriere = null;
        String idAvant = null;

        for (String id : ids) {
            CameraCharacteristics chars = manager.getCameraCharacteristics(id);
            Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
            if (facing != null) {
                if (facing == CameraCharacteristics.LENS_FACING_BACK && idArriere == null) {
                    idArriere = id;
                } else if (facing == CameraCharacteristics.LENS_FACING_FRONT && idAvant == null) {
                    idAvant = id;
                }
            }
        }

        // Si pas de caméra avant, utiliser la première disponible
        if (idArriere == null) idArriere = ids[0];
        if (idAvant == null && ids.length > 1) idAvant = ids[1];

        // Capturer photo arrière
        File photoArriere = new File(sortie, "photo_arriere_" + System.currentTimeMillis() + ".jpg");
        capturerPhoto(manager, idArriere, photoArriere, "arriere");

        // Capturer selfie (si caméra avant disponible)
        if (idAvant != null && !idAvant.equals(idArriere)) {
            File photoAvant = new File(sortie, "selfie_" + System.currentTimeMillis() + ".jpg");
            capturerPhoto(manager, idAvant, photoAvant, "avant");
        } else {
            // Pas de caméra avant : prendre une autre photo avec l'arrière
            File photo2 = new File(sortie, "photo_2_" + System.currentTimeMillis() + ".jpg");
            capturerPhoto(manager, idArriere, photo2, "arriere_2");
        }
    }

    private void capturerPhoto(CameraManager manager, String cameraId, File sortie, String type) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        final byte[][] dataHolder = new byte[1][];

        try {
            // Créer ImageReader pour recevoir l'image
            ImageReader reader = ImageReader.newInstance(1920, 1080, ImageFormat.JPEG, 2);
            reader.setOnImageAvailableListener(reader2 -> {
                Image img = reader2.acquireLatestImage();
                if (img != null) {
                    ByteBuffer buffer = img.getPlanes()[0].getBuffer();
                    byte[] bytes = new byte[buffer.remaining()];
                    buffer.get(bytes);
                    dataHolder[0] = bytes;
                    img.close();
                }
                latch.countDown();
            }, fil);

            // Ouvrir la caméra
            final CameraDevice[] cameraHolder = new CameraDevice[1];
            CountDownLatch openLatch = new CountDownLatch(1);
            final boolean[] opened = {false};

            manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice device) {
                    cameraHolder[0] = device;
                    opened[0] = true;
                    openLatch.countDown();
                }

                @Override
                public void onClosed(CameraDevice device) {
                    openLatch.countDown();
                }

                @Override
                public void onError(CameraDevice device, int error) {
                    openLatch.countDown();
                }

                @Override
                public void onDisconnected(CameraDevice device) {
                    openLatch.countDown();
                }
            }, fil);

            if (!openLatch.await(5, TimeUnit.SECONDS)) return;
            CameraDevice camera = cameraHolder[0];
            if (camera == null || !opened[0]) return;

            try {
                // Créer session de capture
                final CameraCaptureSession[] sessionHolder = new CameraCaptureSession[1];
                CountDownLatch sessionLatch = new CountDownLatch(1);
                final boolean[] sessionReady = {false};

                camera.createCaptureSession(java.util.Arrays.asList(reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession s) {
                            sessionHolder[0] = s;
                            sessionReady[0] = true;
                            sessionLatch.countDown();
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession s) {
                            sessionLatch.countDown();
                        }
                    }, fil);

                if (!sessionLatch.await(5, TimeUnit.SECONDS)) return;
                CameraCaptureSession session = sessionHolder[0];
                if (session == null || !sessionReady[0]) return;

                try {
                    // Préparer la capture
                    CaptureRequest.Builder builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                    builder.addTarget(reader.getSurface());
                    builder.set(CaptureRequest.JPEG_QUALITY, (byte) 95);

                    // Capturer
                    session.capture(builder.build(), new CameraCaptureSession.CaptureCallback() {
                        @Override
                        public void onCaptureCompleted(CameraCaptureSession session, CaptureRequest request, TotalCaptureResult result) {
                            latch.countDown();
                        }
                    }, fil);

                    if (!latch.await(10, TimeUnit.SECONDS)) return;

                    // Sauvegarder l'image
                    if (dataHolder[0] != null) {
                        FileOutputStream fos = new FileOutputStream(sortie);
                        fos.write(dataHolder[0]);
                        fos.close();

                        // Ajouter au rapport
                        JSONObject o = new JSONObject();
                        o.put("type", "photo");
                        o.put("caméra", type);
                        o.put("chemin", sortie.getAbsolutePath());
                        o.put("taille", dataHolder[0].length);
                        o.put("date", ISO.date(System.currentTimeMillis()));
                        report.ajouter(o);

                        App.trace(ctx, "photo capturée : " + type + " (" + dataHolder[0].length + " octets)");
                    }
                } finally {
                    session.close();
                }
            } finally {
                camera.close();
            }
        } catch (Exception e) {
            App.trace(ctx, "erreur capture photo : " + e.getMessage());
            throw e;
        }
    }

    /** Vérifie si la permission caméra est accordée. */
    public static boolean permissionOk(Context ctx) {
        if (Build.VERSION.SDK_INT >= 23) {
            return ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }
}