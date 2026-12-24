package app.betweenus.diary;

import java.io.*;
import java.net.URL;
import java.nio.file.Files;
import java.security.cert.Certificate;
import java.util.Arrays;
import javax.net.ssl.HttpsURLConnection;

/** No network or real user material. The streams include a deliberately truncated response. */
public final class PrivateBackupTransportTest {
    static final String TOKEN = "a".repeat(64), ACCOUNT = "100009", VAULT = "b".repeat(64);
    static final String TAG = "\"1234567890abcdef\"";
    static final byte[] DATA = new byte[145_000];
    static final class HTTPS extends HttpsURLConnection {
        final ByteArrayOutputStream received = new ByteArrayOutputStream();
        int code = 200;
        String tag = TAG, type = "application/octet-stream";
        long size = DATA.length;
        boolean closed;
        int requests;
        HTTPS() throws Exception { super(new URL("https://unit.invalid/v1/private/android")); }
        public void disconnect() { closed = true; }
        public boolean usingProxy() { return false; }
        public void connect() {}
        public String getCipherSuite() { return "test"; }
        public Certificate[] getServerCertificates() { return null; }
        public Certificate[] getLocalCertificates() { return null; }
        public int getResponseCode() { requests++; return code; }
        public String getHeaderField(String field) {
            if ("ETag".equalsIgnoreCase(field)) return tag;
            if ("Location".equalsIgnoreCase(field)) return "https://other.invalid/";
            return null;
        }
        public long getContentLengthLong() { return size; }
        public String getContentType() { return type; }
        public InputStream getInputStream() { return new ByteArrayInputStream(DATA); }
        public OutputStream getOutputStream() {
            require(fixedContentLengthLong == DATA.length);
            return received;
        }
    }
    static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    static String transfer(HTTPS http, boolean upload, File file, String previous) throws Exception {
        try {
            return PrivateBackupTransport.transfer(http, upload, TOKEN, ACCOUNT, VAULT, file, previous);
        } finally {
            require(http.closed && http.requests <= 1);
        }
    }
    static void refuse(HTTPS http, File file, boolean upload, String prior, int status) throws Exception {
        try {
            transfer(http, upload, file, prior);
            throw new AssertionError("unexpected success");
        } catch (PrivateBackupTransport.Problem failure) {
            require(failure.status == status);
            if (!upload) require(file.length() == 0);
        }
    }
    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("backup-test").toFile();
        File source = new File(dir, "source"), download = new File(dir, "download");
        try {
            Arrays.fill(DATA, (byte) 127);
            Files.write(source.toPath(), DATA);
            HTTPS put = new HTTPS(); put.code = 201;
            require(TAG.equals(transfer(put, true, source, null)));
            require("PUT".equals(put.getRequestMethod()) && !put.getUseCaches() && !put.getInstanceFollowRedirects());
            require(Arrays.equals(put.received.toByteArray(), DATA));
            require("*".equals(put.getRequestProperty("If-None-Match")) && put.getRequestProperty("If-Match")==null);
            require(ACCOUNT.equals(put.getRequestProperty("X-Partner-Account")));
            require(Integer.toString(DATA.length).equals(put.getRequestProperty("X-Partner-Bytes")));
            require(VAULT.equals(put.getRequestProperty("X-Partner-Vault")));
            HTTPS replacement = new HTTPS();
            replacement.code = 412;
            refuse(replacement, source, true, TAG, 412);
            require(TAG.equals(replacement.getRequestProperty("If-Match")));
            require(replacement.getRequestProperty("If-None-Match")==null);
            refuse(new HTTPS(), source, true, "*", 400);
            refuse(new HTTPS(), source, true, TAG+"\r\nBad: value", 400);
            HTTPS rejected = new HTTPS();
            try {
                PrivateBackupTransport.transfer(rejected, true, TOKEN, "001234", VAULT, source, null);
                throw new AssertionError();
            } catch (PrivateBackupTransport.Problem expected) { require(expected.status == 400); }
            require(rejected.requests == 0 && rejected.received.size() == 0);
            for (int code : new int[]{301,302,307,308,401,403,404,429,503}) {
                HTTPS blocked = new HTTPS(); blocked.code = code;
                refuse(blocked, download, false, null, code);
                require(!blocked.getInstanceFollowRedirects());
            }
            HTTPS partial = new HTTPS(); partial.size++;
            refuse(partial, download, false, null, 502);
            HTTPS excess = new HTTPS(); excess.size--;
            refuse(excess, download, false, null, 502);
            HTTPS large = new HTTPS(); large.size = PrivateBackupTransport.MAX_BYTES+1L;
            refuse(large, download, false, null, 413);
            HTTPS html = new HTTPS(); html.type = "text/html";
            refuse(html, download, false, null, 502);
            HTTPS missing = new HTTPS(); missing.tag = null;
            refuse(missing, download, false, null, 502);
            HTTPS streamed = new HTTPS(); streamed.size = -1;
            require(TAG.equals(transfer(streamed, false, download, null)));
            require("GET".equals(streamed.getRequestMethod()));
            require(Arrays.equals(Files.readAllBytes(download.toPath()), DATA));
            try {
                transfer(new HTTPS(), false, download, null);
                throw new AssertionError("overwrote existing file");
            } catch (IOException expected) { require(download.length()==DATA.length); }
            try (RandomAccessFile sparse = new RandomAccessFile(source,"rw")) {
                sparse.setLength(PrivateBackupTransport.MAX_BYTES+1L);
                refuse(new HTTPS(), source, true, null, 413);
                sparse.setLength(31);
                refuse(new HTTPS(), source, true, null, 413);
            }
            Thread.currentThread().interrupt();
            try { transfer(new HTTPS(), true, source, null); throw new AssertionError(); }
            catch (InterruptedIOException expected) { require(Thread.interrupted()); }
            System.out.println("PASS private backup stream, revision matching, scope guard, limits, cancellation, redirects and partial reads");
        } finally {
            Files.deleteIfExists(download.toPath());
            Files.deleteIfExists(source.toPath());
            Files.deleteIfExists(dir.toPath());
        }
    }
}
