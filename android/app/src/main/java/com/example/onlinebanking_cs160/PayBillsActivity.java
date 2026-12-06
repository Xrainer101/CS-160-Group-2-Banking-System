package com.example.onlinebanking_cs160;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import database.Account;
import database.DatabaseManager;

/**
 * Pay Bills: schedule a bill (once, weekly or monthly) and see the upcoming ones. Bills are saved
 * on the team backend (BankApi), so they're the same ones the website shows, and the backend pays
 * them on their date. Failed payments can be tried again; any bill can be cancelled.
 */
public class PayBillsActivity extends AppCompatActivity {
    private static final String[] FREQUENCY_LABELS = {"One time", "Every week", "Every month"};
    private static final String[] FREQUENCIES = {"once", "weekly", "monthly"};

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private SessionManager session;
    private List<Account> accounts = new ArrayList<>();
    private String paymentDate = DatabaseManager.today();

    private TextView textLoading;
    private Button buttonRetry;
    private View groupForm;
    private View groupUpcoming;
    private EditText editPayee;
    private EditText editAmount;
    private EditText editMemo;
    private Spinner spinnerCategory;
    private Spinner spinnerFrom;
    private Spinner spinnerFrequency;
    private TextView textDate;
    private TextView textError;
    private Button buttonSchedule;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_pay_bills);
        Ui.setUpScreen(this, "Pay Bills");

        session = new SessionManager(this);
        if (!session.isLoggedIn() || session.getToken() == null) {
            Ui.goToLogin(this);
            return;
        }

        textLoading = findViewById(R.id.textLoading);
        buttonRetry = findViewById(R.id.buttonRetry);
        groupForm = findViewById(R.id.groupForm);
        groupUpcoming = findViewById(R.id.groupUpcoming);
        editPayee = findViewById(R.id.editPayee);
        editAmount = findViewById(R.id.editAmount);
        editMemo = findViewById(R.id.editMemo);
        spinnerCategory = findViewById(R.id.spinnerCategory);
        spinnerFrom = findViewById(R.id.spinnerFrom);
        spinnerFrequency = findViewById(R.id.spinnerFrequency);
        textDate = findViewById(R.id.textDate);
        textError = findViewById(R.id.textError);
        buttonSchedule = findViewById(R.id.buttonSchedule);

        spinnerCategory.setAdapter(adapter(BankApi.BILL_CATEGORIES));
        spinnerFrequency.setAdapter(adapter(FREQUENCY_LABELS));
        textDate.setText(Ui.friendlyDueDate(paymentDate));
        textDate.setOnClickListener(v -> Ui.pickDate(this, paymentDate, date -> {
            paymentDate = date;
            textDate.setText(Ui.friendlyDueDate(date));
        }));
        buttonRetry.setOnClickListener(v -> load());
        buttonSchedule.setOnClickListener(v -> onSchedule());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (session != null && session.getToken() != null) load();
    }

    // ------------------------------------------------------------------
    // Loading
    // ------------------------------------------------------------------

    private void load() {
        textLoading.setText("Loading your accounts and bills…");
        textLoading.setVisibility(View.VISIBLE);
        buttonRetry.setVisibility(View.GONE);
        String token = session.getToken();
        executorService.execute(() -> {
            List<Account> loadedAccounts = null;
            List<BankApi.Bill> bills = null;
            Exception problem = null;
            try {
                BankApi.processDue(token); // pay anything that's due before showing the list
                loadedAccounts = BankApi.loadOverview(token).accounts;
                bills = BankApi.loadBills(token);
            } catch (Exception e) {
                problem = e;
            }
            List<Account> finalAccounts = loadedAccounts;
            List<BankApi.Bill> finalBills = bills;
            Exception finalProblem = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalProblem != null) {
                    if (BankApi.isLoginExpired(finalProblem)) {
                        loginExpired();
                        return;
                    }
                    textLoading.setText(BankApi.problemText(finalProblem, "Your bills couldn't be loaded."));
                    buttonRetry.setVisibility(View.VISIBLE);
                    return;
                }
                textLoading.setVisibility(View.GONE);
                showAccounts(finalAccounts);
                showBills(finalBills);
            });
        });
    }

    private void showAccounts(List<Account> loaded) {
        long chosenId = selectedAccountId();
        accounts = new ArrayList<>();
        for (Account account : loaded) {
            if (account.isActive()) accounts.add(account);
        }
        List<String> labels = new ArrayList<>();
        int select = 0;
        for (int i = 0; i < accounts.size(); i++) {
            labels.add(Ui.accountLabel(accounts.get(i)));
            if (accounts.get(i).getAccountId() == chosenId) select = i;
        }
        spinnerFrom.setAdapter(adapter(labels.toArray(new String[0])));
        if (!accounts.isEmpty()) spinnerFrom.setSelection(select);

        groupForm.setVisibility(View.VISIBLE);
        if (accounts.isEmpty()) {
            showError("Open an account first so there's somewhere to pay bills from.");
            buttonSchedule.setEnabled(false);
        } else {
            buttonSchedule.setEnabled(true);
        }
    }

    private void showBills(List<BankApi.Bill> bills) {
        List<BankApi.Bill> upcoming = new ArrayList<>();
        for (BankApi.Bill bill : bills) {
            if (bill.isUpcoming()) upcoming.add(bill);
        }
        upcoming.sort((a, b) -> a.payment.getDueDate().compareTo(b.payment.getDueDate()));

        groupUpcoming.setVisibility(View.VISIBLE);
        LinearLayout container = findViewById(R.id.paymentsContainer);
        container.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < upcoming.size(); i++) {
            BankApi.Bill bill = upcoming.get(i);
            View row = Ui.paymentRow(inflater, container, bill.payment, i > 0);
            row.setOnClickListener(v -> showBillOptions(bill));
            container.addView(row);
        }
        findViewById(R.id.textNoPayments).setVisibility(upcoming.isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------
    // Scheduling
    // ------------------------------------------------------------------

    private void onSchedule() {
        textError.setVisibility(View.GONE);
        String payee = editPayee.getText().toString().trim();
        if (payee.isEmpty()) {
            editPayee.setError("Enter who you're paying");
            editPayee.requestFocus();
            return;
        }
        double amount = Ui.parseAmount(editAmount.getText().toString());
        if (Double.isNaN(amount) || amount <= 0 || amount > 100000) {
            editAmount.setError("Enter an amount between $0.01 and $100,000");
            editAmount.requestFocus();
            return;
        }
        int accountIndex = spinnerFrom.getSelectedItemPosition();
        if (accountIndex < 0 || accountIndex >= accounts.size()) {
            showError("Choose the account to pay from.");
            return;
        }
        if (paymentDate.compareTo(DatabaseManager.today()) < 0) {
            showError("Choose today or a future payment date.");
            return;
        }
        Account from = accounts.get(accountIndex);
        String category = BankApi.BILL_CATEGORIES[Math.max(0, spinnerCategory.getSelectedItemPosition())];
        int frequencyIndex = Math.max(0, spinnerFrequency.getSelectedItemPosition());
        String frequency = FREQUENCIES[frequencyIndex];
        String memo = editMemo.getText().toString().trim();

        String when = "once".equals(frequency) ? "on " + Ui.friendlyDueDate(paymentDate)
                : FREQUENCY_LABELS[frequencyIndex].toLowerCase(java.util.Locale.US) + ", starting "
                + Ui.friendlyDueDate(paymentDate);
        new AlertDialog.Builder(this)
                .setTitle("Schedule this payment?")
                .setMessage("Pay " + Ui.money(amount) + " to " + payee + " " + when + ", from your "
                        + from.getDisplayName() + ".")
                .setPositiveButton("Schedule", (d, w) -> schedule(from, payee, category, amount, frequency, memo))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void schedule(Account from, String payee, String category, double amount, String frequency, String memo) {
        buttonSchedule.setEnabled(false);
        String token = session.getToken();
        String date = paymentDate;
        executorService.execute(() -> {
            Exception problem = null;
            try {
                BankApi.scheduleBill(token, from.getAccountId(), payee, category, BankApi.amountText(amount),
                        date, frequency, memo);
                // A bill dated today is paid right away
                if (DatabaseManager.today().equals(date)) BankApi.processDue(token);
            } catch (Exception e) {
                problem = e;
            }
            Exception finalProblem = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                buttonSchedule.setEnabled(true);
                if (finalProblem != null) {
                    if (BankApi.isLoginExpired(finalProblem)) loginExpired();
                    else showError(BankApi.problemText(finalProblem, "The payment couldn't be scheduled."));
                    return;
                }
                Ui.toast(this, "Payment to " + payee + " scheduled.");
                editPayee.setText("");
                editAmount.setText("");
                editMemo.setText("");
                paymentDate = DatabaseManager.today();
                textDate.setText(Ui.friendlyDueDate(paymentDate));
                load();
            });
        });
    }

    // ------------------------------------------------------------------
    // Tapping a bill
    // ------------------------------------------------------------------

    private void showBillOptions(BankApi.Bill bill) {
        boolean failed = "failed".equals(bill.backendStatus);
        String details = Ui.money(bill.payment.getAmount()) + " to " + bill.payment.getPayee()
                + " · " + bill.category
                + (bill.payment.isRecurring() ? " · " + bill.payment.getFrequency() : "")
                + "\nFrom " + bill.payment.getAccountDisplayName()
                + (bill.payment.getMemo() == null ? "" : "\nMemo: " + bill.payment.getMemo())
                + (failed && bill.payment.getFailureReason() != null
                ? "\n\nThis payment failed: " + bill.payment.getFailureReason() : "");

        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(bill.payment.getPayee())
                .setMessage(details)
                .setNegativeButton("Close", null);
        if (failed) {
            dialog.setPositiveButton("Try again now", (d, w) -> retry(bill));
        }
        if ("pending".equals(bill.backendStatus)) {
            dialog.setPositiveButton(bill.payment.isRecurring() ? "Stop this bill" : "Cancel payment",
                    (d, w) -> confirmCancel(bill));
        }
        dialog.show();
    }

    private void confirmCancel(BankApi.Bill bill) {
        new AlertDialog.Builder(this)
                .setTitle(bill.payment.isRecurring() ? "Stop paying " + bill.payment.getPayee() + "?" : "Cancel this payment?")
                .setMessage(bill.payment.isRecurring()
                        ? "No more payments will be made to " + bill.payment.getPayee() + "."
                        : Ui.money(bill.payment.getAmount()) + " to " + bill.payment.getPayee() + " won't be paid.")
                .setPositiveButton(bill.payment.isRecurring() ? "Stop bill" : "Cancel payment", (d, w) -> cancel(bill))
                .setNegativeButton("Keep it", null)
                .show();
    }

    private void cancel(BankApi.Bill bill) {
        String token = session.getToken();
        executorService.execute(() -> {
            Exception problem = null;
            try {
                BankApi.cancelBill(token, bill.id);
            } catch (Exception e) {
                problem = e;
            }
            Exception finalProblem = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalProblem != null) {
                    if (BankApi.isLoginExpired(finalProblem)) loginExpired();
                    else Ui.toast(this, BankApi.problemText(finalProblem, "The bill couldn't be cancelled."));
                    return;
                }
                Ui.toast(this, "Payment to " + bill.payment.getPayee() + " cancelled.");
                load();
            });
        });
    }

    private void retry(BankApi.Bill bill) {
        String token = session.getToken();
        executorService.execute(() -> {
            String failure = null;
            Exception problem = null;
            try {
                failure = BankApi.retryBill(token, bill.occurrenceId);
            } catch (Exception e) {
                problem = e;
            }
            String finalFailure = failure;
            Exception finalProblem = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalProblem != null) {
                    if (BankApi.isLoginExpired(finalProblem)) loginExpired();
                    else Ui.toast(this, BankApi.problemText(finalProblem, "The payment couldn't be retried."));
                } else if (finalFailure != null) {
                    new AlertDialog.Builder(this)
                            .setTitle("Payment failed again")
                            .setMessage(finalFailure)
                            .setPositiveButton("OK", null)
                            .show();
                } else {
                    Ui.toast(this, "Paid " + Ui.money(bill.payment.getAmount()) + " to " + bill.payment.getPayee() + ".");
                }
                load();
            });
        });
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private long selectedAccountId() {
        int i = spinnerFrom.getSelectedItemPosition();
        return i >= 0 && i < accounts.size() ? accounts.get(i).getAccountId() : -1;
    }

    private ArrayAdapter<String> adapter(String[] items) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.item_spinner, items);
        adapter.setDropDownViewResource(R.layout.item_spinner);
        return adapter;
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
        super.onDestroy();
    }
}