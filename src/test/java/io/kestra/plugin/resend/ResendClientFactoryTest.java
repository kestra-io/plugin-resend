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

import io.kestra.core.http.client.configurations.ProxyConfiguration;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.utils.IdUtils;
import io.kestra.plugin.resend.domain.Create;
import io.kestra.plugin.resend.email.Get;
import io.kestra.plugin.resend.email.Send;

import jakarta.inject.Inject;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
class ResendClientFactoryTest {
    private static final String USER = "user";
    private static final String PASSWORD = "s3cret-pass";

    @Inject
    private RunContextFactory runContextFactory;

    private ServerSocket server;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private final List<String> connectRequests = new CopyOnWriteArrayList<>();
    private final List<String> proxyAuthHeaders = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startProxy() throws IOException {
        server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        var acceptor = new Thread(() ->
        {
            while (!server.isClosed()) {
                try {
                    var socket = server.accept();
                    sockets.add(socket);
                    var handler = new Thread(() -> serve(socket));
                    handler.setDaemon(true);
                    handler.start();
                } catch (IOException e) {
                    return;
                }
            }
        });
        acceptor.setDaemon(true);
        acceptor.start();
    }

    @AfterEach
    void stopProxy() throws IOException {
        server.close();
        for (var socket : sockets) {
            socket.close();
        }
    }

    @Test
    void sendConnectsThroughProxyWithPreemptiveAuth() {
        var task = send(proxy(USER, PASSWORD));

        var e = assertThrows(Exception.class, () -> task.run(runContextFactory.of()));

        assertThat(messages(e), not(containsString("proxy.username")));
        assertThat(connectRequests, not(empty()));
        assertThat(connectRequests, everyItem(startsWith("CONNECT api.resend.com:443")));
        assertThat(proxyAuthHeaders, not(empty()));
        assertThat(proxyAuthHeaders, hasSize(connectRequests.size()));
        assertThat(proxyAuthHeaders, everyItem(is(basic(USER, PASSWORD))));
    }

    @Test
    void createConnectsThroughProxyWithPreemptiveAuth() {
        var task = Create.builder()
            .id(IdUtils.create())
            .type(Create.class.getName())
            .apiKey(Property.ofValue("re_key"))
            .name(Property.ofValue("example.com"))
            .proxy(proxy(USER, PASSWORD))
            .build();

        var e = assertThrows(Exception.class, () -> task.run(runContextFactory.of()));

        assertThat(messages(e), not(containsString("proxy.username")));
        assertThat(connectRequests, not(empty()));
        assertThat(proxyAuthHeaders, not(empty()));
        assertThat(proxyAuthHeaders, hasSize(connectRequests.size()));
        assertThat(proxyAuthHeaders, everyItem(is(basic(USER, PASSWORD))));
    }

    @Test
    void getConnectsThroughProxyWithPreemptiveAuth() {
        var task = Get.builder()
            .id(IdUtils.create())
            .type(Get.class.getName())
            .apiKey(Property.ofValue("re_key"))
            .emailId(Property.ofValue("49a3999c-0ce1-4ea6-ab68-afcd6dc2e794"))
            .proxy(proxy(USER, PASSWORD))
            .build();

        var e = assertThrows(Exception.class, () -> task.run(runContextFactory.of()));

        assertThat(messages(e), not(containsString("proxy.username")));
        assertThat(connectRequests, not(empty()));
        assertThat(connectRequests, everyItem(startsWith("CONNECT api.resend.com:443")));
        assertThat(proxyAuthHeaders, not(empty()));
        assertThat(proxyAuthHeaders, hasSize(connectRequests.size()));
        assertThat(proxyAuthHeaders, everyItem(is(basic(USER, PASSWORD))));
    }

    @Test
    void wrongPasswordFailsOnceWithActionableMessage() {
        var task = send(proxy(USER, "wrong-pass"));

        var e = assertThrows(Exception.class, () -> task.run(runContextFactory.of()));

        var message = messages(e);
        assertThat(message, containsString("proxy.username"));
        assertThat(message, containsString("proxy.password"));
        assertThat(message, not(containsString("wrong-pass")));
        assertThat(connectRequests, hasSize(1));
        assertThat(proxyAuthHeaders, contains(basic(USER, "wrong-pass")));
    }

    @Test
    void addressWithDirectTypeFails() {
        var proxy = ProxyConfiguration.builder()
            .address(Property.ofValue("localhost"))
            .port(Property.ofValue(3128))
            .build();

        var e = assertThrows(
            IllegalArgumentException.class,
            () -> ResendClientFactory.create(runContextFactory.of(), Property.ofValue("re_key"), proxy)
        );

        assertThat(e.getMessage(), containsString("proxy.type"));
    }

    @Test
    void missingPortFails() {
        var proxy = ProxyConfiguration.builder()
            .type(Property.ofValue(Proxy.Type.HTTP))
            .address(Property.ofValue("localhost"))
            .build();

        var e = assertThrows(
            IllegalArgumentException.class,
            () -> ResendClientFactory.create(runContextFactory.of(), Property.ofValue("re_key"), proxy)
        );

        assertThat(e.getMessage(), containsString("proxy.port"));
    }

    @Test
    void socksWithCredentialsFails() {
        var proxy = ProxyConfiguration.builder()
            .type(Property.ofValue(Proxy.Type.SOCKS))
            .address(Property.ofValue("localhost"))
            .port(Property.ofValue(1080))
            .username(Property.ofValue(USER))
            .password(Property.ofValue(PASSWORD))
            .build();

        var e = assertThrows(
            IllegalArgumentException.class,
            () -> ResendClientFactory.create(runContextFactory.of(), Property.ofValue("re_key"), proxy)
        );

        assertThat(e.getMessage(), containsString("HTTP proxies"));
        assertThat(e.getMessage(), not(containsString(PASSWORD)));
    }

    @Test
    void withoutProxyBuildsDefaultClient() throws Exception {
        assertThat(ResendClientFactory.create(runContextFactory.of(), Property.ofValue("re_key"), null), notNullValue());
    }

    private Send send(ProxyConfiguration proxy) {
        return Send.builder()
            .id(IdUtils.create())
            .type(Send.class.getName())
            .apiKey(Property.ofValue("re_key"))
            .from(Property.ofValue("from@example.com"))
            .to(Property.ofValue(List.of("to@example.com")))
            .subject(Property.ofValue("hello"))
            .text(Property.ofValue("hello"))
            .proxy(proxy)
            .build();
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

    private static String messages(Throwable e) {
        var sb = new StringBuilder();
        for (var t = e; t != null; t = t.getCause()) {
            sb.append(t.getMessage()).append(" | ");
        }
        return sb.toString();
    }

    private static String basic(String user, String password) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    private void serve(Socket socket) {
        try (socket) {
            var in = new BufferedInputStream(socket.getInputStream());
            var out = socket.getOutputStream();
            var requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            var proxyAuth = "";
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                if (line.toLowerCase().startsWith("proxy-authorization:")) {
                    proxyAuth = line.substring(20).trim();
                }
            }
            connectRequests.add(requestLine);
            if (!proxyAuth.isEmpty()) {
                proxyAuthHeaders.add(proxyAuth);
            }

            if (proxyAuth.equals(basic(USER, PASSWORD))) {
                out.write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            } else {
                out.write("HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"test\"\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            }
            out.flush();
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
