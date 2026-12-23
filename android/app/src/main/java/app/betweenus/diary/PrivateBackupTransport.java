package app.betweenus.diary;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import javax.net.ssl.HttpsURLConnection;

/** Streams only encrypted private archives. No redirects, shared journal routing or automatic replay. */
final class PrivateBackupTransport {
    static final int MAX_BYTES = 64 * 1024 * 1024;
    private static final String TYPE = "application/octet-stream";
    private static final String PATH = "/v1/private/android";

    static final class Problem extends IOException {
        final int status;
        Problem(int status) {
            super("private_backup_response");
            this.status = status;
        }
    }

    private PrivateBackupTransport() {}

    static String upload(String token, String account, String vault, File encrypted, String previousETag)
            throws IOException {
        return transfer(connect(), true, token, account, vault, encrypted, previousETag);
    }

    static String download(String token, String account, String vault, File destination)
            throws IOException {
        return transfer(connect(), false, token, account, vault, destination, null);
    }

    private static HttpsURLConnection connect() throws IOException {
        String origin = SyncPilot.CONTACT_PREFERRED_ORIGIN;
        if (origin == null || !origin.matches("https://partner-contact-direct(?:-[a-z0-9]+)?[.]pages[.]dev"))
            throw new Problem(503);
        return (HttpsURLConnection) new URL(origin + PATH).openConnection();
    }

    static boolean validETag(String etag) {
        return etag != null && etag.matches("\"[0-9a-zA-Z._-]{1,128}\"");
    }

    private static void checkCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    private static void copy(InputStream source, OutputStream target, long length) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int total = 0;
        for (;;) {
            checkCancelled();
            int count = source.read(buffer);
            if (count < 0) break;
            if (count > MAX_BYTES - total) throw new Problem(413);
            total += count;
            if (length >= 0 && total > length) throw new Problem(502);
            target.write(buffer, 0, count);
        }
        checkCancelled();
        if (total < 32 || (length >= 0 && length != total)) throw new Problem(502);
    }

    // The download target must be a new, app-private staging file. It never replaces a live diary.
    static String transfer(HttpsURLConnection connection, boolean sending, String token,
                           String account, String vault, File file, String previousETag) throws IOException {
        boolean staged = false, verified = false;
        try {
            checkCancelled();
            if (token == null || !token.matches("[0-9a-f]{64}") ||
                    account == null || !account.matches("[1-9][0-9]{5,11}") ||
                    vault == null || !vault.matches("[0-9a-f]{64}") ||
                    (previousETag != null && (!sending || !validETag(previousETag)))) throw new Problem(400);
            if (!sending && !Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS) && !file.createNewFile())
                throw new IOException("private_backup_staging");
            if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) ||
                    (!sending && file.length() != 0)) throw new IOException("private_backup_staging");

            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(120_000);
            connection.setRequestMethod(sending ? "PUT" : "GET");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("X-Partner-Account", account);
            connection.setRequestProperty("X-Partner-Vault", vault);
            connection.setRequestProperty("Cache-Control", "no-store");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("Accept", sending ? "application/json" : TYPE);
            if (sending) {
                long size = file.length();
                if (size < 32 || size > MAX_BYTES) throw new Problem(413);
                if (previousETag == null) connection.setRequestProperty("If-None-Match", "*");
                else connection.setRequestProperty("If-Match", previousETag);
                connection.setRequestProperty("Content-Type", TYPE);
                connection.setRequestProperty("X-Partner-Bytes", Long.toString(size));
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(size);
                try (InputStream input = new FileInputStream(file);
                     OutputStream output = connection.getOutputStream()) {
                    copy(input, output, size);
                }
            }
            checkCancelled();
            int status = connection.getResponseCode();
            if (status != 200 && !(sending && status == 201)) throw new Problem(status);
            String etag = connection.getHeaderField("ETag");
            if (!validETag(etag)) throw new Problem(502);
            if (!sending) {
                long size = connection.getContentLengthLong();
                if (size > MAX_BYTES) throw new Problem(413);
                String encoding = connection.getContentEncoding();
                if (!TYPE.equalsIgnoreCase(connection.getContentType()) || (size >= 0 && size < 32)
                        || (encoding != null && !"identity".equalsIgnoreCase(encoding))) throw new Problem(502);
                try (InputStream input = connection.getInputStream();
                     OutputStream output = new FileOutputStream(file)) {
                    staged = true;
                    copy(input, output, size);
                }
            }
            checkCancelled();
            verified = true;
            return etag;
        } finally {
            connection.disconnect();
            if (staged && !verified) Files.deleteIfExists(file.toPath());
        }
    }
}
