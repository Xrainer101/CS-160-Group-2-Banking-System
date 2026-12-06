package com.example.onlinebanking_cs160;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Transfer screen that uses the team backend instead of the phone's database, so the accounts,
 * balances and transfers are the same ones the website shows. A transfer made here appears on the
 * website right away (and the other way around).
 *
 * Send to:
 *  - My account: another of the user's backend accounts
 *  - Another customer: their 10-digit account number at this bank
 *  - My account at another bank: one of the user's saved external accounts on the backend, or
 *    a new one saved here with "Add a bank account" (POST /api/external-accounts)
 * When: now, or on a future date. Scheduled transfers that have come due are run (the same
 * /api/transfers/process-due call the website makes) each time this screen loads.
 *
 * Every Transfer button in the app opens this screen (MoveMoneyActivity.open with MODE_TRANSFER).
 */
public class TransferActivity extends AppCompatActivity {
    private static final String EXTRA_ACCOUNT_ID = "account_id";

    /** Opens the Transfer screen with this backend account chosen in From (-1: the first one). */
    public static void open(android.content.Context context, long fromAccountId) {
        context.startActivity(new android.content.Intent(context, TransferActivity.class)
                .putExtra(EXTRA_ACCOUNT_ID, fromAccountId));
    }

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private SessionManager session;

    private List<ApiClient.TransferAccount> fromAccounts = new ArrayList<>();
    private List<ApiClient.TransferAccount> toAccounts = new ArrayList<>(); // From list minus the chosen one
    private List<ApiClient.ExternalAccount> externalAccounts = new ArrayList<>();
    private String sendDate; // "yyyy-MM-dd" when "On a date" is chosen

    private TextView textLoading;
    private Button buttonRetry;
    private View groupForm;
    private Spinner spinnerFrom;
    private Spinner spinnerTo;
    private RadioGroup radioSendTo;
    private View groupOwn;
    private View groupCustomer;
    private View groupExternal;
    private View boxExternal;
    private TextView textNoExternal;
    private EditText editCustomerAccount;
    private EditText editCustomerAccountConfirm;
    private RadioGroup radioWhen;
    private TextView textSendDate;
    private EditText editAmount;
    private TextView textError;
    private Button buttonSend;

