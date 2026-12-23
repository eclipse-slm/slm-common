package org.eclipse.slm.common.utils.files;

import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.util.Collection;
import java.util.Set;

/**
 * Downloads a file from an http(s) URL. Only public addresses are allowed, also for redirects; internal hosts have to
 * be named explicitly (allowedHosts).
 */
public class FileDownloader {

    public static final long DEFAULT_MAX_SIZE_BYTES = 512L * 1024 * 1024;

    private static final int MAX_REDIRECTS = 5;
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 60_000;

    public static MultipartFile downloadFile(String fileURL) throws Exception {
        return downloadFile(fileURL, Set.of(), DEFAULT_MAX_SIZE_BYTES);
    }

    /**
     * @param allowedHosts host names or IP addresses that may be used although they are internal
     * @param maxSizeBytes larger files are rejected
     */
    public static MultipartFile downloadFile(String fileURL, Collection<String> allowedHosts, long maxSizeBytes) throws Exception {
        var uri = new URI(fileURL.trim());
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            checkTarget(uri, allowedHosts);
            var connection = (HttpURLConnection) uri.toURL().openConnection();
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                var status = connection.getResponseCode();
                var location = connection.getHeaderField("Location");
                if (status >= 300 && status < 400 && location != null) {
                    uri = uri.resolve(new URI(location.trim()));
                    continue;
                }
                if (status != HttpURLConnection.HTTP_OK) {
                    throw new IOException("Download failed with status " + status);
                }
                if (connection.getContentLengthLong() > maxSizeBytes) {
                    throw new IOException("File is larger than " + maxSizeBytes + " bytes");
                }
                byte[] content;
                try (var inputStream = connection.getInputStream()) {
                    content = read(inputStream, maxSizeBytes);
                }
                var fileName = fileName(connection.getHeaderField("Content-Disposition"), uri);
                return new InputStreamMultipartFile(fileName, new ByteArrayInputStream(content),
                        connection.getContentType(), content.length);
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    private static void checkTarget(URI uri, Collection<String> allowedHosts) throws IOException {
        if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IOException("Only http and https URLs can be downloaded");
        }
        var host = uri.getHost();
        if (host == null || uri.getRawUserInfo() != null) {
            throw new IOException("Invalid download URL");
        }
        if (allowedHosts.stream().anyMatch(host::equalsIgnoreCase)) {
            return;
        }
        for (var address : InetAddress.getAllByName(host)) {
            if (isInternal(address)) {
                throw new IOException("Downloads from internal host '" + host + "' are not allowed");
            }
        }
    }

    static boolean isInternal(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        var bytes = address.getAddress();
        int first = bytes[0] & 0xff;
        int second = bytes[1] & 0xff;
        if (address instanceof Inet6Address) {
            // fc00::/7 (unique local), ::/8 (IPv4-compatible, NAT64), 2002::/16 (6to4)
            return (first & 0xfe) == 0xfc || (first == 0x00) || (first == 0x20 && second == 0x02);
        }
        // 0.0.0.0/8, 100.64.0.0/10 (shared address space), 198.18.0.0/15 (benchmarking), 240.0.0.0/4 (reserved)
        return first == 0 || (first == 100 && (second & 0xc0) == 64) || (first == 198 && (second & 0xfe) == 18)
                || first >= 240;
    }

    private static byte[] read(InputStream inputStream, long maxSizeBytes) throws IOException {
        var buffer = new ByteArrayOutputStream();
        var data = new byte[8192];
        long total = 0;
        int count;
        while ((count = inputStream.read(data)) != -1) {
            total += count;
            if (total > maxSizeBytes) {
                throw new IOException("File is larger than " + maxSizeBytes + " bytes");
            }
            buffer.write(data, 0, count);
        }
        return buffer.toByteArray();
    }

    static String fileName(String contentDisposition, URI uri) {
        String name = null;
        if (contentDisposition != null && contentDisposition.contains("filename=")) {
            name = contentDisposition.split("filename=", 2)[1].split(";")[0];
        } else if (uri.getPath() != null) {
            name = uri.getPath();
        }
        name = name == null ? "" : name.replace("\"", "").replace('\\', '/').trim();
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "");
        return name.isBlank() || name.equals(".") || name.equals("..") ? "download" : name;
    }
}
