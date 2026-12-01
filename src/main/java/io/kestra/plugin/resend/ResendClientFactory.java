package io.kestra.plugin.resend;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;

import com.resend.Resend;
import com.resend.core.net.impl.HttpClient;

import io.kestra.core.exceptions.IllegalVariableEvaluationException;
import io.kestra.core.http.client.configurations.ProxyConfiguration;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;

import okhttp3.Credentials;
import okhttp3.OkHttpClient;

public final class ResendClientFactory {
    private static final String PROXY_AUTHORIZATION = "Proxy-Authorization";

    private ResendClientFactory() {
    }

    public static Resend create(RunContext runContext, Property<String> apiKey, ProxyConfiguration proxy) throws IllegalVariableEvaluationException, IOException {
        return create(runContext, apiKey, proxy, null);
    }

    static Resend create(RunContext runContext, Property<String> apiKey, ProxyConfiguration proxy, String baseUrl) throws IllegalVariableEvaluationException, IOException {
        var rApiKey = runContext.render(apiKey).as(String.class).orElseThrow(() -> new IllegalArgumentException("'apiKey' is required"));

        var rAddress = proxy == null ? null : runContext.render(proxy.getAddress()).as(String.class).filter(a -> !a.isBlank()).orElse(null);
        if (rAddress == null) {
            return baseUrl == null ? new Resend(rApiKey) : build(rApiKey, new OkHttpClient(), baseUrl);
        }

        var rType = runContext.render(proxy.getType()).as(Proxy.Type.class).orElse(Proxy.Type.DIRECT);
        if (rType == Proxy.Type.DIRECT) {
            throw new IllegalArgumentException("Set `proxy.type` to `HTTP` or `SOCKS` when `proxy.address` is set; `DIRECT` would bypass the proxy.");
        }

        var rPort = runContext.render(proxy.getPort()).as(Integer.class)
            .orElseThrow(() -> new IllegalArgumentException("`proxy.port` is required when `proxy.address` is set."));
        var rUsername = runContext.render(proxy.getUsername()).as(String.class).filter(u -> !u.isBlank()).orElse(null);
        var rPassword = runContext.render(proxy.getPassword()).as(String.class).orElse("");

        if (rUsername != null && rType != Proxy.Type.HTTP) {
            throw new IllegalArgumentException("Proxy authentication is only supported for HTTP proxies; remove `proxy.username` and `proxy.password` or set `proxy.type` to `HTTP`.");
        }

        runContext.logger().debug("Using {} proxy {}:{}", rType, rAddress, rPort);

        var okHttp = HttpClient.getDefault().getOkHttpClient().newBuilder()
            .proxy(new Proxy(rType, InetSocketAddress.createUnresolved(rAddress, rPort)));

        if (rUsername != null) {
            var credentials = Credentials.basic(rUsername, rPassword);
            okHttp.proxyAuthenticator((route, response) -> {
                // Already answered once: credentials are wrong, stop instead of looping.
                if (response.request().header(PROXY_AUTHORIZATION) != null) {
                    return null;
                }
                return response.request().newBuilder().header(PROXY_AUTHORIZATION, credentials).build();
            });
        }

        return build(rApiKey, okHttp.build(), baseUrl);
    }

    private static Resend build(String apiKey, OkHttpClient okHttp, String baseUrl) {
        var client = baseUrl == null ? new HttpClient(okHttp) : new HttpClient(okHttp, baseUrl);
        return Resend.builder().apiKey(apiKey).httpClient(client).build();
    }
}
