package com.example.onlinebanking_cs160;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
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

/**
 * Deposit or withdraw, using the team backend (the same accounts as the website), so the money
 * shows up on the website too. Transfers have their own screen, TransferActivity.
 *
 * Open with MoveMoneyActivity.open(context, mode, accountId): mode is MODE_DEPOSIT,
 * MODE_WITHDRAW or MODE_TRANSFER, and accountId is the backend id of the account to start with
 * (-1 for the first one).
 */
public class MoveMoneyActivity extends AppCompatActivity {
    public static final String MODE_DEPOSIT = "deposit";
    public static final String MODE_WITHDRAW = "withdraw";
    public static final String MODE_TRANSFER = "transfer";

    private static final String EXTRA_MODE = "mode";
    private static final String EXTRA_ACCOUNT_ID = "account_id";

    public static void open(Context context, String mode, long accountId) {
        if (MODE_TRANSFER.equals(mode)) {
            // Transfers have their own screen
            TransferActivity.open(context, accountId);
            return;
        }
        Intent intent = new Intent(context, MoveMoneyActivity.class);
        intent.putExtra(EXTRA_MODE, mode);
        intent.putExtra(EXTRA_ACCOUNT_ID, accountId);
        context.startActivity(intent);
    }

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private SessionManager session;
    private boolean deposit;
    private long startAccountId;
    private List<Account> accounts = new ArrayList<>();

    private TextView textLoading;
    private Button buttonRetry;
    private View groupForm;
    private Spinner spinnerAccount;
    private EditText editAmount;
    private TextView textError;
    private Button buttonSubmit;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_move_money);

        deposit = !MODE_WITHDRAW.equals(getIntent().getStringExtra(EXTRA_MODE));
        startAccountId = getIntent().getLongExtra(EXTRA_ACCOUNT_ID, -1);
        Ui.setUpScreen(this, deposit ? "Deposit" : "Withdraw");

        session = new SessionManager(this);
        if (!session.isLoggedIn() || session.getToken() == null) {
            Ui.goToLogin(this);
            return;
        }

        textLoading = findViewById(R.id.textLoading);
        buttonRetry = findViewById(R.id.buttonRetry);
        groupForm = findViewById(R.id.groupForm);
        spinnerAccount = findViewById(R.id.spinnerAccount);
        editAmount = findViewById(R.id.editAmount);
        textError = findViewById(R.id.textError);
        buttonSubmit = findViewById(R.id.buttonSubmit);

        ((TextView) findViewById(R.id.textSectionLabel)).setText(deposit ? "DEPOSIT" : "WITHDRAW");
        ((TextView) findViewById(R.id.textTitle)).setText(deposit ? "Add money" : "Take money out");
        ((TextView) findViewById(R.id.labelAccount)).setText(deposit ? "Deposit into" : "Withdraw from");
        buttonSubmit.setText(deposit ? "Deposit" : "Withdraw");

        buttonRetry.setOnClickListener(v -> loadAccounts());
        buttonSubmit.setOnClickListener(v -> onSubmit());
        loadAccounts();
    }

    private void loadAccounts() {
        textLoading.setText("Loading your accounts…");
        textLoading.setVisibility(View.VISIBLE);
        buttonRetry.setVisibility(View.GONE);
        groupForm.setVisibility(View.GONE);
        String token = session.getToken();
        executorService.execute(() -> {
            BankApi.Overview overview = null;
            Exception problem = null;
            try {
                overview = BankApi.loadOverview(token);
            } catch (Exception e) {
                problem = e;
            }
            BankApi.Overview loaded = overview;
            Exception finalProblem = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalProblem != null) {
                    if (BankApi.isLoginExpired(finalProblem)) {
                        loginExpired();
                        return;
                    }
                    textLoading.setText(BankApi.problemText(finalProblem, "Your accounts couldn't be loaded."));
                    buttonRetry.setVisibility(View.VISIBLE);
                    return;
                }
                accounts = new ArrayList<>();
                for (Account account : loaded.accounts) {
                    if (account.isActive()) accounts.add(account);
                }
                if (accounts.isEmpty()) {
                    textLoading.setText("You don't have any open accounts yet. Open one on the Home screen first.");
                    return;
                }
                textLoading.setVisibility(View.GONE);
                groupForm.setVisibility(View.VISIBLE);
                List<String> labels = new ArrayList<>();
                int select = 0;
                for (int i = 0; i < accounts.size(); i++) {
                    labels.add(Ui.accountLabel(accounts.get(i)));
                    if (accounts.get(i).getAccountId() == startAccountId) select = i;
                }
                ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.item_spinner, labels);
                adapter.setDropDownViewResource(R.layout.item_spinner);
                spinnerAccount.setAdapter(adapter);
                spinnerAccount.setSelection(select);
            });
        });
    }

    private void onSubmit() {
        textError.setVisibility(View.GONE);
        int i = spinnerAccount.getSelectedItemPosition();
        if (i < 0 || i >= accounts.size()) {
            showError("Choose an account.");
            return;
        }
        Account account = accounts.get(i);
        double amount = Ui.parseAmount(editAmount.getText().toString());
        if (Double.isNaN(amount) || amount <= 0) {
            editAmount.setError("Enter an amount like 25 or 25.50");
            editAmount.requestFocus();
            return;
        }
        if (!deposit && Math.round(amount * 100) > Math.round(account.getBalance() * 100)) {
            editAmount.setError("That's more than the " + Ui.money(account.getBalance()) + " available");
            editAmount.requestFocus();
            return;
        }

        String verb = deposit ? "Deposit" : "Withdraw";
        new AlertDialog.Builder(this)
                .setTitle(verb + " " + Ui.money(amount) + "?")
                .setMessage((deposit ? "Into" : "From") + " your " + account.getDisplayName() + ".")
                .setPositiveButton(verb, (d, w) -> submit(account, amount))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void submit(Account account, double amount) {
        buttonSubmit.setEnabled(false);
        String token = session.getToken();
        String amountText = BankApi.amountText(amount);
        executorService.execute(() -> {
            Exception problem = null;
            double newBalance = Double.NaN;
            try {
                if (deposit) BankApi.deposit(token, account.getAccountId(), amountText);
                else BankApi.withdraw(token, account.getAccountId(), amountText);
            } catch (Exception e) {
                problem = e;
            }
            if (problem == null) {
                try {
                    // Only to show the new balance; the money already moved
                    newBalance = BankApi.loadAccount(token, account.getAccountId()).account.getBalance();
                } catch (Exception ignored) {
                    // the success message just leaves the balance out
                }
            }
            Exception finalProblem = problem;
            double balance = newBalance;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                buttonSubmit.setEnabled(true);
                if (finalProblem != null) {
                    if (BankApi.isLoginExpired(finalProblem)) loginExpired();
                    else showError(BankApi.problemText(finalProblem, deposit
                            ? "The deposit couldn't be made." : "The withdrawal couldn't be made."));
                    return;
                }
                new AlertDialog.Builder(this)
                        .setTitle(deposit ? "Deposit complete" : "Withdrawal complete")
                        .setMessage(Ui.money(amount) + (deposit ? " was added to " : " was taken from ")
                                + "your " + account.getDisplayName() + "."
                                + (Double.isNaN(balance) ? "" : "\n\nNew balance: " + Ui.money(balance)))
                        .setCancelable(false)
                        .setPositiveButton("Done", (d, w) -> finish())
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
        super.onDestroy();
    }
}