    // "Add a bank account" form
    private View groupAddExternal;
    private EditText editBankName, editHolderName, editExtRouting, editExtAccount, editExtAccountConfirm, editExtNickname;
    private RadioGroup radioExtType;
    private TextView textExtRoutingCheck, textExtError;
    private Button buttonSaveExternal;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_transfer);
        Ui.setUpScreen(this, "Transfer");

        session = new SessionManager(this);
        if (!session.isLoggedIn() || session.getToken() == null) {
            Ui.goToLogin(this);
            return;
        }

        textLoading = findViewById(R.id.textLoading);
        buttonRetry = findViewById(R.id.buttonRetry);
        groupForm = findViewById(R.id.groupForm);
        spinnerFrom = findViewById(R.id.spinnerFrom);
        spinnerTo = findViewById(R.id.spinnerTo);
        radioSendTo = findViewById(R.id.radioSendTo);
        groupOwn = findViewById(R.id.groupOwn);
        groupCustomer = findViewById(R.id.groupCustomer);
        groupExternal = findViewById(R.id.groupExternal);
        boxExternal = findViewById(R.id.boxExternal);
        textNoExternal = findViewById(R.id.textNoExternal);
        editCustomerAccount = findViewById(R.id.editCustomerAccount);
        editCustomerAccountConfirm = findViewById(R.id.editCustomerAccountConfirm);
        radioWhen = findViewById(R.id.radioWhen);
        textSendDate = findViewById(R.id.textSendDate);
        editAmount = findViewById(R.id.editAmount);
        textError = findViewById(R.id.textError);
        buttonSend = findViewById(R.id.buttonSend);
        groupAddExternal = findViewById(R.id.groupAddExternal);
        editBankName = findViewById(R.id.editBankName);
        editHolderName = findViewById(R.id.editHolderName);
        editExtRouting = findViewById(R.id.editExtRouting);
        editExtAccount = findViewById(R.id.editExtAccount);
        editExtAccountConfirm = findViewById(R.id.editExtAccountConfirm);
        editExtNickname = findViewById(R.id.editExtNickname);
        radioExtType = findViewById(R.id.radioExtType);
        textExtRoutingCheck = findViewById(R.id.textExtRoutingCheck);
        textExtError = findViewById(R.id.textExtError);
        buttonSaveExternal = findViewById(R.id.buttonSaveExternal);

        findViewById(R.id.buttonAddExternal).setOnClickListener(v -> groupAddExternal.setVisibility(
                groupAddExternal.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        buttonSaveExternal.setOnClickListener(v -> saveExternalAccount());
        editExtRouting.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { showRoutingCheck(); }
        });

        buttonRetry.setOnClickListener(v -> loadAccounts());
        radioSendTo.setOnCheckedChangeListener((group, checkedId) -> showSendToChoice());
        radioWhen.setOnCheckedChangeListener((group, checkedId) -> showWhenChoice());
        textSendDate.setOnClickListener(v -> Ui.pickDate(this, sendDate, date -> {
            sendDate = date;
            textSendDate.setText(Ui.friendlyDueDate(date));
        }));
        spinnerFrom.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                fillToAccounts();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        buttonSend.setOnClickListener(v -> onSend());

        loadAccounts();
    }

    // ------------------------------------------------------------------
    // Loading the accounts from the backend
    // ------------------------------------------------------------------

    private void loadAccounts() {
        textLoading.setText("Loading your accounts…");
        textLoading.setVisibility(View.VISIBLE);
        buttonRetry.setVisibility(View.GONE);
        groupForm.setVisibility(View.GONE);

        String token = session.getToken();
        executorService.execute(() -> {
            List<ApiClient.TransferAccount> loaded;
            List<ApiClient.ExternalAccount> external;
            try {
                // Run scheduled transfers that are due first, so the balances are current
                // (a problem here doesn't stop the screen, unless the login expired)
                try {
                    ApiClient.processDueTransfers(token);
                } catch (ApiClient.ApiException e) {
                    if (e.getStatusCode() == 401) throw e;
                }
                loaded = ApiClient.getTransferAccounts(token);
                external = ApiClient.getExternalAccounts(token);
            } catch (Exception e) {
                runOnUiThread(() -> showLoadProblem(e));
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                fromAccounts = new ArrayList<>();
                for (ApiClient.TransferAccount account : loaded) {
                    if (account.isActive()) fromAccounts.add(account);
                }
                externalAccounts = external;
                if (fromAccounts.isEmpty()) {
                    textLoading.setText("You don't have any open accounts to send from yet. "
                            + "Open one on the website first.");
                    return;
                }
                textLoading.setVisibility(View.GONE);
                groupForm.setVisibility(View.VISIBLE);
                spinnerFrom.setAdapter(adapter(accountLabels(fromAccounts)));
                long startId = getIntent().getLongExtra(EXTRA_ACCOUNT_ID, -1);
                for (int i = 0; i < fromAccounts.size(); i++) {
                    if (fromAccounts.get(i).id == startId) spinnerFrom.setSelection(i);
                }
                fillToAccounts();
                fillExternalAccounts(-1);
                showSendToChoice();
                showWhenChoice();
            });
        });
    }

    private void showLoadProblem(Exception e) {
        if (isFinishing() || isDestroyed()) return;
        if (isLoginExpired(e)) {
            loginExpired();
            return;
        }
        textLoading.setText(problemText(e, "Your accounts couldn't be loaded."));
        textLoading.setVisibility(View.VISIBLE);
        buttonRetry.setVisibility(View.VISIBLE);
    }

    /** "To" for My account: every open account except the one chosen in From. */
    private void fillToAccounts() {
        ApiClient.TransferAccount from = selectedFrom();
        toAccounts = new ArrayList<>();
        for (ApiClient.TransferAccount account : fromAccounts) {
            if (from == null || account.id != from.id) toAccounts.add(account);
        }
        spinnerTo.setAdapter(adapter(accountLabels(toAccounts)));
        if (toAccounts.isEmpty() && radioSendTo.getCheckedRadioButtonId() == R.id.radioOwn) {
            showError("You only have one account, so choose Another customer or another bank.");
        } else {
            textError.setVisibility(View.GONE);
        }
    }

    /** Fills "My account at another bank"; selectId picks that account (-1: the first). */
    private void fillExternalAccounts(int selectId) {
        List<String> labels = new ArrayList<>();
        int select = 0;
        for (int i = 0; i < externalAccounts.size(); i++) {
            ApiClient.ExternalAccount account = externalAccounts.get(i);
            labels.add(account.name + " " + account.maskedNumber);
            if (account.id == selectId) select = i;
        }
        Spinner spinnerExternal = findViewById(R.id.spinnerExternal);
        spinnerExternal.setAdapter(adapter(labels));
        if (!labels.isEmpty()) spinnerExternal.setSelection(select);
        boxExternal.setVisibility(externalAccounts.isEmpty() ? View.GONE : View.VISIBLE);
        textNoExternal.setVisibility(externalAccounts.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void showSendToChoice() {
        int checked = radioSendTo.getCheckedRadioButtonId();
        groupOwn.setVisibility(checked == R.id.radioOwn ? View.VISIBLE : View.GONE);
        groupCustomer.setVisibility(checked == R.id.radioCustomer ? View.VISIBLE : View.GONE);
        groupExternal.setVisibility(checked == R.id.radioExternal ? View.VISIBLE : View.GONE);
        textError.setVisibility(View.GONE);
    }

    private void showWhenChoice() {
        boolean onDate = radioWhen.getCheckedRadioButtonId() == R.id.radioOnDate;
        textSendDate.setVisibility(onDate ? View.VISIBLE : View.GONE);
        if (onDate && sendDate == null) {
            sendDate = tomorrow();
            textSendDate.setText(Ui.friendlyDueDate(sendDate));
        }
        buttonSend.setText(onDate ? "Schedule transfer" : "Transfer now");
    }

    // ------------------------------------------------------------------
    // Saving another bank's account
    // ------------------------------------------------------------------

    /** Live hint under the routing number box (the same checksum the backend uses). */
    private void showRoutingCheck() {
        String routing = editExtRouting.getText().toString().trim();
        if (routing.length() < 9) {
            textExtRoutingCheck.setVisibility(View.GONE);
            return;
        }
        textExtRoutingCheck.setText(isOtherBankRouting(routing)
                ? "✓ Valid routing number"
                : database.DatabaseManager.BANK_ROUTING_NUMBER.equals(routing)
                ? "That's Team 2 Bank's routing number. Use Another customer instead."
                : "That isn't a valid routing number. Check the 9 digits.");
        textExtRoutingCheck.setVisibility(View.VISIBLE);
    }

    /** A valid routing number that isn't this bank's (this bank's accounts use Another customer). */
    private static boolean isOtherBankRouting(String routing) {
        return database.DatabaseManager.isValidRoutingNumber(routing)
                && !database.DatabaseManager.BANK_ROUTING_NUMBER.equals(routing);
    }

    private void saveExternalAccount() {
        textExtError.setVisibility(View.GONE);
        String bankName = editBankName.getText().toString().trim();
        String holderName = editHolderName.getText().toString().trim();
        String routing = editExtRouting.getText().toString().trim();
        String account = editExtAccount.getText().toString().trim();
        String again = editExtAccountConfirm.getText().toString().trim();
        String nickname = editExtNickname.getText().toString().trim();
        String type = radioExtType.getCheckedRadioButtonId() == R.id.radioExtSavings ? "savings" : "checking";

        if (bankName.isEmpty()) { editBankName.setError("Enter the bank's name"); editBankName.requestFocus(); return; }
        if (holderName.isEmpty()) { editHolderName.setError("Enter the name on the account"); editHolderName.requestFocus(); return; }
        if (!isOtherBankRouting(routing)) {
            editExtRouting.setError(database.DatabaseManager.BANK_ROUTING_NUMBER.equals(routing)
                    ? "For Team 2 Bank accounts, choose Another customer"
                    : "Enter a valid 9-digit routing number");
            editExtRouting.requestFocus();
            return;
        }
        if (!account.matches("\\d{4,17}")) { editExtAccount.setError("Enter 4 to 17 digits"); editExtAccount.requestFocus(); return; }
        if (!account.equals(again)) { editExtAccountConfirm.setError("The account numbers don't match"); editExtAccountConfirm.requestFocus(); return; }

        buttonSaveExternal.setEnabled(false);
        String token = session.getToken();
        executorService.execute(() -> {
            ApiClient.ExternalAccount saved;
            List<ApiClient.ExternalAccount> refreshed;
            try {
                saved = ApiClient.addExternalAccount(token, bankName, holderName, routing, account, again, type, nickname);
                refreshed = ApiClient.getExternalAccounts(token);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    buttonSaveExternal.setEnabled(true);
                    if (isLoginExpired(e)) {
                        loginExpired();
                    } else {
                        textExtError.setText(problemText(e, "The bank account couldn't be saved."));
                        textExtError.setVisibility(View.VISIBLE);
                    }
                });
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                buttonSaveExternal.setEnabled(true);
                externalAccounts = refreshed;
                fillExternalAccounts(saved.id); // the new account is now chosen
                groupAddExternal.setVisibility(View.GONE);
                for (EditText box : new EditText[]{editBankName, editHolderName, editExtRouting,
                        editExtAccount, editExtAccountConfirm, editExtNickname}) {
                    box.setText("");
                }
                Ui.toast(this, "Saved " + saved.name + " " + saved.maskedNumber + ".");
            });
        });
    }

    // ------------------------------------------------------------------
    // Sending
    // ------------------------------------------------------------------

    private void onSend() {
        textError.setVisibility(View.GONE);
        ApiClient.TransferAccount from = selectedFrom();
        if (from == null) {
            showError("Choose the account to send from.");
            return;
        }

        double amount = Ui.parseAmount(editAmount.getText().toString());
        if (Double.isNaN(amount) || amount <= 0) {
            editAmount.setError("Enter an amount like 25 or 25.50");
            editAmount.requestFocus();
            return;
        }
        boolean now = radioWhen.getCheckedRadioButtonId() != R.id.radioOnDate;
        if (now && Math.round(amount * 100) > Math.round(from.balance * 100)) {
            editAmount.setError("That's more than the " + Ui.money(from.balance) + " available");
            editAmount.requestFocus();
            return;
        }
        String scheduledFor = now ? null : sendDate;
        if (!now && (sendDate == null || sendDate.compareTo(tomorrow()) < 0)) {
            showError("Choose a date after today, or choose Now.");
            return;
        }

        JSONObject destination;
        String toText;
        try {
            int checked = radioSendTo.getCheckedRadioButtonId();
            if (checked == R.id.radioOwn) {
                int i = spinnerTo.getSelectedItemPosition();
                if (i < 0 || i >= toAccounts.size()) {
                    showError("Choose the account to send to.");
                    return;
                }
                ApiClient.TransferAccount to = toAccounts.get(i);
                destination = ApiClient.toOwnAccount(to.id);
                toText = "your " + to.name + " " + to.maskedNumber;
            } else if (checked == R.id.radioCustomer) {
                String number = editCustomerAccount.getText().toString().trim();
                String again = editCustomerAccountConfirm.getText().toString().trim();
                if (!number.matches("\\d{10}")) {
                    editCustomerAccount.setError("Enter their 10-digit account number");
                    editCustomerAccount.requestFocus();
                    return;
                }
                if (!number.equals(again)) {
                    editCustomerAccountConfirm.setError("The account numbers don't match");
                    editCustomerAccountConfirm.requestFocus();
                    return;
                }
                destination = ApiClient.toBankCustomer(number);
                toText = "account •••• " + number.substring(6);
            } else {
                int i = ((Spinner) findViewById(R.id.spinnerExternal)).getSelectedItemPosition();
                if (externalAccounts.isEmpty() || i < 0 || i >= externalAccounts.size()) {
                    showError("You don't have any accounts at other banks saved yet.");
                    return;
                }
                ApiClient.ExternalAccount to = externalAccounts.get(i);
                destination = ApiClient.toExternalAccount(to.id);
                toText = to.name + " " + to.maskedNumber;
            }
        } catch (Exception e) {
            showError("The transfer couldn't be prepared. Please try again.");
            return;
        }

        // Send the amount as text ("25.50") so it reaches the backend exactly
        String amountText = BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP).toPlainString();
        String when = now ? "now" : "on " + Ui.friendlyDueDate(sendDate);
        new AlertDialog.Builder(this)
                .setTitle(now ? "Send this transfer?" : "Schedule this transfer?")
                .setMessage("Send " + Ui.money(amount) + " from your " + from.name + " " + from.maskedNumber
                        + " to " + toText + " " + when + ".")
                .setPositiveButton(now ? "Send" : "Schedule", (d, w) ->
                        send(from, destination, amountText, scheduledFor, amount, toText))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void send(ApiClient.TransferAccount from, JSONObject destination, String amountText,
                      String scheduledFor, double amount, String toText) {
        buttonSend.setEnabled(false);
        String token = session.getToken();
        executorService.execute(() -> {
            String status;
            try {
                status = ApiClient.transfer(token, from.id, destination, amountText, scheduledFor);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    buttonSend.setEnabled(true);
                    if (isLoginExpired(e)) {
                        loginExpired();
                    } else {
                        showError(problemText(e, "The transfer couldn't be sent."));
                    }
                });
                return;
            }
            String finalStatus = status;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                buttonSend.setEnabled(true);
                boolean pending = "pending".equals(finalStatus);
                new AlertDialog.Builder(this)
                        .setTitle(pending ? "Transfer scheduled" : "Transfer sent")
                        .setMessage(Ui.money(amount) + (pending
                                ? " will be sent to " + toText + " on " + Ui.friendlyDueDate(scheduledFor) + "."
                                : " was sent to " + toText + ".")
                                + "\n\nIt also shows on the website.")
                        .setCancelable(false)
                        .setPositiveButton("Done", (d, w) -> finish())
                        .setNegativeButton("Send another", (d, w) -> {
                            editAmount.setText("");
                            loadAccounts(); // fresh balances
                        })
                        .show();
            });
        });
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private ApiClient.TransferAccount selectedFrom() {
        int i = spinnerFrom.getSelectedItemPosition();
        return i >= 0 && i < fromAccounts.size() ? fromAccounts.get(i) : null;
    }

    /** "Everyday Checking •••• 1234 · $820.50" */
    private static List<String> accountLabels(List<ApiClient.TransferAccount> accounts) {
        List<String> labels = new ArrayList<>();
        for (ApiClient.TransferAccount account : accounts) {
            labels.add(account.name + " " + account.maskedNumber + " · " + Ui.money(account.balance));
        }
        return labels;
    }

    private ArrayAdapter<String> adapter(List<String> labels) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.item_spinner, labels);
        adapter.setDropDownViewResource(R.layout.item_spinner);
        return adapter;
    }

    private static String tomorrow() {
        Calendar day = Calendar.getInstance();
        day.add(Calendar.DAY_OF_MONTH, 1);
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(day.getTime());
    }

    private static boolean isLoginExpired(Exception e) {
        return e instanceof ApiClient.ApiException && ((ApiClient.ApiException) e).getStatusCode() == 401;
    }

    /** The Auth0 login token expired (or was rejected): log in again. */
    private void loginExpired() {
        Ui.toast(this, "Your login expired. Please log in again.");
        session.logout();
        Ui.goToLogin(this);
    }

    /** The backend's own message, or a plain one if the backend couldn't be reached. */
    private static String problemText(Exception e, String fallback) {
        if (e instanceof ApiClient.ApiException && e.getMessage() != null && !e.getMessage().isEmpty()) {
            return e.getMessage();
        }
        return fallback + " Make sure the backend is running and you're online, then try again.";
    }

    private void showError(String message) {
        textError.setText(message);
        textError.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onDestroy() {
        executorService.shutdown();
        super.onDestroy();
    }
}