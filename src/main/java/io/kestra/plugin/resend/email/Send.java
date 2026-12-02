package io.kestra.plugin.resend.email;

import java.io.InputStream;
import java.net.URI;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.resend.Resend;
import com.resend.core.net.RequestOptions;
import com.resend.services.emails.model.CreateEmailOptions;
import com.resend.services.emails.model.CreateEmailResponse;
import com.resend.services.emails.model.Tag;

import io.kestra.core.http.client.configurations.ProxyConfiguration;
import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.Task;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.resend.ResendClientFactory;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.*;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import static io.kestra.core.utils.Rethrow.throwFunction;
import io.kestra.core.models.annotations.PluginProperty;

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
@Schema(
    title = "Send email via Resend API",
    description = "Sends an email through Resend with To/CC/BCC, headers, tags, attachments from Kestra storage (`uri`) or remote URLs (`path`), and optional scheduled send time. Requires a verified sender domain and API key; all properties render with the flow context."
)
@Plugin(
    examples = {
        @Example(
            full = true,
            title = "Send a simple email",
            code = """
                id: send_email
                namespace: company.team

                tasks:
                  - id: notify
                    type: io.kestra.plugin.resend.email.Send
                    from: "your-email@example.com"
                    to:
                      - "demo@example.com"
                    subject: "Welcome!"
                    html: "<h1>Hello</h1>"
                    apiKey: "{{ secret('RESEND_API_KEY') }}"
                """
        ),
        @Example(
            full = true,
            title = "Send an email with attachment.",
            code = """
                id: send_email_with_attachment
                namespace: company.team

                inputs:
                  - id: user_file
                    type: FILE

                tasks:
                  - id: send_email
                    type: io.kestra.plugin.resend.email.Send
                    from: "user@example.com"
                    to:
                      - "recipient@example.com"
                    subject: "Welcome with attachment!"
                    html: "<h1>Hello</h1><p>Here’s your file.</p>"
                    attachments:
                      - name: "test.pdf"
                        uri: "{{ inputs.user_file }}"
                        contentType: "application/pdf"
                    apiKey: "{{ secret('RESEND_API_KEY') }}"
                """
        ),
        @Example(
            full = true,
            title = "Schedule email with tags and remote attachment",
            code = """
                id: send_email_scheduled
                namespace: company.team

                tasks:
                  - id: send_email
                    type: io.kestra.plugin.resend.email.Send
                    from: "alerts@example.com"
                    to:
                      - "ops@example.com"
                    subject: "Nightly report"
                    text: "Report ready. See attached log."
                    attachments:
                      - name: "log.txt"
                        path: "https://example.com/logs/today.txt"
                    tags:
                      - name: "env"
                        value: "prod"
                      - name: "type"
                        value: "report"
                    headers:
                      X-Source: "kestra-flow"
                    scheduledAt: "2024-08-05T11:52:01.858Z"
                    apiKey: "{{ secret('RESEND_API_KEY') }}"
                """
        ),
        @Example(
            full = true,
            title = "Send an email through an authenticated HTTP proxy",
            code = """
                id: send_email_via_proxy
                namespace: company.team

                tasks:
                  - id: notify
                    type: io.kestra.plugin.resend.email.Send
                    from: "your-email@example.com"
                    to:
                      - "demo@example.com"
                    subject: "Welcome!"
                    html: "<h1>Hello</h1>"
                    apiKey: "{{ secret('RESEND_API_KEY') }}"
                    proxy:
                      type: HTTP
                      address: "proxy.example.com"
                      port: 3128
                      username: "{{ secret('PROXY_USERNAME') }}"
                      password: "{{ secret('PROXY_PASSWORD') }}"
                """
        )
    }
)
public class Send extends Task implements RunnableTask<Send.Output> {
    @Schema(
        title = "Resend API key",
        description = "Secret Resend token used for authentication."
    )
    @NotNull
    @PluginProperty(group = "main", secret = true)
    private Property<String> apiKey;

