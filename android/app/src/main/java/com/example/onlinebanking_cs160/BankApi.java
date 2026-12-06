package com.example.onlinebanking_cs160;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import database.Account;
import database.ScheduledPayment;
import database.Transaction;

/**
 * The app's accounts, history, deposits, withdrawals, bills and check deposits, loaded from and
 * saved to the team backend: the same data the website shows. Signing in on the app and on the
 * website shows the same, up-to-date information.
 *
 * Results come back as the app's usual objects (Account, Transaction, ScheduledPayment), so the
 * screens draw them the same way as before. Every method makes a network call: run it on a
 * background thread. Problems throw ApiClient.ApiException with the backend's message; status 401
 * means the login expired (see isLoginExpired).
 *
 * Transfers are in ApiClient (getTransferAccounts, transfer, ...), used by TransferActivity.
 */
final class BankApi {
    private BankApi() { }

    // ------------------------------------------------------------------
    // Accounts and history
    // ------------------------------------------------------------------

    /** Everything Home and Activity show: open accounts and their history (newest first). */
    static class Overview {
        final List<Account> accounts = new ArrayList<>();
        final List<Transaction> transactions = new ArrayList<>();
    }

    /** One account with its full account number, routing number and history. */
    static class AccountDetail {
        Account account;
        final List<Transaction> transactions = new ArrayList<>();
    }

    /** GET /api/accounts: the user's open accounts and all their transactions. */
    static Overview loadOverview(String token) throws Exception {
        JSONObject json = ApiClient.sendJson("GET", "/api/accounts", token, null, "Your accounts couldn't be loaded");
        Overview overview = new Overview();
        Map<Long, Account> byId = new HashMap<>();
        JSONArray accounts = json.optJSONArray("accounts");
        if (accounts != null) {
            for (int i = 0; i < accounts.length(); i++) {
                Account account = toAccount(accounts.getJSONObject(i));
                overview.accounts.add(account);
                byId.put(account.getAccountId(), account);
            }
        }
        addTransactions(json.optJSONArray("transactions"), byId, overview.transactions);
        return overview;
    }

    /** GET /api/accounts/{id}: one account (with the full numbers) and its history. */
    static AccountDetail loadAccount(String token, long accountId) throws Exception {
        JSONObject json = ApiClient.sendJson("GET", "/api/accounts/" + accountId, token, null,
                "This account couldn't be loaded");
        AccountDetail detail = new AccountDetail();
        detail.account = toAccount(json.getJSONObject("account"));
        Map<Long, Account> byId = new HashMap<>();
        byId.put(detail.account.getAccountId(), detail.account);
        addTransactions(json.optJSONArray("transactions"), byId, detail.transactions);
        return detail;
    }

    /** POST /api/accounts: opens a new $0.00 checking or savings account. */
    static void openAccount(String token, String accountType) throws Exception {
        ApiClient.sendJson("POST", "/api/accounts", token, new JSONObject().put("account_type", accountType),
                "The account couldn't be opened");
    }

    /** POST /api/accounts/{id}/close: only works at $0.00 (otherwise "Move your money first"). */
    static void closeAccount(String token, long accountId) throws Exception {
        ApiClient.sendJson("POST", "/api/accounts/" + accountId + "/close", token, null,
                "The account couldn't be closed");
    }

    /** POST /api/accounts/{id}/deposit. amount is text like "25.50". */
    static void deposit(String token, long accountId, String amount) throws Exception {
        ApiClient.sendJson("POST", "/api/accounts/" + accountId + "/deposit", token,
                new JSONObject().put("amount", amount), "The deposit couldn't be made");
    }

    /** POST /api/accounts/{id}/withdraw. amount is text like "25.50". */
    static void withdraw(String token, long accountId, String amount) throws Exception {
        ApiClient.sendJson("POST", "/api/accounts/" + accountId + "/withdraw", token,
                new JSONObject().put("amount", amount), "The withdrawal couldn't be made");
    }

    /**
     * Pays bills and sends scheduled transfers that are due (the website does the same when it
     * loads). Problems are ignored, except an expired login, so the screen still loads.
     */
    static void processDue(String token) throws Exception {
        try {
            ApiClient.processDueTransfers(token);
        } catch (ApiClient.ApiException e) {
            if (e.getStatusCode() == 401) throw e;
        } catch (Exception offlineOrOther) {
            // the next call reports it
        }
    }

    // ------------------------------------------------------------------
    // Bills
    // ------------------------------------------------------------------

    /** Bill categories the backend accepts, in the order the website shows them. */
    static final String[] BILL_CATEGORIES = {"Utilities", "Rent / Mortgage", "Internet / Phone", "Insurance",
            "Credit Card", "Subscriptions", "Other"};

    /** A bill from the backend: the payment row (for display) plus what retry needs. */
    static class Bill {
        final ScheduledPayment payment;
        final long id;           // the bill (series) id, for cancelling
        final long occurrenceId; // this payment's id, for "Try again"
        final long accountId;    // the backend account it's paid from
        final String category;
        final String backendStatus; // pending, completed, failed or cancelled

