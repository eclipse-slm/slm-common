package org.eclipse.slm.common.utils.files;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class FileDownloaderTest {

    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer server;
    private int port;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.createContext("/file.bin", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(200, 4);
            exchange.getResponseBody().write(new byte[]{1, 2, 3, 4});
            exchange.close();
        });
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", exchange.getRequestURI().getQuery());
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void rejectsInternalHostsByDefault() {
        assertThrows(IOException.class, () -> FileDownloader.downloadFile("http://127.0.0.1:" + port + "/file.bin"));
        assertThrows(IOException.class, () -> FileDownloader.downloadFile("http://localhost:" + port + "/file.bin"));
        assertThrows(IOException.class, () -> FileDownloader.downloadFile("file:///etc/hostname"));
        assertEquals(0, requests.get());
    }

    @Test
    void downloadsFromAllowedHostAndFollowsRedirects() throws Exception {
        var file = FileDownloader.downloadFile("http://127.0.0.1:" + port + "/redirect?/file.bin", Set.of("127.0.0.1"), 10);
        assertArrayEquals(new byte[]{1, 2, 3, 4}, file.getInputStream().readAllBytes());
        assertEquals("file.bin", file.getOriginalFilename());
        assertEquals(4, file.getSize());
    }

    @Test
    void checksTheTargetOfRedirects() {
        assertThrows(IOException.class, () -> FileDownloader.downloadFile(
                "http://127.0.0.1:" + port + "/redirect?http://localhost:" + port + "/file.bin", Set.of("127.0.0.1"), 10));
        assertEquals(0, requests.get());
    }

    @Test
    void rejectsLargeFiles() {
        assertThrows(IOException.class, () -> FileDownloader.downloadFile(
                "http://127.0.0.1:" + port + "/file.bin", Set.of("127.0.0.1"), 3));
    }

    @Test
    void knowsInternalAddresses() throws Exception {
        for (var address : List.of("10.0.0.1", "172.17.0.2", "192.168.1.1", "169.254.169.254", "100.64.0.1", "0.0.0.0",
                "::1", "fd00::1", "fe80::1", "::ffff:127.0.0.1", "64:ff9b::7f00:1")) {
            assertTrue(FileDownloader.isInternal(InetAddress.getByName(address)), address);
        }
        for (var address : List.of("8.8.8.8", "2001:4860:4860::8888")) {
            assertFalse(FileDownloader.isInternal(InetAddress.getByName(address)), address);
        }
    }

    @Test
    void fileNameHasNoPath() {
        var uri = URI.create("https://host/a/b.zip");
        assertEquals("b.zip", FileDownloader.fileName(null, uri));
        assertEquals("c.zip", FileDownloader.fileName("attachment; filename=\"../../c.zip\"; size=1", uri));
        assertEquals("download", FileDownloader.fileName("attachment; filename=\"..\"", uri));
    }
}