    @Schema(
        title = "Sender",
        description = "Sender email address that belongs to a verified domain in Resend."
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> from;

    @Schema(
        title = "Recipients",
        description = "Recipient addresses; accepts a string or list rendered from context."
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<List<String>> to;

    @Schema(
        title = "Subject",
        description = "Subject line required by Resend."
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> subject;

    @Schema(
        title = "CC",
        description = "Optional CC recipients"
    )
    @PluginProperty(group = "advanced")
    private Property<List<String>> cc;

    @Schema(
        title = "BCC",
        description = "Optional BCC recipients"
    )
    @PluginProperty(group = "advanced")
    private Property<List<String>> bcc;

    @Schema(
        title = "Reply-To",
        description = "Optional Reply-To addresses as a string or list."
    )
    @PluginProperty(group = "destination")
    private Property<List<String>> replyTo;

    @Schema(
        title = "HTML Body",
        description = "HTML body; Resend requires either html or text to be provided."
    )
    @PluginProperty(group = "advanced")
    private Property<String> html;

    @Schema(
        title = "Text Body",
        description = "Plain text body; Resend requires either text or html to be provided."
    )
    @PluginProperty(group = "advanced")
    private Property<String> text;

    @Schema(
        title = "Headers",
        description = "Custom headers as string key/value pairs."
    )
    @PluginProperty(group = "advanced")
    private Property<Map<String, String>> headers;

    @Schema(
        title = "Idempotency Key",
        description = "Optional key used to safely retry a request without accidentally sending the same email twice; sent to Resend as the `Idempotency-Key` header."
    )
    @PluginProperty(group = "connection")
    private Property<String> idempotencyKey;

    @Schema(
        title = "Scheduled At",
        description = "ISO 8601 timestamp for scheduled send (e.g., 2024-08-05T11:52:01.858Z)."
    )
    @PluginProperty(group = "advanced")
    private Property<String> scheduledAt;

    @Schema(
        title = "Attachments",
        description = "Attachments defined by name plus either `uri` (Kestra storage) or `path` (HTTP/HTTPS); optional contentType and contentId."
    )
    @PluginProperty(group = "advanced")
    private Property<List<Attachment>> attachments;

    @Schema(
        title = "Tags",
        description = "Custom tags (name/value pairs) for tracking"
    )
    @PluginProperty(group = "advanced")
    private Property<List<Tag>> tags;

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

        CreateEmailOptions.Builder params = CreateEmailOptions.builder()
            .from(runContext.render(from).as(String.class).orElseThrow())
            .to(runContext.render(to).asList(String.class))
            .subject(runContext.render(subject).as(String.class).orElseThrow())
            .cc(runContext.render(cc).asList(String.class))
            .bcc(runContext.render(bcc).asList(String.class))
            .replyTo(runContext.render(replyTo).asList(String.class))
            .html(runContext.render(html).as(String.class).orElse(null))
            .text(runContext.render(text).as(String.class).orElse(null))
            .headers(runContext.render(headers).asMap(String.class, String.class))
            .scheduledAt(runContext.render(scheduledAt).as(String.class).orElse(null))
            .tags(runContext.render(tags).asList(Tag.class));

        if (attachments != null) {
            params.attachments(attachmentResources(runContext.render(attachments).asList(Attachment.class), runContext));
        }

        String rIdempotencyKey = runContext.render(idempotencyKey).as(String.class).orElse(null);

        CreateEmailResponse response = rIdempotencyKey != null
            ? resend.emails().send(params.build(), RequestOptions.builder().setIdempotencyKey(rIdempotencyKey).build())
            : resend.emails().send(params.build());

        return Output.builder()
            .id(response.getId())
            .build();
    }

    private List<com.resend.services.emails.model.Attachment> attachmentResources(List<Attachment> list, RunContext runContext) throws Exception {
        return list.stream()
            .map(throwFunction(attachment ->
            {
                String rName = runContext.render(attachment.getName()).as(String.class).orElseThrow();
                String rContentId = runContext.render(attachment.getContentId()).as(String.class).orElse(null);
                String rContentType = runContext.render(attachment.getContentType()).as(String.class).orElse(null);

                String rPath = runContext.render(attachment.getPath()).as(String.class).orElse(null);
                if (rPath != null) {
                    return com.resend.services.emails.model.Attachment.builder()
                        .fileName(rName)
                        .contentId(rContentId)
                        .path(rPath)
                        .contentType(rContentType)
                        .build();
                }

                String rUri = runContext.render(attachment.getUri()).as(String.class).orElse(null);
                if (rUri != null) {
                    try (InputStream inputStream = runContext.storage().getFile(URI.create(rUri))) {
                        byte[] bytes = inputStream.readAllBytes();
                        String base64 = Base64.getEncoder().encodeToString(bytes);

                        return com.resend.services.emails.model.Attachment.builder()
                            .fileName(rName)
                            .contentId(rContentId)
                            .content(base64)
                            .contentType(rContentType)
                            .build();
                    }
                }

                throw new IllegalArgumentException("Attachment must define either 'uri' (Kestra file) or 'path' (remote file).");
            }))
            .collect(Collectors.toList());
    }

    @Getter
    @Builder
    @Jacksonized
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class Attachment {
        @Schema(
            title = "Attachment from Kestra storage",
            description = "Use a kestra:// URI; the file is read from internal storage and Base64 encoded."
        )
        private Property<String> uri;

        @Schema(
            title = "Remote HTTP/HTTPS file URL",
            description = "Resend downloads the file directly from the provided URL."
        )
        private Property<String> path;

        @Schema(
            title = "Attachment file name",
            description = "Displayed filename, for example 'report.pdf'."
        )
        @NotNull
        private Property<String> name;

        @Schema(
            title = "Content ID",
            description = "CID used to reference the attachment inline in HTML (cid:...)."
        )
        private Property<String> contentId;

        @Schema(
            title = "MIME type",
            description = "Optional MIME type override when not detected automatically."
        )
        private Property<String> contentType;
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Resend email ID")
        private final String id;
    }
}