        Bill(ScheduledPayment payment, long id, long occurrenceId, long accountId, String category,
             String backendStatus) {
            this.payment = payment;
            this.id = id;
            this.occurrenceId = occurrenceId;
            this.accountId = accountId;
            this.category = category;
            this.backendStatus = backendStatus;
        }

        /** Still coming up (or failed and waiting for "Try again"). */
        boolean isUpcoming() {
            return "pending".equals(backendStatus) || "failed".equals(backendStatus);
        }
    }

    /** GET /api/bills: every bill, the next (or last) payment of each. */
    static List<Bill> loadBills(String token) throws Exception {
        JSONArray array = ApiClient.sendJsonArray("/api/bills", token, "Your bills couldn't be loaded");
        List<Bill> bills = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) bills.add(toBill(array.getJSONObject(i)));
        return bills;
    }

    /**
     * POST /api/bills. frequency is "once", "weekly" or "monthly"; paymentDate is "yyyy-MM-dd"
     * (today or later); category is one of BILL_CATEGORIES.
     */
    static Bill scheduleBill(String token, long accountId, String name, String category, String amount,
                             String paymentDate, String frequency, String memo) throws Exception {
        JSONObject body = new JSONObject()
                .put("source_account_id", accountId)
                .put("name", name)
                .put("category", category)
                .put("amount", amount)
                .put("payment_date", paymentDate)
                .put("frequency", frequency)
                .put("memo", memo == null ? "" : memo);
        return toBill(ApiClient.sendJson("POST", "/api/bills", token, body, "The bill couldn't be saved"));
    }

    /** DELETE /api/bills/{id}: cancels the bill's upcoming payments. */
    static void cancelBill(String token, long billId) throws Exception {
        ApiClient.send("DELETE", "/api/bills/" + billId, token, null, "The bill couldn't be cancelled");
    }

    /** POST /api/bills/occurrences/{id}/retry. Returns null if it was paid, otherwise why not. */
    static String retryBill(String token, long occurrenceId) throws Exception {
        JSONObject result = ApiClient.sendJson("POST", "/api/bills/occurrences/" + occurrenceId + "/retry", token,
                null, "The payment couldn't be retried");
        return "completed".equals(result.optString("status")) ? null
                : result.optString("failureReason", "The payment failed again.");
    }

    // ------------------------------------------------------------------
    // Check deposits
    // ------------------------------------------------------------------

    /** A submitted check: amount, status ("pending" while it's reviewed) and when. */
    static class CheckDeposit {
        final long accountId;
        final double amount;
        final String status;
        final long createdAt;

        CheckDeposit(long accountId, double amount, String status, long createdAt) {
            this.accountId = accountId;
            this.amount = amount;
            this.status = status;
            this.createdAt = createdAt;
        }
    }

    /**
     * POST /api/check-deposits with photos of the front and back. The backend records the check
     * for review; returns its message (it says whether money was added).
     */
    static String submitCheck(String token, long accountId, String amount, byte[] frontJpeg, byte[] backJpeg)
            throws Exception {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("account_id", String.valueOf(accountId));
        fields.put("amount", amount);
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("front_image", frontJpeg);
        files.put("back_image", backJpeg);
        JSONObject result = ApiClient.sendMultipart("/api/check-deposits", token, fields, files,
                "The check couldn't be submitted");
        return result.optString("message", "Check submitted.");
    }

    /** GET /api/check-deposits: the user's submitted checks, newest first. */
    static List<CheckDeposit> loadCheckDeposits(String token) throws Exception {
        JSONObject json = ApiClient.sendJson("GET", "/api/check-deposits", token, null,
                "Your check deposits couldn't be loaded");
        List<CheckDeposit> deposits = new ArrayList<>();
        JSONArray array = json.optJSONArray("deposits");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject d = array.getJSONObject(i);
                deposits.add(new CheckDeposit(d.optLong("account_id"), d.getDouble("amount"),
                        d.optString("status", "pending"), parseIsoTime(d.optString("created_at", ""))));
            }
        }
        return deposits;
    }

    // ------------------------------------------------------------------
    // Shared helpers for the screens
    // ------------------------------------------------------------------

    /** 25.5 -> "25.50": sends the exact amount, never "25.499999". */
    static String amountText(double amount) {
        return BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** True if the backend said the login (Auth0 token) expired: log in again. */
    static boolean isLoginExpired(Exception e) {
        return e instanceof ApiClient.ApiException && ((ApiClient.ApiException) e).getStatusCode() == 401;
    }

    /** The backend's own message, or a plain one if the backend couldn't be reached. */
    static String problemText(Exception e, String fallback) {
        if (e instanceof ApiClient.ApiException && e.getMessage() != null && !e.getMessage().isEmpty()) {
            return e.getMessage();
        }
        return fallback + " Make sure the backend is running and you're online, then try again.";
    }

    // ------------------------------------------------------------------
    // Turning backend JSON into the app's objects
    // ------------------------------------------------------------------

    /**
     * {"id", "number": "•••• 1234", "account_type", "balance", "status"} (+ "account_number" and
     * "routing_number" on the detail call) -> Account. The account list only has the last 4
     * digits; that's all the screens show anyway.
     */
    private static Account toAccount(JSONObject a) throws JSONException {
        String fullNumber = a.optString("account_number", "");
        String number = !fullNumber.isEmpty() ? fullNumber : a.optString("number", "").replaceAll("[^0-9]", "");
        return new Account(a.getLong("id"), 0, number, a.optString("routing_number", "123456789"),
                a.optString("account_type", Account.TYPE_CHECKING), a.getDouble("balance"),
                a.optString("status", Account.STATUS_ACTIVE));
    }

    /**
     * Backend transactions -> Transaction. Completed ones are shown as usual; a scheduled transfer
     * says when it will go; a failed one says it failed. Bill payments that haven't happened yet
     * aren't history (they're on Pay Bills), and cancelled ones are left out.
     */
    private static void addTransactions(JSONArray array, Map<Long, Account> accounts, List<Transaction> out) throws JSONException {
        if (array == null) return;
        for (int i = 0; i < array.length(); i++) {
            JSONObject t = array.getJSONObject(i);
            String status = t.optString("status", "completed");
            String backendType = t.optString("transaction_type", "");
            boolean bill = "Bill Payment".equals(t.optString("category"));
            if ("cancelled".equals(status) || (bill && "pending".equals(status))) continue;

            String type = bill ? Transaction.TYPE_BILL_PAYMENT : backendType;
            String description = t.optString("name", "");
            if ("pending".equals(status)) {
                String when = t.optString("scheduled_for", "");
                long millis = parseUtc(when);
                description = description + " · scheduled for "
                        + (millis > 0 ? new SimpleDateFormat("MMM d", Locale.US).format(new java.util.Date(millis)) : "later");
            } else if ("failed".equals(status)) {
                String reason = t.optString("failure_reason", "");
                description = description + " · failed" + (reason.isEmpty() || "null".equals(reason) ? "" : ": " + reason);
            }

            long accountId = t.optLong("account", -1);
            Account account = accounts.get(accountId);
            out.add(new Transaction(t.optLong("id"), account == null ? "" : account.getAccountNumber(),
                    account == null ? "" : account.getAccountType(), type, Math.abs(t.getDouble("amount")),
                    null, description, parseUtc(t.optString("timestamp", ""))).withAccountId(accountId));
        }
    }

    /**
     * {"id", "occurrenceId", "accountId", "name", "amount", "date", "category", "frequency", "memo",
     * "status", "failureReason", "sourceAccountLabel": "Checking •••• 1234"} -> Bill
     */
    private static Bill toBill(JSONObject b) throws JSONException {
        String backendStatus = b.optString("status", "pending");
        String status;
        switch (backendStatus) {
            case "failed": status = ScheduledPayment.STATUS_FAILED; break;
            case "completed": status = ScheduledPayment.STATUS_PAID; break;
            case "cancelled": status = ScheduledPayment.STATUS_CANCELLED; break;
            default: status = ScheduledPayment.STATUS_SCHEDULED; break;
        }
        String label = b.optString("sourceAccountLabel", "");
        String accountType = label.toLowerCase(Locale.US).startsWith("savings") ? Account.TYPE_SAVINGS : Account.TYPE_CHECKING;
        String last4 = label.replaceAll("[^0-9]", "");
        String reason = b.optString("failureReason", "");
        String memo = b.optString("memo", "");
        ScheduledPayment payment = new ScheduledPayment(b.getLong("id"), b.optString("name", "Bill"),
                b.getDouble("amount"), b.optString("date", b.optString("paymentDate", "")), status,
                reason.isEmpty() || "null".equals(reason) ? null : reason, last4, accountType,
                b.optString("frequency", ScheduledPayment.FREQUENCY_ONCE), 1, ScheduledPayment.KIND_BILL,
                null, null, memo.isEmpty() || "null".equals(memo) ? null : memo);
        return new Bill(payment, b.getLong("id"), b.optLong("occurrenceId", b.getLong("id")),
                b.optLong("accountId", -1), b.optString("category", "Other"), backendStatus);
    }

    /** "2026-12-06 18:30:00" (UTC, how the backend stores times) -> millis. 0 if it can't be read. */
    static long parseUtc(String text) {
        if (text == null || text.length() < 10) return 0;
        try {
            String pattern = text.length() >= 19 ? "yyyy-MM-dd HH:mm:ss" : "yyyy-MM-dd";
            SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.parse(text.replace('T', ' ').substring(0, pattern.length())).getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    /** "2026-12-06T18:30:00.123456+00:00" -> millis (the check-deposit times are ISO, in UTC). */
    private static long parseIsoTime(String text) {
        return parseUtc(text);
    }
}