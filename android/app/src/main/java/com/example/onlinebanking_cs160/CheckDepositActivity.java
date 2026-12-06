package com.example.onlinebanking_cs160;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import database.Account;

/**
 * Mobile check deposit through the team backend (POST /api/check-deposits), the same as the
 * website: the user photographs the front and back of a check (or picks photos), chooses the
 * account and amount, and the check is sent for review. The backend's message says what happens
 * next (it records the check; it doesn't add the money right away).
 *
 * Google ML Kit reads the front photo on the phone to fill in the amount (CheckParser).
 * "Your checks" lists what was submitted and each one's status.
 */
public class CheckDepositActivity extends AppCompatActivity {
    private static final int MAX_PHOTO_SIDE = 2000; // pixels; keeps each photo well under 5 MB

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private SessionManager session;
    private List<Account> accounts = new ArrayList<>();

    private TextRecognizer recognizer;
    private Uri cameraUri;        // where the camera saves the photo
    private boolean takingFront;  // which side the camera / picker is for
    private Uri frontUri;
    private Uri backUri;

    private ImageView imageFront;
    private ImageView imageBack;
    private TextView textScanStatus;
    private Spinner spinnerAccount;
    private EditText editAmount;
    private TextView textError;
    private Button buttonDeposit;

    // Camera: saves a full-size photo to cameraUri
    private final ActivityResultLauncher<Uri> takePicture = registerForActivityResult(
            new ActivityResultContracts.TakePicture(), saved -> {
                if (Boolean.TRUE.equals(saved) && cameraUri != null) photoChosen(cameraUri);
            });

