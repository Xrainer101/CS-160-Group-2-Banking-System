package com.example.onlinebanking_cs160;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import database.Account;
import database.Transaction;

/**
 * Details for one account: balance, full account and routing numbers, and its history, loaded
 * from the team backend (the same data as the website). Open with
 * AccountDetailActivity.open(context, accountId), where accountId is the backend's id.
 */
public class AccountDetailActivity extends AppCompatActivity {
    private static final String EXTRA_ACCOUNT_ID = "account_id";

    public static void open(Context context, long accountId) {
        Intent intent = new Intent(context, AccountDetailActivity.class);
        intent.putExtra(EXTRA_ACCOUNT_ID, accountId);
        context.startActivity(intent);
    }

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private SessionManager session;
    private long accountId;
    private Account account;
    private boolean numberShown = false;

    private TextView textAccountNumber;
    private TextView buttonShowNumber;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_account_detail);
        Ui.setUpScreen(this, "Account");

        session = new SessionManager(this);
        accountId = getIntent().getLongExtra(EXTRA_ACCOUNT_ID, -1);
        if (!session.isLoggedIn() || session.getToken() == null) {
            Ui.goToLogin(this);
            return;
        }
        if (accountId <= 0) {
            finish();
            return;
        }

        textAccountNumber = findViewById(R.id.textAccountNumber);
        buttonShowNumber = findViewById(R.id.buttonShowNumber);
        buttonShowNumber.setOnClickListener(v -> {
            numberShown = !numberShown;
            showAccountNumber();
        });

        findViewById(R.id.buttonDeposit).setOnClickListener(v ->
                MoveMoneyActivity.open(this, MoveMoneyActivity.MODE_DEPOSIT, accountId));
        findViewById(R.id.buttonWithdraw).setOnClickListener(v ->
                MoveMoneyActivity.open(this, MoveMoneyActivity.MODE_WITHDRAW, accountId));
        findViewById(R.id.buttonTransfer).setOnClickListener(v ->
                MoveMoneyActivity.open(this, MoveMoneyActivity.MODE_TRANSFER, accountId));
        findViewById(R.id.buttonCloseAccount).setOnClickListener(v -> confirmRemove());
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Reload every time, so the balance is right after coming back from a deposit etc.
        if (session != null && session.getToken() != null && accountId > 0) load();
    }

    private void load() {
        String token = session.getToken();
        executorService.execute(() -> {
            BankApi.AccountDetail detail = null;
            Exception problem = null;
            try {
                detail = BankApi.loadAccount(token, accountId);
            } catch (Exception e) {
                problem = e;
            }
            BankApi.AccountDetail loaded = detail;
            Exception finalProblem = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalProblem != null) {
                    if (BankApi.isLoginExpired(finalProblem)) {
                        loginExpired();
                    } else if (finalProblem instanceof ApiClient.ApiException
                            && ((ApiClient.ApiException) finalProblem).getStatusCode() == 404) {
                        Ui.toast(this, "This account is no longer open.");
                        finish();
                    } else {
                        Ui.toast(this, BankApi.problemText(finalProblem, "This account couldn't be loaded."));
                        if (account == null) finish();
                    }
                    return;
                }
                account = loaded.account;
                show(loaded.transactions);
            });
        });
    }

    private void show(List<Transaction> transactions) {
        ((TextView) findViewById(R.id.headerTitle)).setText(account.getDisplayType() + " account");
        ((TextView) findViewById(R.id.textAccountType)).setText(account.getDisplayType());
        ((TextView) findViewById(R.id.textMaskedNumber)).setText(account.getMaskedNumber());
        ((TextView) findViewById(R.id.textBalance)).setText(Ui.money(account.getBalance()));
        ((TextView) findViewById(R.id.textRoutingNumber)).setText(account.getRoutingNumber());
        showAccountNumber();

        TextView textStatus = findViewById(R.id.textStatus);
        if (!account.isActive()) {
            textStatus.setText(Character.toUpperCase(account.getStatus().charAt(0)) + account.getStatus().substring(1));
            textStatus.setVisibility(View.VISIBLE);
        } else {
            textStatus.setVisibility(View.GONE);
        }

        LinearLayout container = findViewById(R.id.transactionsContainer);
        container.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < transactions.size(); i++) {
            container.addView(Ui.transactionRow(inflater, container, transactions.get(i), i > 0, false));
        }
        findViewById(R.id.textNoTransactions).setVisibility(transactions.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void showAccountNumber() {
        if (account == null) return;
        textAccountNumber.setText(numberShown ? account.getAccountNumber() : account.getMaskedNumber());
        buttonShowNumber.setText(numberShown ? "Hide" : "Show");
    }

    // ------------------------------------------------------------------
    // Remove account (with checks first)
    // ------------------------------------------------------------------

    /**
     * Checks before removing the account:
     *  1. money left -> must be moved out first (offers Transfer / Withdraw); the backend only
     *     closes accounts at $0.00
     *  2. bills paid from it -> they're cancelled first, so they don't fail later
     */
    private void confirmRemove() {
        if (account == null) return;
        if (Math.round(account.getBalance() * 100) != 0) {
            askToMoveMoney();
            return;
        }
        String token = session.getToken();
        executorService.execute(() -> {
            List<BankApi.Bill> billsFromAccount = new ArrayList<>();
            Exception problem = null;
            try {
                for (BankApi.Bill bill : BankApi.loadBills(token)) {
                    if (bill.accountId == accountId && "pending".equals(bill.backendStatus)) billsFromAccount.add(bill);
                }
            } catch (Exception e) {
                problem = e;
            }
            Exception finalProblem = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalProblem != null) {
                    if (BankApi.isLoginExpired(finalProblem)) loginExpired();
                    else Ui.toast(this, BankApi.problemText(finalProblem, "Your bills couldn't be checked."));
                    return;
                }
                showRemovalSummary(billsFromAccount);
            });
        });
    }

    private void askToMoveMoney() {
        new AlertDialog.Builder(this)
                .setTitle("Move your money first")
                .setMessage("This account still has " + Ui.money(account.getBalance())
                        + ". Transfer it to another account or withdraw it, then you can remove the account.")
                .setPositiveButton("Transfer", (d, w) ->
                        MoveMoneyActivity.open(this, MoveMoneyActivity.MODE_TRANSFER, accountId))
                .setNeutralButton("Withdraw", (d, w) ->
                        MoveMoneyActivity.open(this, MoveMoneyActivity.MODE_WITHDRAW, accountId))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showRemovalSummary(List<BankApi.Bill> bills) {
        StringBuilder message = new StringBuilder("Before removing ").append(account.getDisplayName())
                .append(", please check:\n\n✓ No money left in it ($0.00).");
        if (!bills.isEmpty()) {
            message.append("\n\n• ").append(bills.size())
                    .append(bills.size() == 1 ? " bill is" : " bills are").append(" paid from this account:");
            for (BankApi.Bill bill : bills) {
                message.append("\n   – ").append(bill.payment.getPayee()).append(", ")
                        .append(Ui.money(bill.payment.getAmount()))
                        .append(bill.payment.isRecurring() ? " (" + bill.payment.getFrequency() + ")" : "");
            }
            message.append("\n").append(bills.size() == 1 ? "It" : "They").append(" will be cancelled.");
        }
        message.append("\n\nPast activity stays in your history.");

        new AlertDialog.Builder(this)
                .setTitle("Remove " + account.getDisplayName() + "?")
                .setMessage(message.toString())
                .setNegativeButton("Keep account", null)
                .setPositiveButton(bills.isEmpty() ? "Remove account" : "Cancel bills & remove", (d, w) -> remove(bills))
                .show();
    }

    private void remove(List<BankApi.Bill> billsToCancel) {
        String token = session.getToken();
        executorService.execute(() -> {
            Exception problem = null;
            try {
                for (BankApi.Bill bill : billsToCancel) BankApi.cancelBill(token, bill.id);
                BankApi.closeAccount(token, accountId);
            } catch (Exception e) {
                problem = e;
            }
            Exception finalProblem = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalProblem == null) {
                    Ui.toast(this, account.getDisplayName() + " was removed.");
                    finish();
                } else if (BankApi.isLoginExpired(finalProblem)) {
                    loginExpired();
                } else {
                    new AlertDialog.Builder(this)
                            .setTitle("Account not removed")
                            .setMessage(BankApi.problemText(finalProblem, "The account couldn't be removed."))
                            .setPositiveButton("OK", null)
                            .show();
                }
            });
        });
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