package com.example.onlinebanking_cs160;

import org.json.JSONObject;
import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.net.URLEncoder;
import java.util.List;

public final class ApiClient {
    private static final String BASE_URL = "http://10.0.2.2:8000";
    private static final String AUTH0_DOMAIN = "dev-fg7mzenn1walaym8.us.auth0.com";
    private static final String AUTH0_CLIENT_ID = "6Re8Wve0eqBGvcsu4zdXU2IBKkIEelvv";
    private static final String AUTH0_CONNECTION = "Username-Password-Authentication";
    private static final String AUTH0_AUDIENCE = "https://team2bank-api";

    private ApiClient() {
    }

    // Login user
    // Sends login request to the backend and if successful returns the access token
    public static LoginResult login(String username, String password) throws Exception {
        URL url = new URL("https://" + AUTH0_DOMAIN + "/oauth/token");
        HttpURLConnection connection =(HttpURLConnection) url.openConnection();

        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        connection.setDoOutput(true);

        String requestBody = "grant_type=" + encode("http://auth0.com/oauth/grant-type/password-realm")
                + "&client_id=" + encode(AUTH0_CLIENT_ID)
                + "&username=" + encode(username)
                + "&password=" + encode(password)
                + "&realm=" + encode(AUTH0_CONNECTION)
                + "&audience=" + encode(AUTH0_AUDIENCE)
                + "&scope=" + encode("openid profile email");

        try (OutputStream outputStream = connection.getOutputStream()) {
            outputStream.write(requestBody.getBytes(StandardCharsets.UTF_8));
        }

        int statusCode = connection.getResponseCode();
        InputStream responseStream = statusCode >= 200 && statusCode < 300
                ? connection.getInputStream()
                : connection.getErrorStream();

        String responseText = readResponse(responseStream);
        JSONObject responseJson = new JSONObject(responseText);

        if (statusCode >= 200 && statusCode < 300) {
            return new LoginResult(responseJson.getString("access_token"));
        }

        String error = responseJson.optString("error", "");
        String message = responseJson.optString("error_description", "Login failed");
        if ("mfa_required".equals(error)) {
            throw new MfaRequiredException(statusCode, message, responseJson.optString("mfa_token"));
        }
        throw new ApiException(statusCode, message);
    }

    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
    }

    // Sends the six-digit Duo code to Auth0 to finish the login
    public static LoginResult completeMfaLogin(String mfaToken, String otp) throws Exception {
        URL url = new URL("https://" + AUTH0_DOMAIN + "/oauth/token");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();

        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        connection.setDoOutput(true);

        String requestBody = "grant_type=" + encode("http://auth0.com/oauth/grant-type/mfa-otp")
                + "&client_id=" + encode(AUTH0_CLIENT_ID)
                + "&mfa_token=" + encode(mfaToken)
                + "&otp=" + encode(otp)
                + "&audience=" + encode(AUTH0_AUDIENCE)
                + "&scope=" + encode("openid profile email");

        try (OutputStream outputStream = connection.getOutputStream()) {
            outputStream.write(requestBody.getBytes(StandardCharsets.UTF_8));
        }

        int statusCode = connection.getResponseCode();
        InputStream responseStream = statusCode >= 200 && statusCode < 300
                ? connection.getInputStream() : connection.getErrorStream();
        JSONObject responseJson = new JSONObject(readResponse(responseStream));

        if (statusCode >= 200 && statusCode < 300) {
            return new LoginResult(responseJson.getString("access_token"));
        }

        String message = responseJson.optString("error_description","MFA verification failed");
        throw new ApiException(statusCode, message);
    }

    // Starts first time Duo enrollment and returns the QR-code information from auth0
    public static MfaEnrollment startTotpEnrollment(String mfaToken) throws Exception {
        URL url = new URL("https://" + AUTH0_DOMAIN + "/mfa/associate");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Authorization", "Bearer " + mfaToken);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setDoOutput(true);

        JSONObject requestBody = new JSONObject();
        requestBody.put("authenticator_types", new org.json.JSONArray().put("otp"));

        try (OutputStream outputStream = connection.getOutputStream()) {
            outputStream.write(requestBody.toString().getBytes(StandardCharsets.UTF_8));
        }

        int statusCode = connection.getResponseCode();
        InputStream responseStream = statusCode >= 200 && statusCode < 300 ? connection.getInputStream() : connection.getErrorStream();
        JSONObject responseJson = new JSONObject(readResponse(responseStream));

        if (statusCode >= 200 && statusCode < 300) {
            return new MfaEnrollment(responseJson.getString("barcode_uri"));
        }
        throw new ApiException(statusCode,responseJson.optString("error_description", "Could not start MFA enrollment"));
    }

    // Gets current user information from the backend
    public static UserProfile getCurrentUser(String token) throws Exception {
        URL url = new URL(BASE_URL + "/api/auth/me");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();

        connection.setRequestMethod("GET");
        connection.setRequestProperty("Authorization", "Bearer " + token);
        int statusCode = connection.getResponseCode();

        InputStream responseStream = statusCode >= 200 && statusCode < 300
                ? connection.getInputStream() : connection.getErrorStream();

        String responseText = readResponse(responseStream);
        JSONObject responseJson = new JSONObject(responseText);

        if (statusCode >= 200 && statusCode < 300) {
            // The backend returns the local banking profile inside banking_user
            // Keep the top-level fallback for older backend responses
            JSONObject bankingUser = responseJson.optJSONObject("banking_user");
            JSONObject profileJson = bankingUser != null ? bankingUser : responseJson;

            long userId = profileJson.optLong("user_id", responseJson.optLong("user_id", 0));
            String fullName = profileJson.optString("full_name", "");
            if (fullName.trim().isEmpty()) {
                fullName = profileJson.optString("name", responseJson.optString("name", ""));
            }
            String email = profileJson.optString("email", responseJson.optString("email", ""));
            String username = profileJson.optString("username", responseJson.optString("username", ""));

            return new UserProfile(userId, fullName, email, username,
                    responseJson.getString("auth0_user_id"));
        }
        String message = responseJson.optString("detail","Could not get user profile");
        throw new ApiException(statusCode,message);
    }

    // Gets the authenticated user's accounts and transactions from the backend
    public static AccountsResponse getAccounts(String token) throws Exception {
        URL url = new URL(BASE_URL + "/api/accounts");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();

        connection.setRequestMethod("GET");
        connection.setRequestProperty("Authorization", "Bearer " + token);
        int statusCode = connection.getResponseCode();

        InputStream responseStream = statusCode >= 200 && statusCode < 300
                ? connection.getInputStream() : connection.getErrorStream();
        JSONObject responseJson = new JSONObject(readResponse(responseStream));

        if (statusCode < 200 || statusCode >= 300) {
            String message = responseJson.optString("detail", "Could not get accounts");
            throw new ApiException(statusCode, message);
        }
        List<BankAccount> accounts = new java.util.ArrayList<>();
        JSONArray accountArray = responseJson.optJSONArray("accounts");
        if (accountArray != null) {
            for (int i = 0; i < accountArray.length(); i++) {
                JSONObject account = accountArray.getJSONObject(i);
                accounts.add(new BankAccount(
                        account.getString("type"),
                        account.getString("number"),
                        account.getDouble("balance"),
                        account.getDouble("available"),
                        account.getString("status")
                ));
            }
        }
        return new AccountsResponse(accounts);
    }

    // Registers a user in auth0
    // Checks the banking database before Auth0 creates the account
    public static void checkProfileAvailability(String email,String username,String phoneNumber) throws Exception {
        URL url = new URL(BASE_URL + "/api/auth/check-profile-availability");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setDoOutput(true);

        JSONObject requestBody = new JSONObject();
        requestBody.put("email", email);
        requestBody.put("username", username);
        requestBody.put("phone_number", phoneNumber);

        try (OutputStream outputStream = connection.getOutputStream()) {
            outputStream.write(requestBody.toString().getBytes(StandardCharsets.UTF_8));
        }

        int statusCode = connection.getResponseCode();
        InputStream responseStream = statusCode >= 200 && statusCode < 300
                ? connection.getInputStream()
                : connection.getErrorStream();
        String response = readResponse(responseStream);

        if (statusCode < 200 || statusCode >= 300) {
            JSONObject responseJson = new JSONObject(response);
            String message = responseJson.optString("detail","Unable to check profile availability");
            throw new ApiException(statusCode, message);
        }
        connection.disconnect();
    }

    // Checks if the username has been deleted in the backend
    public static boolean isDeletedUsername(String username) throws Exception {
        URL url = new URL(BASE_URL + "/api/auth/check-deleted-username");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setDoOutput(true);

        JSONObject requestBody = new JSONObject();
        requestBody.put("username", username);
        try (OutputStream outputStream = connection.getOutputStream()) {
            outputStream.write(requestBody.toString().getBytes(StandardCharsets.UTF_8));
        }

        int statusCode = connection.getResponseCode();
        InputStream responseStream = statusCode >= 200 && statusCode < 300
                ? connection.getInputStream() : connection.getErrorStream();
        JSONObject responseJson = new JSONObject(readResponse(responseStream));
        connection.disconnect();
        return statusCode >= 200 && statusCode < 300 && responseJson.optBoolean("deleted", false);
    }

    // Permanently deletes the user's profile from the backend and auth0
    public static void deleteOwnProfile(String token) throws Exception {
        URL url = new URL(BASE_URL + "/api/auth/profile");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("DELETE");
        connection.setRequestProperty("Authorization", "Bearer " + token);

        int statusCode = connection.getResponseCode();
        InputStream responseStream = statusCode >= 200 && statusCode < 300
                ? connection.getInputStream() : connection.getErrorStream();
        JSONObject responseJson = new JSONObject(readResponse(responseStream));
        connection.disconnect();

        if (statusCode < 200 || statusCode >= 300) {
            throw new ApiException(statusCode, responseJson.optString("detail", "Unable to delete profile"));
        }
    }

    public static void register(
            String email,
            String username,
            String password,
            String phoneNumber
    ) throws Exception {
        URL url = new URL("https://" + AUTH0_DOMAIN + "/dbconnections/signup");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();

        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type","application/json");
        connection.setDoOutput(true);

        JSONObject requestBody = new JSONObject();
        requestBody.put("client_id", AUTH0_CLIENT_ID);
        requestBody.put("connection", AUTH0_CONNECTION);
        requestBody.put("email",email);
        requestBody.put("username",username);
        requestBody.put("password",password);

        JSONObject metadata = new JSONObject();
        metadata.put("phone_number", phoneNumber);
        requestBody.put("user_metadata", metadata);

        try (OutputStream outputStream = connection.getOutputStream()) {
            outputStream.write(requestBody.toString().getBytes(StandardCharsets.UTF_8));
        }
        int statusCode = connection.getResponseCode();

        if (statusCode < 200 || statusCode >= 300) {
            InputStream errorStream = connection.getErrorStream();
            String responseText = readResponse(errorStream);
            JSONObject responseJson = new JSONObject(responseText);

            String message = responseJson.optString("description",responseJson.optString("error_description", "Registration failed"));
            throw new ApiException(statusCode, message);
        }
        connection.disconnect();
    }

    // Asks Auth0 to send a password-reset email
    public static void requestPasswordReset(String email) throws Exception {
        URL url = new URL("https://" + AUTH0_DOMAIN + "/dbconnections/change_password");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();

        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setDoOutput(true);

        JSONObject requestBody = new JSONObject();
        requestBody.put("client_id", AUTH0_CLIENT_ID);
        requestBody.put("email", email);
        requestBody.put("connection", AUTH0_CONNECTION);

        try (OutputStream outputStream = connection.getOutputStream()) {
            outputStream.write(requestBody.toString().getBytes(StandardCharsets.UTF_8));
        }

        int statusCode = connection.getResponseCode();
        if (statusCode < 200 || statusCode >= 300) {
            InputStream errorStream = connection.getErrorStream();
            JSONObject responseJson = new JSONObject(readResponse(errorStream));
            String message = responseJson.optString("error_description","Password reset request failed");
            throw new ApiException(statusCode, message);
        }
        connection.disconnect();
    }

    // ------------------------------------------------------------------
    // Transfers: the same backend accounts the website uses, so a transfer made in the app shows
    // up on the website (and the other way around). Used by TransferActivity.
    // ------------------------------------------------------------------

    // The user's backend accounts, for the From / To lists on the Transfer screen
    public static List<TransferAccount> getTransferAccounts(String token) throws Exception {
        JSONObject responseJson = sendJson("GET", "/api/accounts", token, null, "Could not load your accounts");
        List<TransferAccount> accounts = new java.util.ArrayList<>();
        JSONArray accountArray = responseJson.optJSONArray("accounts");
        if (accountArray != null) {
            for (int i = 0; i < accountArray.length(); i++) {
                JSONObject account = accountArray.getJSONObject(i);
                accounts.add(new TransferAccount(
                        account.getInt("id"),
                        account.optString("type", "Account"),
                        account.optString("number", ""),
                        account.getDouble("balance"),
                        account.optString("account_type", ""),
                        account.optString("status", "active")
                ));
            }
        }
        return accounts;
    }

    // The other-bank accounts saved for this user on the backend ("Another bank" on the Transfer screen)
    public static List<ExternalAccount> getExternalAccounts(String token) throws Exception {
        JSONArray array = sendJsonArray("/api/external-accounts", token, "Could not load your other bank accounts");
        List<ExternalAccount> accounts = new java.util.ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject account = array.getJSONObject(i);
            accounts.add(new ExternalAccount(account.getInt("id"), account.optString("name", "Other bank"),
                    account.optString("number", "")));
        }
        return accounts;
    }

    // Saves an account at another bank for this user (POST /api/external-accounts), so it can be
    // chosen under "My account at another bank". Returns the saved account.
    public static ExternalAccount addExternalAccount(String token, String bankName, String holderName,
                                                     String routingNumber, String accountNumber,
                                                     String confirmAccountNumber, String accountType,
                                                     String nickname) throws Exception {
        JSONObject requestBody = new JSONObject();
        requestBody.put("bank_name", bankName);
        requestBody.put("account_holder_name", holderName);
        requestBody.put("routing_number", routingNumber);
        requestBody.put("account_number", accountNumber);
        requestBody.put("confirm_account_number", confirmAccountNumber);
        requestBody.put("account_type", accountType);
        requestBody.put("nickname", nickname == null ? "" : nickname);
        JSONObject account = sendJson("POST", "/api/external-accounts", token, requestBody,
                "The bank account could not be saved");
        return new ExternalAccount(account.getInt("id"), account.optString("name", bankName),
                account.optString("number", ""));
    }

    // Runs this user's scheduled transfers that are now due (the website does this too), so the
    // balances the app shows next are up to date
    public static void processDueTransfers(String token) throws Exception {
        sendJson("POST", "/api/transfers/process-due", token, null, "Scheduled transfers could not be processed");
    }

    // Destinations for transfer(...), matching the backend's TransferRequest
    public static JSONObject toOwnAccount(int accountId) throws Exception {
        return new JSONObject().put("kind", "own_account").put("account_id", accountId);
    }

    public static JSONObject toBankCustomer(String accountNumber) throws Exception {
        return new JSONObject().put("kind", "bank_customer").put("account_number", accountNumber);
    }

    public static JSONObject toExternalAccount(int externalAccountId) throws Exception {
        return new JSONObject().put("kind", "external_account").put("external_account_id", externalAccountId);
    }

    /**
     * Sends money with POST /api/transfers. amount is text like "25.50". scheduledFor is null to
     * send now, or a future date like "2026-12-24". Returns "completed" or "pending" (scheduled).
     * Throws ApiException with the backend's message (for example not enough money); status 401
     * means the login expired.
     */
    public static String transfer(String token, int sourceAccountId, JSONObject destination,
                                  String amount, String scheduledFor) throws Exception {
        JSONObject requestBody = new JSONObject();
        requestBody.put("source_account_id", sourceAccountId);
        requestBody.put("destination", destination);
        requestBody.put("amount", amount);
        if (scheduledFor != null) requestBody.put("scheduled_for", scheduledFor);
        JSONObject responseJson = sendJson("POST", "/api/transfers", token, requestBody, "The transfer could not be sent");
        return responseJson.optString("status", "completed");
    }

    // Sends a request to the backend with the login token; returns the JSON object it sends back.
    // Package-private so BankApi (the rest of the backend calls) can use it too.
    static JSONObject sendJson(String method, String path, String token, JSONObject body,
                               String fallbackMessage) throws Exception {
        String text = send(method, path, token, body, fallbackMessage);
        return text.trim().isEmpty() ? new JSONObject() : new JSONObject(text);
    }

    static JSONArray sendJsonArray(String path, String token, String fallbackMessage) throws Exception {
        return new JSONArray(send("GET", path, token, null, fallbackMessage));
    }

    static String send(String method, String path, String token, JSONObject body,
                       String fallbackMessage) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(BASE_URL + path).openConnection();
        try {
            connection.setRequestMethod(method);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            if (body != null) {
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setDoOutput(true);
                try (OutputStream outputStream = connection.getOutputStream()) {
                    outputStream.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int statusCode = connection.getResponseCode();
            boolean ok = statusCode >= 200 && statusCode < 300;
            InputStream stream = ok ? connection.getInputStream() : connection.getErrorStream();
            String text = stream == null ? "" : readResponse(stream);
            if (!ok) throw new ApiException(statusCode, errorMessage(text, fallbackMessage));
            return text;
        } finally {
            connection.disconnect();
        }
    }

    // Sends a form with photos (multipart/form-data), like a browser upload. Used for check
    // deposits: textFields are plain fields, files are name -> JPEG bytes.
    static JSONObject sendMultipart(String path, String token, java.util.Map<String, String> textFields,
                                    java.util.Map<String, byte[]> files, String fallbackMessage) throws Exception {
        String boundary = "----Team2Bank" + System.currentTimeMillis();
        HttpURLConnection connection = (HttpURLConnection) new URL(BASE_URL + path).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(30000);
            connection.setDoOutput(true);
            try (OutputStream out = connection.getOutputStream()) {
                for (java.util.Map.Entry<String, String> field : textFields.entrySet()) {
                    out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field.getKey()
                            + "\"\r\n\r\n" + field.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
                }
                for (java.util.Map.Entry<String, byte[]> file : files.entrySet()) {
                    out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + file.getKey()
                            + "\"; filename=\"" + file.getKey() + ".jpg\"\r\nContent-Type: image/jpeg\r\n\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    out.write(file.getValue());
                    out.write("\r\n".getBytes(StandardCharsets.UTF_8));
                }
                out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            int statusCode = connection.getResponseCode();
            boolean ok = statusCode >= 200 && statusCode < 300;
            InputStream stream = ok ? connection.getInputStream() : connection.getErrorStream();
            String text = stream == null ? "" : readResponse(stream);
            if (!ok) throw new ApiException(statusCode, errorMessage(text, fallbackMessage));
            return text.trim().isEmpty() ? new JSONObject() : new JSONObject(text);
        } finally {
            connection.disconnect();
        }
    }

    // The backend's "detail" can be text, {"field", "message"}, or a list of validation errors
    static String errorMessage(String responseText, String fallbackMessage) {
        try {
            Object detail = new JSONObject(responseText).opt("detail");
            if (detail instanceof String && !((String) detail).isEmpty()) return (String) detail;
            if (detail instanceof JSONObject) return ((JSONObject) detail).optString("message", fallbackMessage);
            if (detail instanceof JSONArray && ((JSONArray) detail).length() > 0) {
                JSONObject first = ((JSONArray) detail).optJSONObject(0);
                if (first != null) return first.optString("msg", fallbackMessage);
            }
        } catch (Exception notJson) {
            // fall through
        }
        return fallbackMessage;
    }

    public static class TransferAccount {
        public final int id;               // backend account id (used in the transfer request)
        public final String name;          // "Everyday Checking"
        public final String maskedNumber;  // "•••• 1234"
        public final double balance;
        public final String accountType;   // "checking" or "savings"
        public final String status;        // "active", "inactive" or "closed"

        public TransferAccount(int id, String name, String maskedNumber, double balance,
                               String accountType, String status) {
            this.id = id;
            this.name = name;
            this.maskedNumber = maskedNumber;
            this.balance = balance;
            this.accountType = accountType;
            this.status = status;
        }

        public boolean isActive() {
            return "active".equals(status);
        }
    }

    public static class ExternalAccount {
        public final int id;
        public final String name;          // nickname or bank name
        public final String maskedNumber;

        public ExternalAccount(int id, String name, String maskedNumber) {
            this.id = id;
            this.name = name;
            this.maskedNumber = maskedNumber;
        }
    }

    private static String readResponse(InputStream inputStream)
            throws Exception {
        StringBuilder response = new StringBuilder();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {

            String line;

            while ((line = reader.readLine()) != null) {
                response.append(line);
            }
        }

        return response.toString();
    }

    // Data that is returned after a successful backend login
    public static class LoginResult {
        public final String accessToken;

        public LoginResult(String accessToken) {
            this.accessToken = accessToken;
        }
    }
    // Exception thrown when multi-factor authentication is required for login
    public static class MfaRequiredException extends ApiException {
        public final String mfaToken;
        public MfaRequiredException(int statusCode, String message, String mfaToken) {
            super(statusCode, message);
            this.mfaToken = mfaToken;
        }
    }

    public static class MfaEnrollment {
        public final String barcodeUri;

        public MfaEnrollment(String barcodeUri) {
            this.barcodeUri = barcodeUri;
        }
    }

    public static class ApiException extends Exception {
        private final int statusCode;
        public ApiException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }

        public int getStatusCode() {
            return statusCode;
        }
    }

    // user information returned by the backend
    public static class UserProfile {
        public final long userId;
        public final String name;
        public final String email;
        public final String username;
        public final String auth0Subject;

        public UserProfile(long userId, String name, String email, String username, String auth0Subject){
            this.userId=userId;
            this.name=name;
            this.email=email;
            this.username=username;
            this.auth0Subject=auth0Subject;
        }
    }
    public static class AccountsResponse {
        public final java.util.List<BankAccount> accounts;

        public AccountsResponse(java.util.List<BankAccount> accounts) {
            this.accounts = accounts;
        }
    }
    public static class BankAccount {
        public final String type;
        public final String number;
        public final double balance;
        public final double available;
        public final String status;

        public BankAccount(String type, String number, double balance, double available, String status) {
            this.type = type;
            this.number = number;
            this.balance = balance;
            this.available = available;
            this.status = status;
        }
    }
}