    // Photo picker (handy on the emulator: drag an image onto it, then choose it here)
    private final ActivityResultLauncher<PickVisualMediaRequest> pickPhoto = registerForActivityResult(
            new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) photoChosen(uri);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_check_deposit);
        Ui.setUpScreen(this, "Deposit Check");

        session = new SessionManager(this);
        if (!session.isLoggedIn() || session.getToken() == null) {
            Ui.goToLogin(this);
            return;
        }
        recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);

        imageFront = findViewById(R.id.imageFront);
        imageBack = findViewById(R.id.imageBack);
        textScanStatus = findViewById(R.id.textScanStatus);
        spinnerAccount = findViewById(R.id.spinnerAccount);
        editAmount = findViewById(R.id.editAmount);
        textError = findViewById(R.id.textError);
        buttonDeposit = findViewById(R.id.buttonDeposit);

        findViewById(R.id.buttonFrontCamera).setOnClickListener(v -> takePhoto(true));
        findViewById(R.id.buttonFrontChoose).setOnClickListener(v -> choosePhoto(true));
        findViewById(R.id.buttonBackCamera).setOnClickListener(v -> takePhoto(false));
        findViewById(R.id.buttonBackChoose).setOnClickListener(v -> choosePhoto(false));
        buttonDeposit.setOnClickListener(v -> onSubmit());

        load();
    }

    /** Accounts for "Deposit into", and the checks already submitted. */
    private void load() {
        String token = session.getToken();
        executorService.execute(() -> {
            List<Account> loaded = null;
            List<BankApi.CheckDeposit> checks = null;
            Exception problem = null;
            try {
                loaded = BankApi.loadOverview(token).accounts;
                checks = BankApi.loadCheckDeposits(token);
            } catch (Exception e) {
                problem = e;
            }
            List<Account> finalAccounts = loaded;
            List<BankApi.CheckDeposit> finalChecks = checks;
            Exception finalProblem = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalProblem != null) {
                    if (BankApi.isLoginExpired(finalProblem)) {
                        loginExpired();
                        return;
                    }
                    showError(BankApi.problemText(finalProblem, "Your accounts couldn't be loaded."));
                    ((TextView) findViewById(R.id.textNoChecks)).setText("Your checks couldn't be loaded.");
                    return;
                }
                showAccounts(finalAccounts);
                showChecks(finalChecks);
            });
        });
    }

    private void showAccounts(List<Account> loaded) {
        accounts = new ArrayList<>();
        for (Account account : loaded) {
            if (account.isActive()) accounts.add(account);
        }
        List<String> labels = new ArrayList<>();
        for (Account a : accounts) labels.add(Ui.accountLabel(a));
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.item_spinner, labels);
        adapter.setDropDownViewResource(R.layout.item_spinner);
        spinnerAccount.setAdapter(adapter);
        if (accounts.isEmpty()) {
            showError("Open an account first so there's somewhere to deposit the check.");
            buttonDeposit.setEnabled(false);
        } else {
            textError.setVisibility(View.GONE);
            buttonDeposit.setEnabled(true);
        }
    }

    /** "$250.00 · Checking •••• 1234 · Dec 6 · Pending review" for each submitted check. */
    private void showChecks(List<BankApi.CheckDeposit> checks) {
        LinearLayout container = findViewById(R.id.checksContainer);
        container.removeAllViews();
        Map<Long, String> accountNames = new HashMap<>();
        for (Account a : accounts) accountNames.put(a.getAccountId(), a.getDisplayName());
        for (BankApi.CheckDeposit check : checks) {
            TextView row = new TextView(this);
            String status = "pending".equals(check.status) ? "Pending review"
                    : Character.toUpperCase(check.status.charAt(0)) + check.status.substring(1);
            String account = accountNames.containsKey(check.accountId) ? accountNames.get(check.accountId) : "Closed account";
            String date = check.createdAt > 0
                    ? new SimpleDateFormat("MMM d", Locale.US).format(new Date(check.createdAt)) : "";
            row.setText(Ui.money(check.amount) + " · " + account + (date.isEmpty() ? "" : " · " + date) + " · " + status);
            row.setTextColor(getResources().getColor(R.color.text_dark, getTheme()));
            row.setTextSize(14);
            row.setPadding(0, 8, 0, 8);
            container.addView(row);
        }
        TextView empty = findViewById(R.id.textNoChecks);
        empty.setText("You haven't deposited any checks yet.");
        empty.setVisibility(checks.isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------
    // Photos
    // ------------------------------------------------------------------

    private void takePhoto(boolean front) {
        takingFront = front;
        try {
            File folder = new File(getCacheDir(), "checks");
            if (!folder.exists() && !folder.mkdirs()) throw new IllegalStateException("no folder");
            File photo = new File(folder, "check_" + (front ? "front_" : "back_") + System.currentTimeMillis() + ".jpg");
            cameraUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", photo);
            takePicture.launch(cameraUri);
        } catch (Exception e) {
            showError("The camera couldn't be opened. Use Choose photo instead.");
        }
    }

    private void choosePhoto(boolean front) {
        takingFront = front;
        pickPhoto.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                .build());
    }

    private void photoChosen(Uri uri) {
        textError.setVisibility(View.GONE);
        if (takingFront) {
            frontUri = uri;
            imageFront.setImageURI(uri);
            imageFront.setVisibility(View.VISIBLE);
            readAmount(uri);
        } else {
            backUri = uri;
            imageBack.setImageURI(uri);
            imageBack.setVisibility(View.VISIBLE);
        }
    }

    /** Reads the amount from the front photo with ML Kit, to fill in the Amount box. */
    private void readAmount(Uri uri) {
        setStatus("Reading the check…");
        InputImage image;
        try {
            image = InputImage.fromFilePath(this, uri);
        } catch (Exception e) {
            setStatus("The amount couldn't be read from that photo. Please type it below.");
            return;
        }
        recognizer.process(image)
                .addOnSuccessListener(this::fillFromText)
                .addOnFailureListener(e -> setStatus("The amount couldn't be read. Please type it below."));
    }

    private void fillFromText(Text text) {
        List<String> lines = new ArrayList<>();
        for (Text.TextBlock block : text.getTextBlocks()) {
            for (Text.Line line : block.getLines()) lines.add(line.getText());
        }
        CheckParser.Result found = CheckParser.parse(lines);
        if (found.amount == null) {
            setStatus("No amount was found. Please type it below.");
            return;
        }
        editAmount.setText(String.format(Locale.US, "%.2f", found.amount));
        setStatus("Found " + Ui.money(found.amount) + ". Please check it below.");
    }

    private void setStatus(String message) {
        textScanStatus.setText(message);
        textScanStatus.setVisibility(View.VISIBLE);
    }

    /** The photo, shrunk so its longest side is at most MAX_PHOTO_SIDE, as JPEG bytes. */
    private byte[] jpegBytes(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > MAX_PHOTO_SIDE * 2) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap bitmap;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            bitmap = BitmapFactory.decodeStream(in, null, options);
        }
        if (bitmap == null) throw new IllegalStateException("not an image");
        int longest = Math.max(bitmap.getWidth(), bitmap.getHeight());
        if (longest > MAX_PHOTO_SIDE) {
            float scale = MAX_PHOTO_SIDE / (float) longest;
            bitmap = Bitmap.createScaledBitmap(bitmap, Math.round(bitmap.getWidth() * scale),
                    Math.round(bitmap.getHeight() * scale), true);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out);
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // Submit
    // ------------------------------------------------------------------

    private void onSubmit() {
        textError.setVisibility(View.GONE);
        if (frontUri == null || backUri == null) {
            showError(frontUri == null ? "Add a photo of the front of the check." : "Add a photo of the back of the check.");
            return;
        }
        int i = spinnerAccount.getSelectedItemPosition();
        if (i < 0 || i >= accounts.size()) {
            showError("Choose the account to deposit into.");
            return;
        }
        Account account = accounts.get(i);
        double amount = Ui.parseAmount(editAmount.getText().toString());
        if (Double.isNaN(amount) || amount <= 0 || amount > 10000) {
            editAmount.setError("Enter the amount on the check, between $0.01 and $10,000");
            editAmount.requestFocus();
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Submit this check?")
                .setMessage(Ui.money(amount) + " into your " + account.getDisplayName() + ".")
                .setPositiveButton("Submit", (d, w) -> submit(account, amount))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void submit(Account account, double amount) {
        buttonDeposit.setEnabled(false);
        setStatus("Sending the check…");
        String token = session.getToken();
        Uri front = frontUri;
        Uri back = backUri;
        executorService.execute(() -> {
            String message = null;
            Exception problem = null;
            try {
                message = BankApi.submitCheck(token, account.getAccountId(), BankApi.amountText(amount),
                        jpegBytes(front), jpegBytes(back));
            } catch (Exception e) {
                problem = e;
            }
            String finalMessage = message;
            Exception finalProblem = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                buttonDeposit.setEnabled(true);
                textScanStatus.setVisibility(View.GONE);
                if (finalProblem != null) {
                    if (BankApi.isLoginExpired(finalProblem)) loginExpired();
                    else showError(finalProblem instanceof ApiClient.ApiException
                            ? finalProblem.getMessage()
                            : BankApi.problemText(finalProblem, "The check couldn't be sent."));
                    return;
                }
                new AlertDialog.Builder(this)
                        .setTitle("Check submitted")
                        .setMessage(Ui.money(amount) + " into your " + account.getDisplayName() + ".\n\n" + finalMessage
                                + "\n\nKeep the paper check for 14 days, then destroy it.")
                        .setCancelable(false)
                        .setPositiveButton("OK", (d, w) -> finish())
                        .show();
            });
        });
    }

    private void showError(String message) {
        textError.setText(message);
        textError.setVisibility(View.VISIBLE);
    }

    private void loginExpired() {
        Ui.toast(this, "Your login expired. Please log in again.");
        session.logout();
        Ui.goToLogin(this);
    }

    @Override
    protected void onDestroy() {
        executorService.shutdown();
        if (recognizer != null) recognizer.close();
        super.onDestroy();
    }
}