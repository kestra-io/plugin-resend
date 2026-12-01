package io.kestra.plugin.resend;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.resend.services.emails.model.CreateEmailOptions;

import io.kestra.core.http.client.configurations.ProxyConfiguration;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContextFactory;

import jakarta.inject.Inject;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
class ResendClientFactoryTest {
    private static final String BASE_URL = "http://resend.invalid";

    @Inject
    private RunContextFactory runContextFactory;

    private ServerSocket server;
    private final List<String> proxyAuthHeaders = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startProxy() throws IOException {
        server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        var thread = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    var socket = server.accept();
                    new Thread(() -> serve(socket)).start();
                } catch (IOException e) {
                    return;
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    @AfterEach
    void stopProxy() throws IOException {
        server.close();
    }

    @Test
    void sendsThroughProxyAfter407Challenge() throws Exception {
        var resend = ResendClientFactory.create(runContextFactory.of(), Property.ofValue("re_key"), proxy("user", "secret"), BASE_URL);

        var response = resend.emails().send(email());

        assertThat(response.getId(), is("fake-id"));
        assertThat(proxyAuthHeaders, hasSize(2));
        assertThat(proxyAuthHeaders.get(0), is(""));
        assertThat(proxyAuthHeaders.get(1), is(basic("user", "secret")));
    }

    @Test
    void wrongPasswordFailsWithoutLooping() throws Exception {
        var resend = ResendClientFactory.create(runContextFactory.of(), Property.ofValue("re_key"), proxy("user", "wrong"), BASE_URL);

        assertThrows(Exception.class, () -> resend.emails().send(email()));

        assertThat(proxyAuthHeaders, hasSize(2));
    }

    @Test
    void addressWithDirectTypeFails() {
        var proxy = ProxyConfiguration.builder()
            .address(Property.ofValue("localhost"))
            .port(Property.ofValue(3128))
            .build();

        var e = assertThrows(IllegalArgumentException.class,
            () -> ResendClientFactory.create(runContextFactory.of(), Property.ofValue("re_key"), proxy));

        assertThat(e.getMessage(), containsString("proxy.type"));
    }

    @Test
    void missingPortFails() {
        var proxy = ProxyConfiguration.builder()
            .type(Property.ofValue(Proxy.Type.HTTP))
            .address(Property.ofValue("localhost"))
            .build();

        var e = assertThrows(IllegalArgumentException.class,
            () -> ResendClientFactory.create(runContextFactory.of(), Property.ofValue("re_key"), proxy));

        assertThat(e.getMessage(), containsString("proxy.port"));
    }

    @Test
    void socksWithCredentialsFails() {
        var proxy = ProxyConfiguration.builder()
            .type(Property.ofValue(Proxy.Type.SOCKS))
            .address(Property.ofValue("localhost"))
            .port(Property.ofValue(1080))
            .username(Property.ofValue("user"))
            .password(Property.ofValue("secret"))
            .build();

        var e = assertThrows(IllegalArgumentException.class,
            () -> ResendClientFactory.create(runContextFactory.of(), Property.ofValue("re_key"), proxy));

        assertThat(e.getMessage(), containsString("HTTP proxies"));
        assertThat(e.getMessage(), not(containsString("secret")));
    }

    @Test
    void withoutProxyBuildsDefaultClient() throws Exception {
        assertThat(ResendClientFactory.create(runContextFactory.of(), Property.ofValue("re_key"), null), notNullValue());
    }

    private ProxyConfiguration proxy(String username, String password) {
        return ProxyConfiguration.builder()
            .type(Property.ofValue(Proxy.Type.HTTP))
            .address(Property.ofValue("127.0.0.1"))
            .port(Property.ofValue(server.getLocalPort()))
            .username(Property.ofValue(username))
            .password(Property.ofValue(password))
            .build();
    }

    private static CreateEmailOptions email() {
        return CreateEmailOptions.builder()
            .from("from@example.com")
            .to("to@example.com")
            .subject("hello")
            .text("hello")
            .build();
    }

    private static String basic(String user, String password) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    private void serve(Socket socket) {
        try (socket) {
            var in = new BufferedInputStream(socket.getInputStream());
            var out = socket.getOutputStream();
            while (true) {
                var requestLine = readLine(in);
                if (requestLine == null || requestLine.isEmpty()) {
                    return;
                }
                var contentLength = 0;
                var proxyAuth = "";
                String line;
                while ((line = readLine(in)) != null && !line.isEmpty()) {
                    var lower = line.toLowerCase();
                    if (lower.startsWith("content-length:")) {
                        contentLength = Integer.parseInt(line.substring(15).trim());
                    } else if (lower.startsWith("proxy-authorization:")) {
                        proxyAuth = line.substring(20).trim();
                    }
                }
                in.readNBytes(contentLength);
                proxyAuthHeaders.add(proxyAuth);

                String response;
                if (proxyAuth.equals(basic("user", "secret"))) {
                    var body = "{\"id\":\"fake-id\"}";
                    response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.length() + "\r\n\r\n" + body;
                } else {
                    response = "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"test\"\r\nContent-Length: 0\r\n\r\n";
                }
                out.write(response.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (IOException ignored) {
            // client closed the connection
        }
    }

    private static String readLine(InputStream in) throws IOException {
        var sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                return sb.toString().stripTrailing();
            }
            sb.append((char) c);
        }
        return sb.isEmpty() ? null : sb.toString();
    }
}
