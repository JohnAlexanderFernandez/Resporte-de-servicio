package com.procytec.reportes;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AppUpdater {
    private static final String RELEASE_URL =
            "https://api.github.com/repos/JohnAlexanderFernandez/Resporte-de-servicio/releases/latest";
    private static final long MAX_APK_SIZE = 50L * 1024 * 1024;

    interface CheckListener {
        void onUpdateAvailable(UpdateInfo update);
        void onError(Exception error);
    }

    interface DownloadListener {
        void onDownloaded(File apkFile);
        void onError(Exception error);
    }

    static final class UpdateInfo {
        final int versionCode;
        final String versionName;
        final String downloadUrl;

        UpdateInfo(int versionCode, String versionName, String downloadUrl) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.downloadUrl = downloadUrl;
        }
    }

    private AppUpdater() {
    }

    static void checkForUpdate(Context context, CheckListener listener) {
        Context appContext = context.getApplicationContext();
        Thread thread = new Thread(() -> {
            try {
                JSONObject release = requestJson(RELEASE_URL);
                int releaseVersionCode = readReleaseVersionCode(release.getString("body"));
                PackageInfo installed = appContext.getPackageManager()
                        .getPackageInfo(appContext.getPackageName(), 0);
                long installedVersionCode = getVersionCode(installed);
                if (releaseVersionCode <= installedVersionCode) {
                    return;
                }

                String versionName = release.getString("tag_name").replaceFirst("^v", "");
                String downloadUrl = findApkDownloadUrl(release.getJSONArray("assets"));
                listener.onUpdateAvailable(new UpdateInfo(
                        releaseVersionCode, versionName, downloadUrl));
            } catch (IOException | JSONException | PackageManager.NameNotFoundException
                     | NumberFormatException e) {
                listener.onError(e);
            }
        }, "procytec-update-check");
        thread.start();
    }

    static void downloadUpdate(Context context, UpdateInfo update, DownloadListener listener) {
        Context appContext = context.getApplicationContext();
        Thread thread = new Thread(() -> {
            File temporaryApk = null;
            boolean downloaded = false;
            try {
                File updateDirectory = new File(appContext.getCacheDir(), "updates");
                if (!updateDirectory.exists() && !updateDirectory.mkdirs()) {
                    throw new IOException("No se pudo preparar el almacenamiento de la actualización.");
                }
                temporaryApk = File.createTempFile("procytec-update-", ".apk", updateDirectory);
                downloadApk(update.downloadUrl, temporaryApk);
                validateApk(appContext, temporaryApk, update.versionCode);
                downloaded = true;
                listener.onDownloaded(temporaryApk);
            } catch (IOException e) {
                listener.onError(e);
            } finally {
                if (!downloaded && temporaryApk != null && temporaryApk.exists()) {
                    temporaryApk.delete();
                }
            }
        }, "procytec-update-download");
        thread.start();
    }

    private static JSONObject requestJson(String address) throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("User-Agent", "Procytec-Reportes-Android");
        try {
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub respondio con el codigo " + status + ".");
            }
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                copyStream(input, output, MAX_APK_SIZE);
                return new JSONObject(output.toString("UTF-8"));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static int readReleaseVersionCode(String releaseNotes) throws IOException {
        Matcher matcher = Pattern.compile("(?m)^versionCode=(\\d+)\\s*$").matcher(releaseNotes);
        if (!matcher.find()) {
            throw new IOException("La publicacion no incluye el numero de version.");
        }
        return Integer.parseInt(matcher.group(1));
    }

    private static String findApkDownloadUrl(JSONArray assets) throws JSONException, IOException {
        String downloadUrl = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            String name = asset.getString("name").toLowerCase(Locale.ROOT);
            if (name.endsWith(".apk")) {
                if (downloadUrl != null) {
                    throw new IOException("La publicacion contiene mas de una APK.");
                }
                downloadUrl = asset.getString("browser_download_url");
            }
        }
        if (downloadUrl == null) {
            throw new IOException("La publicacion no contiene una APK.");
        }
        return downloadUrl;
    }

    private static void downloadApk(String address, File destination) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "Procytec-Reportes-Android");
        try {
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("No se pudo descargar la APK. Codigo HTTP: " + status + ".");
            }
            long contentLength = connection.getContentLengthLong();
            if (contentLength > MAX_APK_SIZE) {
                throw new IOException("La APK supera el tamano permitido.");
            }
            try (InputStream input = connection.getInputStream();
                 OutputStream output = new FileOutputStream(destination)) {
                copyStream(input, output, MAX_APK_SIZE);
            }
            if (destination.length() == 0) {
                throw new IOException("La descarga de la APK quedo vacia.");
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void validateApk(Context context, File apkFile, int expectedVersionCode)
            throws IOException {
        PackageInfo archive = context.getPackageManager().getPackageArchiveInfo(
                apkFile.getAbsolutePath(), 0);
        if (archive == null || !context.getPackageName().equals(archive.packageName)) {
            throw new IOException("El archivo descargado no es una APK de Procytec Reportes.");
        }
        if (getVersionCode(archive) != expectedVersionCode) {
            throw new IOException("La version de la APK no coincide con la publicacion.");
        }
    }

    private static long getVersionCode(PackageInfo packageInfo) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? packageInfo.getLongVersionCode() : packageInfo.versionCode;
    }

    private static void copyStream(InputStream input, OutputStream output, long maxSize)
            throws IOException {
        byte[] buffer = new byte[8192];
        long totalBytes = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            totalBytes += count;
            if (totalBytes > maxSize) {
                throw new IOException("El archivo descargado supera el tamano permitido.");
            }
            output.write(buffer, 0, count);
        }
        output.flush();
    }
}
