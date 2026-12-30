package com.procytec.reportes;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import androidx.core.content.FileProvider;
import androidx.exifinterface.media.ExifInterface;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {
    private static final int CREATE_PDF = 101;
    private static final int CAPTURE_EVIDENCE = 102;
    private static final int TEMPLATE_RENDER_SCALE = 2;
    private static final float TEMPLATE_SCALE = 0.9948f;
    private static final float TEMPLATE_VERTICAL_SCALE = 0.932f;
    private static final float TEMPLATE_LEFT_MARGIN = 45.3543f;
    private static final float TEMPLATE_TOP_MARGIN = 25.5118f;
    private static final float TEMPLATE_PRINT_LEFT = 8.5f;
    private static final float TEMPLATE_SIGNATURE_TOP = 363.5f;
    private static final float TEMPLATE_SIGNATURE_HEIGHT = 30;
    private static final String PREFERENCES = "reportes_tecnicos";
    private static final String REPORTS_KEY = "reportes";
    private static final String PENDING_PDF_KEY = "pending_pdf_path";
    private static final String PENDING_UPDATE_APK_KEY = "pending_update_apk_path";
    private static final String REPORTS_BACKUP_KEY = "reportes_respaldo";
    private static final String DRAFT_KEY = "borrador";
    private static final String TAG = "ProcytecReportes";

    private final Map<String, EditText> fields = new LinkedHashMap<>();
    private ScrollView formScrollView;
    private SignatureView technicianSignature;
    private SignatureView clientSignature;
    private Bitmap templateBitmap;
    private int templatePageWidth;
    private int templatePageHeight;
    private final List<String> evidencePaths = new ArrayList<>();
    private String pendingEvidencePath;
    private TextView evidenceStatus;
    private boolean firstStart = true;
    private boolean skipClockRefreshOnNextStart;
    private boolean technicianTimeSelected;
    private boolean clientTimeSelected;
    // 0 = reporte nuevo; otro valor = reporte del historial que se está editando.
    private long currentReportId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            templateBitmap = loadTemplateBitmap();
        } catch (IOException e) {
            Toast.makeText(this, "No se pudo cargar el formato original: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
        buildForm();
        Calendar openedAt = Calendar.getInstance();
        fields.get("date").setText(formatDate(openedAt));
        refreshDefaultTimes(openedAt);
        restoreDraft();
        checkForAppUpdates();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (firstStart) {
            firstStart = false;
            return;
        }
        if (skipClockRefreshOnNextStart) {
            skipClockRefreshOnNextStart = false;
            return;
        }
        refreshDefaultTimes(Calendar.getInstance());
    }

    @Override
    protected void onPause() {
        saveDraft();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && getPackageManager().canRequestPackageInstalls()) {
            String pendingPath = getPreferences(MODE_PRIVATE)
                    .getString(PENDING_UPDATE_APK_KEY, "");
            if (!pendingPath.isEmpty()) {
                getPreferences(MODE_PRIVATE).edit().remove(PENDING_UPDATE_APK_KEY).apply();
                installUpdate(new File(pendingPath));
            }
        }
    }

    private void checkForAppUpdates() {
        AppUpdater.checkForUpdate(this, new AppUpdater.CheckListener() {
            @Override
            public void onUpdateAvailable(AppUpdater.UpdateInfo update) {
                runOnUiThread(() -> {
                    if (isFinishing()) {
                        return;
                    }
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Actualizacion disponible")
                            .setMessage("Ya puedes instalar Procytec Reportes "
                                    + update.versionName + ".")
                            .setNegativeButton("Despues", null)
                            .setPositiveButton("Descargar", (dialog, which) ->
                                    downloadUpdate(update))
                            .show();
                });
            }

            @Override
            public void onError(Exception error) {
                Log.w(TAG, "No se pudo comprobar si hay actualizaciones.", error);
            }
        });
    }

    private void downloadUpdate(AppUpdater.UpdateInfo update) {
        Toast.makeText(this, "Descargando la version " + update.versionName + "...",
                Toast.LENGTH_SHORT).show();
        AppUpdater.downloadUpdate(this, update, new AppUpdater.DownloadListener() {
            @Override
            public void onDownloaded(File apkFile) {
                runOnUiThread(() -> requestUpdateInstallPermission(apkFile));
            }

            @Override
            public void onError(Exception error) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "No se pudo descargar la actualizacion: " + error.getMessage(),
                        Toast.LENGTH_LONG).show());
            }
        });
    }

    private void requestUpdateInstallPermission(File apkFile) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            getPreferences(MODE_PRIVATE).edit()
                    .putString(PENDING_UPDATE_APK_KEY, apkFile.getAbsolutePath()).apply();
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            try {
                startActivity(settings);
                Toast.makeText(this,
                        "Permite instalar aplicaciones desde esta fuente; al volver seguira la instalacion.",
                        Toast.LENGTH_LONG).show();
            } catch (ActivityNotFoundException e) {
                getPreferences(MODE_PRIVATE).edit().remove(PENDING_UPDATE_APK_KEY).apply();
                Toast.makeText(this, "No se pudo abrir el permiso de instalacion.",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        installUpdate(apkFile);
    }

    private void installUpdate(File apkFile) {
        if (!apkFile.isFile()) {
            Toast.makeText(this, "No se encuentra la APK descargada. Busca la actualizacion de nuevo.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Uri apkUri = FileProvider.getUriForFile(
                this, getPackageName() + ".fileprovider", apkFile);
        Intent installer = new Intent(Intent.ACTION_VIEW);
        installer.setDataAndType(apkUri, "application/vnd.android.package-archive");
        installer.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            skipClockRefreshOnNextStart = true;
            startActivity(installer);
        } catch (ActivityNotFoundException e) {
            skipClockRefreshOnNextStart = false;
            Toast.makeText(this, "No hay un instalador disponible para la APK.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void refreshDefaultTimes(Calendar now) {
        String currentTime = formatTime(now);
        if (!technicianTimeSelected) {
            fields.get("startTime").setText(currentTime);
        }
        if (!clientTimeSelected) {
            fields.get("endTime").setText(currentTime);
        }
    }

    private Bitmap loadTemplateBitmap() throws IOException {
        File templateFile = new File(getCacheDir(), "formato_muestra.pdf");
        try (InputStream input = getAssets().open("formato_muestra.pdf");
             OutputStream output = new FileOutputStream(templateFile, false)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
        }

        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(
                templateFile, ParcelFileDescriptor.MODE_READ_ONLY)) {
            PdfRenderer renderer = new PdfRenderer(descriptor);
            try {
                PdfRenderer.Page page = renderer.openPage(0);
                try {
                    templatePageWidth = page.getWidth();
                    templatePageHeight = page.getHeight();
                    Bitmap bitmap = Bitmap.createBitmap(
                            templatePageWidth * TEMPLATE_RENDER_SCALE,
                            templatePageHeight * TEMPLATE_RENDER_SCALE,
                            Bitmap.Config.ARGB_8888);
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    return bitmap;
                } finally {
                    page.close();
                }
            } finally {
                renderer.close();
            }
        }
    }

    private void buildForm() {
        formScrollView = new ScrollView(this);
        formScrollView.setFillViewport(true);
        formScrollView.setSmoothScrollingEnabled(true);
        formScrollView.setVerticalScrollBarEnabled(true);
        formScrollView.setScrollbarFadingEnabled(false);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(18), dp(20), dp(28));
        page.setBackgroundColor(Color.rgb(244, 247, 251));
        formScrollView.addView(page);

        LinearLayout brandCard = new LinearLayout(this);
        brandCard.setOrientation(LinearLayout.VERTICAL);
        brandCard.setGravity(Gravity.CENTER);
        brandCard.setPadding(dp(18), dp(14), dp(18), dp(16));
        brandCard.setBackground(rounded(Color.WHITE, 18, Color.rgb(226, 232, 240)));
        brandCard.setElevation(dp(2));
        page.addView(brandCard, matchWrap());

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.procytec_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        brandCard.addView(logo, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(62)));

        TextView title = new TextView(this);
        title.setText("Reporte técnico");
        title.setTextSize(22);
        title.setTextColor(Color.rgb(25, 55, 92));
        title.setGravity(Gravity.CENTER);
        title.setTypeface(null, 1);
        brandCard.addView(title, matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText("Completa el servicio, agrega las firmas y genera tu reporte.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.DKGRAY);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, dp(4), 0, 0);
        brandCard.addView(subtitle, matchWrap());

        addSection(page, "Datos del servicio");
        addField(page, "ticket", "Ticket No.", false);
        addField(page, "company", "Empresa", false);
        addField(page, "contact", "Contacto", false);
        addField(page, "location", "Dirección / sede", false);
        addField(page, "date", "Fecha (calendario)", false);
        addField(page, "startTime", "Hora de inicio (reloj)", false);
        addField(page, "endTime", "Hora de fin (reloj)", false);

        addSection(page, "Equipo");
        addField(page, "equipmentType", "Tipo de equipo", false);
        addField(page, "brand", "Marca", false);
        addField(page, "model", "Modelo", false);
        addField(page, "serial", "Serial", false);

        addSection(page, "Diagnóstico y solución");
        addField(page, "failure", "Falla / solicitud", true);
        addField(page, "analysis", "Análisis: causa del daño", true);
        addField(page, "solution", "Solución", true);

        addSection(page, "Evidencias (opcional)");
        TextView evidenceHelp = new TextView(this);
        evidenceHelp.setText("Si tienes fotos del servicio, agrégalas. Si no, continúa sin ellas.");
        evidenceHelp.setTextSize(14);
        evidenceHelp.setTextColor(Color.DKGRAY);
        evidenceHelp.setPadding(dp(2), dp(8), dp(2), dp(4));
        page.addView(evidenceHelp, matchWrap());

        evidenceStatus = new TextView(this);
        evidenceStatus.setTextSize(14);
        evidenceStatus.setTextColor(Color.rgb(25, 75, 125));
        evidenceStatus.setPadding(dp(2), dp(4), dp(2), dp(8));
        page.addView(evidenceStatus, matchWrap());

        Button capturePhoto = addButton(page, "Abrir cámara y tomar foto");
        capturePhoto.setOnClickListener(v -> captureEvidence());

        Button continueWithoutPhotos = addButton(page, "Continuar a las firmas");
        TextView signaturesHeading = addSection(page, "Firmas");
        continueWithoutPhotos.setOnClickListener(v ->
                formScrollView.post(() ->
                        formScrollView.smoothScrollTo(0, signaturesHeading.getTop())));

        addField(page, "technicianName", "Nombre del técnico", false);
        technicianSignature = addSignature(page, "Firma del técnico");
        addField(page, "clientName", "Nombre del cliente", false);
        clientSignature = addSignature(page, "Firma del cliente");

        Button save = addButton(page, "Guardar reporte");
        save.setOnClickListener(v -> saveReport());

        Button history = addButton(page, "Ver reportes guardados");
        history.setOnClickListener(v -> showReports());

        Button pdf = addButton(page, "Generar y compartir PDF");
        pdf.setOnClickListener(v -> requestPdfLocation());

        Button newReport = addButton(page, "Nuevo reporte");
        newReport.setOnClickListener(v -> confirmNewReport());

        setContentView(formScrollView);
        updateEvidenceStatus();
    }

    private void addField(LinearLayout parent, String key, String label, boolean multiline) {
        TextView caption = new TextView(this);
        caption.setText(label);
        caption.setTextSize(14);
        caption.setTextColor(Color.rgb(40, 54, 72));
        caption.setPadding(0, dp(9), 0, dp(4));
        parent.addView(caption, matchWrap());

        EditText input = new EditText(this);
        input.setTextSize(16);
        input.setSingleLine(!multiline);
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        input.setBackground(rounded(Color.WHITE, 10, Color.rgb(214, 222, 232)));
        input.setInputType(multiline
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        if (multiline) {
            input.setMinLines(3);
            input.setGravity(Gravity.TOP | Gravity.START);
        }
        if ("date".equals(key)) {
            input.setText(formatDate(Calendar.getInstance()));
            input.setHint("Toca para elegir una fecha");
            input.setKeyListener(null);
            input.setFocusable(false);
            input.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0,
                    android.R.drawable.ic_menu_my_calendar, 0);
            input.setOnClickListener(v -> showDatePicker(input));
        } else if ("startTime".equals(key) || "endTime".equals(key)) {
            input.setText(formatTime(Calendar.getInstance()));
            input.setHint("Toca para elegir una hora");
            input.setKeyListener(null);
            input.setFocusable(false);
            input.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0,
                    android.R.drawable.ic_menu_recent_history, 0);
            input.setOnClickListener(v -> showTimePicker(input, key));
        }
        fields.put(key, input);
        parent.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, multiline ? dp(100) : dp(50)));
    }

    private SignatureView addSignature(LinearLayout parent, String label) {
        TextView caption = new TextView(this);
        caption.setText(label + " (dibuja con el dedo)");
        caption.setTextSize(13);
        caption.setTextColor(Color.DKGRAY);
        caption.setPadding(0, dp(6), 0, dp(4));
        parent.addView(caption, matchWrap());

        SignatureView signature = new SignatureView(this);
        parent.addView(signature, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(125)));

        Button clear = new Button(this);
        clear.setText("Borrar firma");
        clear.setOnClickListener(v -> signature.clear());
        parent.addView(clear, matchWrap());
        return signature;
    }

    private TextView addSection(LinearLayout parent, String text) {
        TextView heading = new TextView(this);
        heading.setText(text.toUpperCase(new Locale("es", "CO")));
        heading.setTextSize(14);
        heading.setTextColor(Color.rgb(25, 75, 125));
        heading.setTypeface(null, 1);
        heading.setPadding(dp(12), dp(10), dp(12), dp(10));
        heading.setBackground(rounded(Color.rgb(228, 238, 249), 10, Color.TRANSPARENT));
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(15);
        parent.addView(heading, params);
        return heading;
    }

    private void captureEvidence() {
        Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        if (camera.resolveActivity(getPackageManager()) == null) {
            Toast.makeText(this, "No se encontró una aplicación de cámara.", Toast.LENGTH_LONG).show();
            return;
        }

        File directory = new File(getFilesDir(), "evidencias");
        if (!directory.exists() && !directory.mkdirs()) {
            Toast.makeText(this, "No se pudo preparar el almacenamiento de evidencias.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        try {
            File photo = File.createTempFile("evidencia_", ".jpg", directory);
            Uri photoUri = FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", photo);
            pendingEvidencePath = photo.getAbsolutePath();
            camera.putExtra(MediaStore.EXTRA_OUTPUT, photoUri);
            camera.setClipData(android.content.ClipData.newRawUri("Evidencia", photoUri));
            camera.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            skipClockRefreshOnNextStart = true;
            startActivityForResult(camera, CAPTURE_EVIDENCE);
        } catch (IOException | ActivityNotFoundException e) {
            skipClockRefreshOnNextStart = false;
            pendingEvidencePath = null;
            Toast.makeText(this, "No se pudo abrir la cámara: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void updateEvidenceStatus() {
        if (evidenceStatus == null) {
            return;
        }
        int count = evidencePaths.size();
        evidenceStatus.setText(count == 0
                ? "No hay fotos agregadas. Puedes continuar sin evidencias."
                : count + (count == 1
                ? " foto agregada. Puedes tomar más o continuar."
                : " fotos agregadas. Puedes tomar más o continuar."));
    }

    private Button addButton(LinearLayout parent, String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(Color.WHITE);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setBackground(rounded(Color.rgb(32, 87, 145), 12, Color.TRANSPARENT));
        button.setElevation(dp(1));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        params.topMargin = dp(8);
        parent.addView(button, params);
        return button;
    }

    private void showDatePicker(EditText input) {
        Calendar selected = parseDate(input.getText().toString());
        DatePickerDialog picker = new DatePickerDialog(this, (view, year, month, day) -> {
            Calendar chosen = Calendar.getInstance();
            chosen.set(year, month, day);
            input.setText(formatDate(chosen));
        }, selected.get(Calendar.YEAR), selected.get(Calendar.MONTH), selected.get(Calendar.DAY_OF_MONTH));
        picker.show();
    }

    private void showTimePicker(EditText input, String key) {
        Calendar selected = parseTime(input.getText().toString());
        TimePickerDialog picker = new TimePickerDialog(this, (view, hour, minute) -> {
            Calendar chosen = Calendar.getInstance();
            chosen.set(Calendar.HOUR_OF_DAY, hour);
            chosen.set(Calendar.MINUTE, minute);
            input.setText(formatTime(chosen));
            if ("startTime".equals(key)) {
                technicianTimeSelected = true;
            } else {
                clientTimeSelected = true;
            }
        }, selected.get(Calendar.HOUR_OF_DAY), selected.get(Calendar.MINUTE), false);
        picker.show();
    }

    private Calendar parseDate(String value) {
        Calendar calendar = Calendar.getInstance();
        for (String pattern : new String[]{"dd/MM/yyyy", "dd-MMM-yy", "dd-MM-yy"}) {
            try {
                Date parsed = new SimpleDateFormat(pattern, new Locale("es", "CO")).parse(value);
                if (parsed != null) {
                    calendar.setTime(parsed);
                    return calendar;
                }
            } catch (ParseException ignored) {
            }
        }
        return calendar;
    }

    private Calendar parseTime(String value) {
        Calendar calendar = Calendar.getInstance();
        for (String pattern : new String[]{"hh:mm a", "HH:mm"}) {
            try {
                Date parsed = new SimpleDateFormat(pattern, new Locale("es", "CO")).parse(value);
                if (parsed != null) {
                    Calendar parsedTime = Calendar.getInstance();
                    parsedTime.setTime(parsed);
                    calendar.set(Calendar.HOUR_OF_DAY, parsedTime.get(Calendar.HOUR_OF_DAY));
                    calendar.set(Calendar.MINUTE, parsedTime.get(Calendar.MINUTE));
                    return calendar;
                }
            } catch (ParseException ignored) {
            }
        }
        return calendar;
    }

    private String formatDate(Calendar calendar) {
        return new SimpleDateFormat("dd/MM/yyyy", new Locale("es", "CO")).format(calendar.getTime());
    }

    private String formatTime(Calendar calendar) {
        return new SimpleDateFormat("hh:mm a", new Locale("es", "CO")).format(calendar.getTime());
    }

    private android.graphics.drawable.GradientDrawable rounded(int fillColor, int radiusDp, int strokeColor) {
        android.graphics.drawable.GradientDrawable drawable = new android.graphics.drawable.GradientDrawable();
        drawable.setColor(fillColor);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeColor != Color.TRANSPARENT) {
            drawable.setStroke(dp(1), strokeColor);
        }
        return drawable;
    }

    private void saveReport() {
        if (!hasReportData()) {
            Toast.makeText(this, "No hay datos para guardar.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!persistReport()) {
            return;
        }
        resetReportForm();
        Toast.makeText(this, "Reporte guardado. Formulario listo para uno nuevo.",
                Toast.LENGTH_SHORT).show();
    }

    /** Guarda el formulario en el historial: actualiza el reporte abierto o agrega uno nuevo. */
    private boolean persistReport() {
        JSONObject report = readCurrentReport();
        JSONArray reports = getReports();
        if (reports == null) {
            return false;
        }
        long id = report.optLong("id");
        int index = reports.length();
        for (int i = 0; i < reports.length(); i++) {
            JSONObject item = reports.optJSONObject(i);
            if (item != null && item.optLong("id") == id) {
                index = i;
                break;
            }
        }
        try {
            reports.put(index, report);
        } catch (JSONException e) {
            throw new IllegalStateException("No se pudo preparar el reporte.", e);
        }
        if (!getPreferences(MODE_PRIVATE).edit()
                .putString(REPORTS_KEY, reports.toString()).commit()) {
            Toast.makeText(this, "No se pudo guardar el reporte en este teléfono.",
                    Toast.LENGTH_LONG).show();
            return false;
        }
        currentReportId = id;
        return true;
    }

    private void saveDraft() {
        JSONObject draft = readCurrentReport();
        try {
            draft.put("id", currentReportId);
            draft.put("pendingEvidencePath", pendingEvidencePath == null ? "" : pendingEvidencePath);
            draft.put("startTimeSelected", technicianTimeSelected);
            draft.put("endTimeSelected", clientTimeSelected);
        } catch (JSONException e) {
            throw new IllegalStateException("No se pudo preparar el borrador.", e);
        }
        getPreferences(MODE_PRIVATE).edit().putString(DRAFT_KEY, draft.toString()).apply();
    }

    private void restoreDraft() {
        String saved = getPreferences(MODE_PRIVATE).getString(DRAFT_KEY, "");
        if (saved.isEmpty()) {
            return;
        }
        try {
            JSONObject draft = new JSONObject(saved);
            String pending = draft.optString("pendingEvidencePath", "");
            pendingEvidencePath = pending.isEmpty() ? null : pending;
            boolean hasText = false;
            for (String key : fields.keySet()) {
                if (!"date".equals(key) && !"startTime".equals(key) && !"endTime".equals(key)
                        && !draft.optString(key, "").isEmpty()) {
                    hasText = true;
                }
            }
            JSONArray evidence = draft.optJSONArray("evidencePaths");
            // Un borrador vacío no debe traer la fecha y hora de otro día.
            if (!hasText && pending.isEmpty() && (evidence == null || evidence.length() == 0)) {
                return;
            }
            showReport(draft);
            currentReportId = draft.optLong("id");
            technicianTimeSelected = draft.optBoolean("startTimeSelected");
            clientTimeSelected = draft.optBoolean("endTimeSelected");
        } catch (JSONException e) {
            Log.w(TAG, "No se pudo recuperar el borrador.", e);
        }
    }

    private JSONObject readCurrentReport() {
        JSONObject report = new JSONObject();
        try {
            report.put("id", currentReportId != 0 ? currentReportId : System.currentTimeMillis());
            for (Map.Entry<String, EditText> entry : fields.entrySet()) {
                report.put(entry.getKey(), entry.getValue().getText().toString().trim());
            }
            report.put("technicianSignature", technicianSignature.toBase64());
            report.put("clientSignature", clientSignature.toBase64());
            JSONArray evidence = new JSONArray();
            for (String path : evidencePaths) {
                evidence.put(path);
            }
            report.put("evidencePaths", evidence);
        } catch (JSONException e) {
            throw new IllegalStateException("No se pudo preparar el reporte.", e);
        }
        return report;
    }

    private JSONArray getReports() {
        String saved = getPreferences(MODE_PRIVATE).getString(REPORTS_KEY, "[]");
        try {
            return new JSONArray(saved);
        } catch (JSONException e) {
            // No se devuelve una lista vacía: al guardar se sobrescribiría el historial.
            getPreferences(MODE_PRIVATE).edit().putString(REPORTS_BACKUP_KEY, saved).apply();
            Toast.makeText(this, "No se pudieron leer los reportes guardados. No se modificaron.",
                    Toast.LENGTH_LONG).show();
            return null;
        }
    }

    private void showReports() {
        JSONArray reports = getReports();
        if (reports == null) {
            return;
        }
        if (reports.length() == 0) {
            Toast.makeText(this, "Todavía no hay reportes guardados.", Toast.LENGTH_SHORT).show();
            return;
        }

        List<JSONObject> items = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (int i = reports.length() - 1; i >= 0; i--) {
            JSONObject item = reports.optJSONObject(i);
            if (item != null) {
                items.add(item);
                labels.add(item.optString("company", "Sin empresa") + " — "
                        + item.optString("date", "Sin fecha") + " — "
                        + item.optString("ticket", "Sin ticket"));
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Reportes guardados")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> loadReport(items.get(which)))
                .setNegativeButton("Cerrar", null)
                .show();
    }

    private void loadReport(JSONObject report) {
        // Antes de abrir otro reporte se conserva lo que hay en el formulario.
        if (hasReportData() && !persistReport()) {
            return;
        }
        // Se vuelve a leer por si el reporte elegido es el que se acaba de guardar.
        JSONArray reports = getReports();
        for (int i = 0; reports != null && i < reports.length(); i++) {
            JSONObject item = reports.optJSONObject(i);
            if (item != null && item.optLong("id") == report.optLong("id")) {
                report = item;
            }
        }
        showReport(report);
        currentReportId = report.optLong("id");
        Toast.makeText(this, "Reporte cargado.", Toast.LENGTH_SHORT).show();
    }

    private void showReport(JSONObject report) {
        for (Map.Entry<String, EditText> entry : fields.entrySet()) {
            entry.getValue().setText(report.optString(entry.getKey(), ""));
        }
        technicianSignature.setFromBase64(report.optString("technicianSignature", ""));
        clientSignature.setFromBase64(report.optString("clientSignature", ""));
        technicianTimeSelected = true;
        clientTimeSelected = true;
        evidencePaths.clear();
        JSONArray savedEvidence = report.optJSONArray("evidencePaths");
        if (savedEvidence != null) {
            for (int i = 0; i < savedEvidence.length(); i++) {
                String path = savedEvidence.optString(i, "");
                if (!path.isEmpty()) {
                    evidencePaths.add(path);
                }
            }
        }
        updateEvidenceStatus();
    }

    private void confirmNewReport() {
        new AlertDialog.Builder(this)
                .setMessage("¿Empezar un reporte nuevo? El actual se guardará en el historial.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Continuar", (dialog, which) -> {
                    if (!hasReportData() || persistReport()) {
                        resetReportForm();
                    }
                })
                .show();
    }

    private void resetReportForm() {
        currentReportId = 0;
        for (EditText field : fields.values()) {
            field.setText("");
        }
        technicianSignature.clear();
        clientSignature.clear();
        technicianTimeSelected = false;
        clientTimeSelected = false;
        evidencePaths.clear();
        updateEvidenceStatus();
        Calendar now = Calendar.getInstance();
        fields.get("date").setText(formatDate(now));
        refreshDefaultTimes(now);
        formScrollView.post(() -> formScrollView.smoothScrollTo(0, 0));
    }

    private void requestPdfLocation() {
        if (templateBitmap == null) {
            Toast.makeText(this, "No se pudo cargar el formato original.", Toast.LENGTH_LONG).show();
            return;
        }
        if (!hasReportData()) {
            Toast.makeText(this, "Completa los datos del reporte antes de generar el PDF.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        String tooLong = firstNarrativeThatDoesNotFit();
        if (tooLong != null) {
            Toast.makeText(this, "Acorta el texto de \"" + tooLong
                    + "\" para que quepa en el formato original.", Toast.LENGTH_LONG).show();
            return;
        }
        // El reporte queda en el historial aunque se cancele o falle el PDF.
        if (!persistReport()) {
            return;
        }
        File generatedPdf;
        try {
            generatedPdf = createPdfFile();
        } catch (IOException e) {
            Toast.makeText(this, "No se pudo preparar el PDF: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (!getPreferences(MODE_PRIVATE).edit()
                .putString(PENDING_PDF_KEY, generatedPdf.getAbsolutePath()).commit()) {
            if (!generatedPdf.delete()) {
                Toast.makeText(this, "No se pudo borrar el PDF temporal.",
                        Toast.LENGTH_LONG).show();
            }
            Toast.makeText(this, "No se pudo conservar el PDF mientras eliges dónde guardarlo.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_TITLE, buildPdfFileName());
        skipClockRefreshOnNextStart = true;
        try {
            startActivityForResult(intent, CREATE_PDF);
        } catch (ActivityNotFoundException e) {
            skipClockRefreshOnNextStart = false;
            clearPendingPdf(true);
            Toast.makeText(this, "No se encontró una ubicación para guardar el PDF.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private boolean hasReportData() {
        for (Map.Entry<String, EditText> entry : fields.entrySet()) {
            String key = entry.getKey();
            if (!"date".equals(key) && !"startTime".equals(key) && !"endTime".equals(key)
                    && !entry.getValue().getText().toString().trim().isEmpty()) {
                return true;
            }
        }
        return !evidencePaths.isEmpty();
    }

    private String firstNarrativeThatDoesNotFit() {
        if (!fitsTemplateParagraph("failure", 440, 26, 9)) {
            return "Falla / solicitud";
        }
        if (!fitsTemplateParagraph("analysis", 440, 26, 9)) {
            return "Análisis causa del daño";
        }
        if (!fitsTemplateParagraph("solution", 440, 135, 9)) {
            return "Solución";
        }
        return null;
    }

    private boolean fitsTemplateParagraph(String key, float width, float height, float maxTextSize) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (float size = maxTextSize; size >= 5.5f; size -= 0.5f) {
            paint.setTextSize(size);
            float lineHeight = Math.max(size * 1.2f, 10.5f);
            if (wrap(value(key), paint, width).size() * lineHeight <= height) {
                return true;
            }
        }
        return false;
    }

    private String buildPdfFileName() {
        String company = fields.get("company").getText().toString().trim()
                .replaceAll("[^A-Za-z0-9_-]", "_");
        if (company.isEmpty()) {
            company = "reporte";
        }
        String ticket = fields.get("ticket").getText().toString().trim()
                .replaceAll("[^A-Za-z0-9_-]", "_");
        return "Reporte_" + company + (ticket.isEmpty() ? "" : "_" + ticket) + ".pdf";
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == CAPTURE_EVIDENCE) {
            String photoPath = pendingEvidencePath;
            pendingEvidencePath = null;
            if (resultCode == RESULT_OK && photoPath != null) {
                File photo = new File(photoPath);
                if (photo.isFile() && photo.length() > 0) {
                    evidencePaths.add(photoPath);
                    updateEvidenceStatus();
                    Toast.makeText(this, "Foto agregada como evidencia.", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "La cámara no guardó la foto. Inténtalo de nuevo.",
                            Toast.LENGTH_LONG).show();
                }
            } else if (photoPath != null) {
                File photo = new File(photoPath);
                if (photo.exists() && !photo.delete()) {
                    Toast.makeText(this, "No se pudo borrar la foto cancelada: "
                            + photo.getAbsolutePath(), Toast.LENGTH_LONG).show();
                }
            }
            return;
        }
        if (requestCode != CREATE_PDF) {
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            clearPendingPdf(true);
            return;
        }
        Uri pdfUri = data.getData();
        File generatedPdf = getPendingPdfFile();
        if (generatedPdf == null || !generatedPdf.isFile()) {
            clearPendingPdf(false);
            Toast.makeText(this, "Se perdió el PDF temporal. Vuelve a generarlo.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            validatePdf(generatedPdf);
            copyPdfToDestination(generatedPdf, pdfUri);
        } catch (IOException e) {
            Toast.makeText(this, "No se pudo guardar el PDF: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
            openPdf(generatedPdf);
            return;
        }
        clearPendingPdf(false);
        resetReportForm();
        Toast.makeText(this, "PDF guardado. Formulario listo para uno nuevo.",
                Toast.LENGTH_SHORT).show();
        openPdf(generatedPdf);
    }

    private File getPendingPdfFile() {
        String path = getPreferences(MODE_PRIVATE).getString(PENDING_PDF_KEY, "");
        return path.isEmpty() ? null : new File(path);
    }

    private void clearPendingPdf(boolean deleteFile) {
        File pendingFile = getPendingPdfFile();
        getPreferences(MODE_PRIVATE).edit().remove(PENDING_PDF_KEY).commit();
        if (deleteFile && pendingFile != null && pendingFile.exists() && !pendingFile.delete()) {
            Toast.makeText(this, "No se pudo borrar el PDF temporal: "
                    + pendingFile.getAbsolutePath(), Toast.LENGTH_LONG).show();
        }
    }

    private File createPdfFile() throws IOException {
        File directory = new File(getCacheDir(), "reportes");
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IOException("No se pudo preparar el almacenamiento temporal.");
        }
        File pdfFile = File.createTempFile("reporte_", ".pdf", directory);
        boolean complete = false;
        try (FileOutputStream output = new FileOutputStream(pdfFile)) {
            PdfDocument document = createPdf();
            try {
                document.writeTo(output);
                output.flush();
            } finally {
                document.close();
            }
            validatePdf(pdfFile);
            complete = true;
            return pdfFile;
        } finally {
            if (!complete && pdfFile.exists() && !pdfFile.delete()) {
                Toast.makeText(this, "No se pudo borrar el archivo PDF incompleto.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void validatePdf(File file) throws IOException {
        if (!file.isFile() || file.length() < 5) {
            throw new IOException("El archivo PDF generado está vacío.");
        }
        byte[] header = new byte[5];
        try (FileInputStream input = new FileInputStream(file)) {
            if (input.read(header) != header.length
                    || !"%PDF-".equals(new String(header, "US-ASCII"))) {
                throw new IOException("El archivo generado no tiene un encabezado PDF válido.");
            }
        }

        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(
                file, ParcelFileDescriptor.MODE_READ_ONLY)) {
            PdfRenderer renderer = new PdfRenderer(descriptor);
            try {
                if (renderer.getPageCount() == 0) {
                    throw new IOException("El PDF no contiene páginas.");
                }
                for (int i = 0; i < renderer.getPageCount(); i++) {
                    PdfRenderer.Page page = renderer.openPage(i);
                    Bitmap thumbnail = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
                    try {
                        page.render(thumbnail, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    } finally {
                        thumbnail.recycle();
                        page.close();
                    }
                }
            } finally {
                renderer.close();
            }
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new IOException("Android no reconoce el PDF generado.", e);
        }
    }

    private void copyPdfToDestination(File source, Uri destination) throws IOException {
        try (FileInputStream input = new FileInputStream(source);
             OutputStream output = getContentResolver().openOutputStream(destination, "w")) {
            if (output == null) {
                throw new IOException("No se pudo abrir la ubicación seleccionada.");
            }
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            output.flush();
        }
    }

    private void openPdf(File pdfFile) {
        final ParcelFileDescriptor descriptor;
        final PdfRenderer renderer;
        try {
            descriptor = ParcelFileDescriptor.open(
                    pdfFile, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(descriptor);
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            Toast.makeText(this, "No se pudo abrir el PDF: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
            return;
        }

        int pageCount = renderer.getPageCount();
        int[] currentPage = {0};
        Bitmap[] currentBitmap = {null};
        ImageView pageImage = new ImageView(this);
        pageImage.setAdjustViewBounds(true);
        pageImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pageImage.setBackgroundColor(Color.WHITE);
        int previewWidth = Math.min(
                getResources().getDisplayMetrics().widthPixels - dp(56),
                Math.min(dp(480), 1000));
        pageImage.setLayoutParams(new ViewGroup.LayoutParams(
                Math.max(dp(200), previewWidth), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView pageNumber = new TextView(this);
        pageNumber.setGravity(Gravity.CENTER);
        pageNumber.setTextSize(14);
        pageNumber.setPadding(dp(8), dp(8), dp(8), dp(8));

        Button previous = new Button(this);
        previous.setText("Anterior");
        previous.setAllCaps(false);
        Button next = new Button(this);
        next.setText("Siguiente");
        next.setAllCaps(false);
        LinearLayout navigation = new LinearLayout(this);
        navigation.setGravity(Gravity.CENTER);
        navigation.addView(previous, new LinearLayout.LayoutParams(0, dp(48), 1));
        navigation.addView(pageNumber, new LinearLayout.LayoutParams(0, dp(48), 1));
        navigation.addView(next, new LinearLayout.LayoutParams(0, dp(48), 1));

        ScrollView pageScroll = new ScrollView(this);
        pageScroll.setFillViewport(true);
        pageScroll.setBackgroundColor(Color.rgb(235, 239, 244));
        pageScroll.addView(pageImage);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(navigation, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        int maxPreviewHeight = Math.max(dp(240),
                getResources().getDisplayMetrics().heightPixels - dp(220));
        content.addView(pageScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxPreviewHeight));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Vista previa del PDF")
                .setView(content)
                .setPositiveButton("Cerrar", null)
                .create();

        Runnable renderCurrentPage = () -> {
            PdfRenderer.Page page = null;
            Bitmap rendered = null;
            boolean renderFailed = false;
            String renderError = "";
            try {
                page = renderer.openPage(currentPage[0]);
                float scale = previewWidth / (float) page.getWidth();
                int bitmapWidth = Math.max(1, Math.round(page.getWidth() * scale));
                int bitmapHeight = Math.max(1, Math.round(page.getHeight() * scale));
                rendered = Bitmap.createBitmap(
                        bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888);
                page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                if (currentBitmap[0] != null) {
                    currentBitmap[0].recycle();
                }
                currentBitmap[0] = rendered;
                pageImage.setImageBitmap(rendered);
                pageNumber.setText((currentPage[0] + 1) + " / " + pageCount);
                previous.setEnabled(currentPage[0] > 0);
                next.setEnabled(currentPage[0] < pageCount - 1);
                pageScroll.scrollTo(0, 0);
            } catch (IllegalStateException e) {
                if (rendered != null && rendered != currentBitmap[0]) {
                    rendered.recycle();
                }
                renderFailed = true;
                renderError = e.getMessage();
            } finally {
                if (page != null) {
                    page.close();
                }
            }
            if (renderFailed) {
                Toast.makeText(this, "No se pudo mostrar la página: " + renderError,
                        Toast.LENGTH_LONG).show();
                dialog.dismiss();
            }
        };
        previous.setOnClickListener(v -> {
            if (currentPage[0] > 0) {
                currentPage[0]--;
                renderCurrentPage.run();
            }
        });
        next.setOnClickListener(v -> {
            if (currentPage[0] < pageCount - 1) {
                currentPage[0]++;
                renderCurrentPage.run();
            }
        });
        dialog.setOnDismissListener(dismissed -> {
            pageImage.setImageDrawable(null);
            if (currentBitmap[0] != null) {
                currentBitmap[0].recycle();
            }
            renderer.close();
            try {
                descriptor.close();
            } catch (IOException e) {
                Toast.makeText(this, "No se pudo cerrar el archivo PDF: " + e.getMessage(),
                        Toast.LENGTH_LONG).show();
            }
        });
        dialog.setOnShowListener(shown -> renderCurrentPage.run());
        dialog.show();
    }

    private PdfDocument createPdf() throws IOException {
        PdfDocument document = new PdfDocument();
        PdfDocument.Page page = document.startPage(new PdfDocument.PageInfo.Builder(
                templatePageWidth, templatePageHeight, 1).create());
        Canvas canvas = page.getCanvas();
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        canvas.drawBitmap(templateBitmap, null,
                new RectF(0, 0, templatePageWidth, templatePageHeight), paint);
        Paint lineMaskPaint = new Paint();
        lineMaskPaint.setColor(Color.WHITE);
        canvas.drawRect(templateX(310), templateY(450),
                templateX(460), templateY(460), lineMaskPaint);

        drawTemplateField(canvas, paint, "ticket", templateX(170), templateY(45),
                62, 15, templateBaseline(45, 15), 8);
        drawTemplateField(canvas, paint, "company", templateX(77), templateY(60),
                248, 15, templateBaseline(60, 15), 9);
        drawTemplateField(canvas, paint, "contact", templateX(77), templateY(75),
                248, 15, templateBaseline(75, 15), 9);
        drawTemplateField(canvas, paint, "location", templateX(85.5f), templateY(90),
                239, 14, templateBaseline(90, 14), 9);
        drawTemplateField(canvas, paint, "date", templateX(425), templateY(60),
                134, 15, templateBaseline(60, 15), 8);
        drawTemplateField(canvas, paint, "startTime", templateX(476), templateY(75),
                83, 15, templateBaseline(75, 15), 8);
        drawTemplateField(canvas, paint, "endTime", templateX(476), templateY(90),
                83, 14, templateBaseline(90, 14), 8);

        drawCenteredTemplateField(canvas, paint, "equipmentType",
                templateX(8.5f), templateX(155), templateY(124), 14 * TEMPLATE_SCALE,
                templateBaseline(124, 14), 9);
        drawCenteredTemplateField(canvas, paint, "brand",
                templateX(155), templateX(258), templateY(124), 14 * TEMPLATE_SCALE,
                templateBaseline(124, 14), 9);
        drawCenteredTemplateField(canvas, paint, "model",
                templateX(258), templateX(377.5f), templateY(124), 14 * TEMPLATE_SCALE,
                templateBaseline(124, 14), 9);
        drawCenteredTemplateField(canvas, paint, "serial",
                templateX(377.5f), templateX(561), templateY(124), 14 * TEMPLATE_SCALE,
                templateBaseline(124, 14), 9);

        drawTemplateParagraph(canvas, paint, "failure", templateX(112) + 4,
                templateY(160) + 2, 440, 26, 9);
        drawTemplateParagraph(canvas, paint, "analysis", templateX(112) + 4,
                templateY(190) + 2, 440, 26, 9);
        drawTemplateParagraph(canvas, paint, "solution", templateX(112) + 4,
                templateY(220) + 2, 440, 135, 9);

        drawTemplateSignature(canvas, paint, technicianSignature,
                templateX(82), templateY(TEMPLATE_SIGNATURE_TOP), 145, TEMPLATE_SIGNATURE_HEIGHT);
        drawTemplateSignature(canvas, paint, clientSignature,
                templateX(262), templateY(TEMPLATE_SIGNATURE_TOP), 198, TEMPLATE_SIGNATURE_HEIGHT);
        drawTemplateText(canvas, paint, "Nombre: " + value("technicianName"),
                templateX(77), templateY(432.5f), 162, 14,
                templateBaseline(432.5f, 14), 9);
        drawTemplateText(canvas, paint, "Nombre: " + value("clientName"),
                templateX(258), templateY(432.5f), 214, 14,
                templateBaseline(432.5f, 14), 9);

        document.finishPage(page);
        try {
            addEvidencePages(document);
        } catch (IOException e) {
            document.close();
            throw e;
        }
        return document;
    }

    private void addEvidencePages(PdfDocument document) throws IOException {
        for (int i = 0; i < evidencePaths.size(); i++) {
            Bitmap photo = decodeEvidenceBitmap(evidencePaths.get(i), 1800);
            if (photo == null) {
                throw new IOException("No se pudo leer la evidencia " + (i + 1) + ".");
            }
            try {
                PdfDocument.Page page = document.startPage(new PdfDocument.PageInfo.Builder(
                        templatePageWidth, templatePageHeight, i + 2).create());
                Canvas canvas = page.getCanvas();
                Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paint.setColor(Color.rgb(25, 55, 92));
                paint.setTypeface(android.graphics.Typeface.create(
                        "sans-serif", android.graphics.Typeface.BOLD));
                paint.setTextSize(17);
                canvas.drawText("EVIDENCIAS FOTOGRÁFICAS", 40, 42, paint);

                paint.setTypeface(android.graphics.Typeface.create(
                        "sans-serif", android.graphics.Typeface.NORMAL));
                paint.setTextSize(11);
                paint.setColor(Color.DKGRAY);
                canvas.drawText("Evidencia " + (i + 1) + " de " + evidencePaths.size(),
                        40, 65, paint);

                float areaLeft = 36;
                float areaTop = 88;
                float areaWidth = templatePageWidth - 72;
                float areaHeight = templatePageHeight - 124;
                float scale = Math.min(areaWidth / photo.getWidth(), areaHeight / photo.getHeight());
                float width = photo.getWidth() * scale;
                float height = photo.getHeight() * scale;
                float left = areaLeft + (areaWidth - width) / 2;
                float top = areaTop + (areaHeight - height) / 2;
                paint.setColor(Color.BLACK);
                canvas.drawBitmap(photo, null, new RectF(left, top, left + width, top + height), paint);
                document.finishPage(page);
            } finally {
                photo.recycle();
            }
        }
    }

    private Bitmap decodeEvidenceBitmap(String path, int maxDimension) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (Math.max(bounds.outWidth / options.inSampleSize,
                bounds.outHeight / options.inSampleSize) > maxDimension) {
            options.inSampleSize *= 2;
        }
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap bitmap = BitmapFactory.decodeFile(path, options);
        if (bitmap == null) {
            return null;
        }

        ExifInterface exif = new ExifInterface(path);
        int orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        Matrix transform = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                transform.setScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                transform.setRotate(180);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                transform.setScale(1, -1);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                transform.setRotate(90);
                transform.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                transform.setRotate(90);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                transform.setRotate(-90);
                transform.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                transform.setRotate(-90);
                break;
            default:
                return bitmap;
        }

        Bitmap oriented = Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
        bitmap.recycle();
        return oriented;
    }

    private float templateX(float sheetX) {
        return TEMPLATE_LEFT_MARGIN + (sheetX - TEMPLATE_PRINT_LEFT) * TEMPLATE_SCALE;
    }

    private float templateY(float sheetY) {
        return TEMPLATE_TOP_MARGIN + sheetY * TEMPLATE_VERTICAL_SCALE;
    }

    private float templateBaseline(float sheetTop, float sheetHeight) {
        return templateY(sheetTop + sheetHeight * 0.72f);
    }

    private void drawTemplateField(Canvas canvas, Paint paint, String key, float x, float y,
                                   float width, float height, float baseline, float maxTextSize) {
        drawTemplateText(canvas, paint, value(key), x, y, width, height, baseline, maxTextSize);
    }

    private void drawTemplateText(Canvas canvas, Paint paint, String text, float x, float y,
                                  float width, float height, float baseline, float maxTextSize) {
        paint.setColor(Color.BLACK);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        float size = maxTextSize;
        paint.setTextSize(size);
        while (size > 5 && paint.measureText(text) > width) {
            size -= 0.5f;
            paint.setTextSize(size);
        }
        paint.setTextAlign(Paint.Align.LEFT);
        canvas.save();
        canvas.clipRect(x, y, x + width, y + height);
        canvas.drawText(text, x, baseline, paint);
        canvas.restore();
    }

    private void drawCenteredTemplateField(Canvas canvas, Paint paint, String key, float left, float right,
                                           float y, float height, float baseline, float maxTextSize) {
        String text = value(key);
        paint.setColor(Color.BLACK);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        float size = maxTextSize;
        paint.setTextSize(size);
        while (size > 5 && paint.measureText(text) > right - left - 8) {
            size -= 0.5f;
            paint.setTextSize(size);
        }
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.save();
        canvas.clipRect(left, y, right, y + height);
        canvas.drawText(text, (left + right) / 2, baseline, paint);
        canvas.restore();
        paint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawTemplateParagraph(Canvas canvas, Paint paint, String key, float x, float y,
                                       float width, float height, float maxTextSize) {
        paint.setColor(Color.BLACK);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        float size = maxTextSize;
        List<String> lines;
        float lineHeight;
        do {
            paint.setTextSize(size);
            lines = wrap(value(key), paint, width);
            lineHeight = Math.max(size * 1.2f, 10.5f);
            if (lines.size() * lineHeight <= height || size <= 5.5f) {
                break;
            }
            size -= 0.5f;
        } while (true);

        canvas.save();
        canvas.clipRect(x, y, x + width, y + height);
        float baseline = y + Math.max(size, 10.5f);
        for (String line : lines) {
            canvas.drawText(line, x, baseline, paint);
            baseline += lineHeight;
        }
        canvas.restore();
    }

    private void drawTemplateSignature(Canvas canvas, Paint paint, SignatureView signature,
                                       float x, float y, float width, float height) {
        byte[] encoded = android.util.Base64.decode(signature.toBase64(), android.util.Base64.DEFAULT);
        if (encoded.length == 0) {
            return;
        }
        Bitmap bitmap = BitmapFactory.decodeByteArray(encoded, 0, encoded.length);
        if (bitmap != null) {
            int pixelWidth = bitmap.getWidth();
            int pixelHeight = bitmap.getHeight();
            int[] pixels = new int[pixelWidth * pixelHeight];
            bitmap.getPixels(pixels, 0, pixelWidth, 0, 0, pixelWidth, pixelHeight);
            int inkLeft = pixelWidth;
            int inkTop = pixelHeight;
            int inkRight = -1;
            int inkBottom = -1;
            for (int i = 0; i < pixels.length; i++) {
                int pixel = pixels[i];
                int brightness = (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3;
                int alpha = Math.max(0, 255 - brightness);
                pixels[i] = Color.argb(alpha, 0, 0, 0);
                if (brightness < 245) {
                    int xPixel = i % pixelWidth;
                    int yPixel = i / pixelWidth;
                    inkLeft = Math.min(inkLeft, xPixel);
                    inkTop = Math.min(inkTop, yPixel);
                    inkRight = Math.max(inkRight, xPixel);
                    inkBottom = Math.max(inkBottom, yPixel);
                }
            }
            Bitmap processedBitmap = Bitmap.createBitmap(
                    pixelWidth, pixelHeight, Bitmap.Config.ARGB_8888);
            try {
                processedBitmap.setPixels(pixels, 0, pixelWidth, 0, 0, pixelWidth, pixelHeight);
                if (inkRight >= inkLeft && inkBottom >= inkTop) {
                    int padding = Math.max(2, Math.round(Math.min(pixelWidth, pixelHeight) * 0.01f));
                    android.graphics.Rect source = new android.graphics.Rect(
                            Math.max(0, inkLeft - padding),
                            Math.max(0, inkTop - padding),
                            Math.min(pixelWidth, inkRight + padding + 1),
                            Math.min(pixelHeight, inkBottom + padding + 1));
                    float scale = Math.min(width / source.width(), height / source.height());
                    float scaledWidth = source.width() * scale;
                    float scaledHeight = source.height() * scale;
                    float left = x + (width - scaledWidth) / 2;
                    float top = y + (height - scaledHeight) / 2;
                    RectF target = new RectF(left, top, left + scaledWidth, top + scaledHeight);
                    canvas.drawBitmap(processedBitmap, source, target, paint);
                }
            } finally {
                processedBitmap.recycle();
                bitmap.recycle();
            }
        }
    }

    private void drawCell(Canvas canvas, Paint paint, String label, String key,
                          float x, float y, float width, float height) {
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRect(x, y, x + width, y + height, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        paint.setTextSize(8);
        canvas.drawText(label, x + 5, y + 11, paint);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
        paint.setTextSize(9);
        drawWrapped(canvas, value(key), x + 5, y + 23, width - 10, height - 24, paint, 11);
    }

    private void drawTableCell(Canvas canvas, Paint paint, String text, float x, float y,
                               float width, float height, boolean header) {
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRect(x, y, x + width, y + height, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(header ? 9 : 10);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif",
                header ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
        drawWrapped(canvas, text, x + 4, y + (header ? 14 : 18), width - 8, height - 5, paint, 12);
    }

    private List<String> drawNarrative(Canvas canvas, Paint paint, String label, String key,
                                       float x, float y, float width, float height) {
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRect(x, y, x + width, y + height, paint);
        canvas.drawLine(x + 95, y, x + 95, y + height, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        paint.setTextSize(9);
        drawWrapped(canvas, label, x + 5, y + 15, 85, height - 10, paint, 12);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
        paint.setTextSize(9);
        List<String> lines = wrap(value(key), paint, width - 108);
        int maxLines = Math.max(1, (int) ((height - 12) / 12));
        canvas.save();
        canvas.clipRect(x + 101, y + 3, x + width - 3, y + height - 3);
        int count = Math.min(maxLines, lines.size());
        for (int i = 0; i < count; i++) {
            canvas.drawText(lines.get(i), x + 104, y + 14 + i * 12, paint);
        }
        canvas.restore();
        if (lines.size() <= count) {
            return new ArrayList<>();
        }
        List<String> overflow = new ArrayList<>();
        overflow.add(label + " (continuación):");
        overflow.addAll(lines.subList(count, lines.size()));
        return overflow;
    }

    private void drawSignature(Canvas canvas, Paint paint, String label, String nameKey,
                               String signatureKey, float x, float y, float width, float height) {
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(x, y + height - 16, x + width, y + height - 16, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(9);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
        canvas.drawText(label, x, y + height, paint);
        byte[] encoded = android.util.Base64.decode(signatureValue(signatureKey), android.util.Base64.DEFAULT);
        if (encoded.length > 0) {
            Bitmap bitmap = BitmapFactory.decodeByteArray(encoded, 0, encoded.length);
            if (bitmap != null) {
                RectF target = new RectF(x + 4, y + 2, x + width - 4, y + height - 20);
                canvas.drawBitmap(bitmap, null, target, paint);
                bitmap.recycle();
            }
        }
        canvas.drawText(value(nameKey), x, y + height + 13, paint);
    }

    private void drawContinuationPages(PdfDocument document, List<String> lines, int pageNumber) {
        int index = 0;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(10);
        while (index < lines.size()) {
            PdfDocument.Page page = document.startPage(
                    new PdfDocument.PageInfo.Builder(595, 842, pageNumber++).create());
            Canvas canvas = page.getCanvas();
            paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
            paint.setTextSize(17);
            canvas.drawText("CONTINUACIÓN DEL REPORTE", 36, 42, paint);
            paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
            paint.setTextSize(10);
            canvas.drawText("Empresa: " + value("company") + "    Ticket: " + value("ticket"), 36, 62, paint);
            float y = 90;
            while (index < lines.size() && y < 790) {
                canvas.drawText(lines.get(index++), 40, y, paint);
                y += 14;
            }
            document.finishPage(page);
        }
    }

    private void drawWrapped(Canvas canvas, String text, float x, float y, float width,
                             float height, Paint paint, float lineHeight) {
        List<String> lines = wrap(text, paint, width);
        canvas.save();
        canvas.clipRect(x, y - lineHeight, x + width, y + height);
        int maxLines = Math.max(0, (int) (height / lineHeight));
        for (int i = 0; i < Math.min(maxLines, lines.size()); i++) {
            canvas.drawText(lines.get(i), x, y + i * lineHeight, paint);
        }
        canvas.restore();
    }

    private List<String> wrap(String text, Paint paint, float maxWidth) {
        List<String> lines = new ArrayList<>();
        String normalized = text == null ? "" : text.replace("\r", "");
        for (String paragraph : normalized.split("\n", -1)) {
            String current = "";
            for (String word : paragraph.split("\\s+")) {
                if (word.isEmpty()) {
                    continue;
                }
                if (paint.measureText(word) > maxWidth) {
                    if (!current.isEmpty()) {
                        lines.add(current);
                        current = "";
                    }
                    String fragment = "";
                    for (int i = 0; i < word.length(); i++) {
                        String candidate = fragment + word.charAt(i);
                        if (!fragment.isEmpty() && paint.measureText(candidate) > maxWidth) {
                            lines.add(fragment);
                            fragment = String.valueOf(word.charAt(i));
                        } else {
                            fragment = candidate;
                        }
                    }
                    current = fragment;
                    continue;
                }
                String candidate = current.isEmpty() ? word : current + " " + word;
                if (paint.measureText(candidate) <= maxWidth) {
                    current = candidate;
                } else {
                    if (!current.isEmpty()) {
                        lines.add(current);
                    }
                    current = word;
                }
            }
            lines.add(current);
        }
        return lines;
    }

    private String value(String key) {
        EditText field = fields.get(key);
        return field == null ? "" : field.getText().toString().trim();
    }

    private String signatureValue(String key) {
        if ("technicianSignature".equals(key)) {
            return technicianSignature.toBase64();
        }
        if ("clientSignature".equals(key)) {
            return clientSignature.toBase64();
        }
        return "";
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private final class SignatureView extends View {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Bitmap bitmap;
        private Canvas bitmapCanvas;
        private float lastX;
        private float lastY;
        private String pendingBase64 = "";

        SignatureView(Activity context) {
            super(context);
            stroke.setColor(Color.BLACK);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(2));
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            setBackgroundColor(Color.WHITE);
        }

        @Override
        protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            Bitmap previous = bitmap;
            bitmap = Bitmap.createBitmap(Math.max(1, width), Math.max(1, height), Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.WHITE);
            bitmapCanvas = new Canvas(bitmap);
            if (previous != null) {
                Paint transfer = new Paint(Paint.ANTI_ALIAS_FLAG);
                bitmapCanvas.drawBitmap(previous, null, new RectF(0, 0, width, height), transfer);
                previous.recycle();
            }
            if (!pendingBase64.isEmpty()) {
                restoreFromBase64(pendingBase64);
                pendingBase64 = "";
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (bitmap != null) {
                canvas.drawBitmap(bitmap, 0, 0, null);
            }
            Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
            border.setColor(Color.LTGRAY);
            border.setStyle(Paint.Style.STROKE);
            canvas.drawRect(0, 0, getWidth(), getHeight(), border);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float x = event.getX();
            float y = event.getY();
            if (bitmapCanvas == null) {
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    lastX = x;
                    lastY = y;
                    bitmapCanvas.drawPoint(x, y, stroke);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    for (int i = 0; i < event.getHistorySize(); i++) {
                        float historyX = event.getHistoricalX(i);
                        float historyY = event.getHistoricalY(i);
                        bitmapCanvas.drawLine(lastX, lastY, historyX, historyY, stroke);
                        lastX = historyX;
                        lastY = historyY;
                    }
                    bitmapCanvas.drawLine(lastX, lastY, x, y, stroke);
                    lastX = x;
                    lastY = y;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    bitmapCanvas.drawLine(lastX, lastY, x, y, stroke);
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    return true;
                default:
                    return true;
            }
        }

        void clear() {
            pendingBase64 = "";
            if (bitmap != null) {
                bitmap.eraseColor(Color.WHITE);
                invalidate();
            }
        }

        String toBase64() {
            if (bitmap == null) {
                return pendingBase64;
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
            return android.util.Base64.encodeToString(output.toByteArray(), android.util.Base64.NO_WRAP);
        }

        void setFromBase64(String encoded) {
            if (encoded == null || encoded.isEmpty()) {
                clear();
                return;
            }
            if (bitmap == null) {
                pendingBase64 = encoded;
                return;
            }
            restoreFromBase64(encoded);
        }

        private void restoreFromBase64(String encoded) {
            byte[] data = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT);
            Bitmap restored = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (restored != null) {
                bitmap.eraseColor(Color.WHITE);
                bitmapCanvas.drawBitmap(restored, null,
                        new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight()), null);
                restored.recycle();
                invalidate();
            }
        }
    }
}
