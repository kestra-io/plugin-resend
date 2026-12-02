package io.kestra.plugin.resend.domain;

import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.resend.Resend;
import com.resend.services.domains.model.CreateDomainOptions;
import com.resend.services.domains.model.CreateDomainResponse;

import io.kestra.core.http.client.configurations.ProxyConfiguration;
import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.Task;
import io.kestra.core.runners.RunContext;
import io.kestra.core.serializers.JacksonMapper;
import io.kestra.plugin.resend.ResendClientFactory;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.*;
import lombok.experimental.SuperBuilder;
import io.kestra.core.models.annotations.PluginProperty;

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
@Schema(
    title = "Provision a Resend sending domain",
    description = "Registers a sending domain in Resend with optional region (default `us-east-1`) and custom return path. Requires an API key; DNS verification remains pending until you publish the provided records."
)
@Plugin(
    examples = {
        @Example(
            full = true,
            title = "Create a domain",
            code = """
                id: create_domain
                namespace: company.team

                tasks:
                  - id: add_domain
                    type: io.kestra.plugin.resend.domain.Create
                    apiKey: "{{ secret('RESEND_API_KEY') }}"
                    name: "example.com"
                    region: "us-east-1"
                """
        ),
        @Example(
            full = true,
            title = "Create a domain with custom return path",
            code = """
                id: create_domain_custom_return_path
                namespace: company.team

                tasks:
                  - id: add_domain
                    type: io.kestra.plugin.resend.domain.Create
                    apiKey: "{{ secret('RESEND_API_KEY') }}"
                    name: "example.org"
                    region: "eu-west-1"
                    customReturnPath: "mail"
                """
        )
    }
)
public class Create extends Task implements RunnableTask<Create.Output> {
    @Schema(
        title = "Resend API key",
        description = "Secret Resend token used for authentication."
    )
    @NotNull
    @PluginProperty(group = "main", secret = true)
    private Property<String> apiKey;

    @Schema(
        title = "Domain name",
        description = "Domain to register in Resend (e.g., `example.com`)."
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> name;

    @Schema(
        title = "Region",
        description = "Sending region; defaults to `us-east-1` when not provided."
    )
    @PluginProperty(group = "connection")
    private Property<String> region;

    @Schema(
        title = "Custom return path",
        description = "Subdomain for the Return-Path address; defaults to `send`. Avoid values like `test`, as they may appear to recipients."
    )
    @PluginProperty(group = "destination")
    private Property<String> customReturnPath;

    @Schema(
        title = "Proxy configuration",
        description = """
            Optional HTTP or SOCKS proxy used to reach the Resend API. Set `type` explicitly to `HTTP` or `SOCKS` \
            (it defaults to `DIRECT`, which is rejected when `address` is set) and provide `address` and `port`. \
            `username` and `password` enable Basic proxy authentication and are only supported for `HTTP` proxies. \
            Without `proxy`, the task connects directly and does not apply Kestra's global proxy settings (standard JVM proxy settings such as `-Dhttps.proxyHost` still apply)."""
    )
    @PluginProperty(group = "connection")
    private ProxyConfiguration proxy;

    @Override
    public Output run(RunContext runContext) throws Exception {
        var resend = ResendClientFactory.create(runContext, apiKey, proxy);

        CreateDomainOptions options = CreateDomainOptions.builder()
            .name(runContext.render(name).as(String.class).orElseThrow())
            .region(runContext.render(region).as(String.class).orElse("us-east-1"))
            .customReturnPath(runContext.render(customReturnPath).as(String.class).orElse(null))
            .build();

        CreateDomainResponse response = resend.domains().create(options);

        runContext.logger().info("Created Resend Domain: {}", response);

        Map<String, Object> result = JacksonMapper.ofJson().convertValue(response, new TypeReference<>() {
        });

        return Output.builder()
            .id(response.getId())
            .result(result)
            .build();
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Created Domain ID")
        private final String id;

        @Schema(title = "Raw response from Resend")
        private final Map<String, Object> result;
    }
}
