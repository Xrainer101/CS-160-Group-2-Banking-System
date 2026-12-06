package com.example.onlinebanking_cs160;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import database.Account;
import database.Transaction;

/**
 * Full transaction history with search, money in/out filter and account filter. The history comes
 * from the team backend (BankApi), so it matches the website.
 */
public class TransactionsActivity extends AppCompatActivity {
    private static final int MAX_TRANSACTIONS = 500;
    private static final int TYPE_ALL = 0, TYPE_IN = 1, TYPE_OUT = 2;

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private List<Transaction> allTransactions = new ArrayList<>();
    private List<Account> accounts = new ArrayList<>();

    private EditText editSearch;
    private Spinner spinnerType;
    private Spinner spinnerAccount;
    private LinearLayout container;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_transactions);
        Ui.setUpScreen(this, "Activity");

        SessionManager session = new SessionManager(this);
        if (!session.isLoggedIn()) {
            Ui.goToLogin(this);
            return;
        }
        String token = session.getToken();

        editSearch = findViewById(R.id.editSearch);
        spinnerType = findViewById(R.id.spinnerType);
        spinnerAccount = findViewById(R.id.spinnerAccount);
        container = findViewById(R.id.transactionsContainer);

        spinnerType.setAdapter(adapter(new String[]{"All activity", "Money in", "Money out"}));

        editSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { applyFilters(); }
        });
        AdapterView.OnItemSelectedListener refilter = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { applyFilters(); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        };
        spinnerType.setOnItemSelectedListener(refilter);
        spinnerAccount.setOnItemSelectedListener(refilter);

        // The same history the website shows, from the team backend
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
                        Ui.toast(this, "Your login expired. Please log in again.");
                        session.logout();
                        Ui.goToLogin(this);
                    } else {
                        TextView empty = findViewById(R.id.textEmpty);
                        empty.setText(BankApi.problemText(finalProblem, "Your activity couldn't be loaded."));
                        empty.setVisibility(View.VISIBLE);
                    }
                    return;
                }
                allTransactions = loaded.transactions.subList(0, Math.min(MAX_TRANSACTIONS, loaded.transactions.size()));
                accounts = loaded.accounts;

                List<String> accountLabels = new ArrayList<>();
                accountLabels.add("All accounts");
                for (Account a : accounts) accountLabels.add(a.getDisplayName());
                spinnerAccount.setAdapter(adapter(accountLabels.toArray(new String[0])));

                applyFilters();
            });
        });
    }

    private ArrayAdapter<String> adapter(String[] items) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.item_spinner, items);
        adapter.setDropDownViewResource(R.layout.item_spinner);
        return adapter;
    }

    private void applyFilters() {
        if (container == null) return;
        String search = editSearch.getText().toString().trim().toLowerCase(Locale.US);
        int type = spinnerType.getSelectedItemPosition();
        int accountIndex = spinnerAccount.getSelectedItemPosition(); // 0 = all accounts
        long accountId = accountIndex > 0 && accountIndex - 1 < accounts.size()
                ? accounts.get(accountIndex - 1).getAccountId() : -1;

        container.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        int shown = 0;
        for (Transaction t : allTransactions) {
            if (type == TYPE_IN && !t.isMoneyIn()) continue;
            if (type == TYPE_OUT && t.isMoneyIn()) continue;
            if (accountId > 0 && accountId != t.getAccountId()) continue;
            if (!search.isEmpty()) {
                String haystack = (t.getDescription() + " " + t.getCategory() + " "
                        + t.getAccountDisplayName()).toLowerCase(Locale.US);
                if (!haystack.contains(search)) continue;
            }
            container.addView(Ui.transactionRow(inflater, container, t, shown > 0, true));
            shown++;
        }

        findViewById(R.id.textEmpty).setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.textResultCount)).setText(
                shown + (shown == 1 ? " transaction" : " transactions"));
    }

    @Override
    protected void onDestroy() {
        executorService.shutdown();
        super.onDestroy();
    }
}