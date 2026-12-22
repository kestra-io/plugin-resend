package io.kestra.plugin.resend.email;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Pattern;

import com.resend.core.exception.ResendException;

import io.kestra.core.http.client.configurations.ProxyConfiguration;
import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.Task;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.resend.ResendClientFactory;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
@Schema(
    title = "Get an email from Resend",
    description = """
        Retrieves an email's metadata, content and latest delivery status (`lastEvent`) by its ID.
        `email.Get` retrieves emails sent through the API (outbound only); received emails are a different resource.
        The email can be in any state, including scheduled, queued, canceled, failed or bounced.
        `lastEvent` is one of `scheduled`, `queued`, `sent`, `delivered`, `delivery_delayed`, `bounced`, `failed`, `suppressed`, `canceled`, `complained`, `opened` or `clicked`."""
)
@Plugin(
    examples = {
        @Example(
            full = true,
            title = "Get an email after sending it",
            code = """
                id: check_resend_email_status
                namespace: company.team

                tasks:
                  - id: send_email
                    type: io.kestra.plugin.resend.email.Send
                    apiKey: "{{ secret('RESEND_API_KEY') }}"
                    from: "alerts@example.com"
                    to:
                      - "user@example.com"
                    subject: "Invoice #1042"
                    text: "Your invoice is attached."

                  - id: get_email
                    type: io.kestra.plugin.resend.email.Get
                    apiKey: "{{ secret('RESEND_API_KEY') }}"
                    emailId: "{{ outputs.send_email.id }}"
                """
        ),
        @Example(
            full = true,
            title = "Read lastEvent of an email by ID",
            code = """
                id: check_scheduled_email
                namespace: company.team

                inputs:
                  - id: email_id
                    type: STRING

                tasks:
                  - id: get_email
                    type: io.kestra.plugin.resend.email.Get
                    apiKey: "{{ secret('RESEND_API_KEY') }}"
                    emailId: "{{ inputs.email_id }}"

                  - id: log_status
                    type: io.kestra.plugin.core.log.Log
                    message: "Email status: {{ outputs.get_email.lastEvent }}"
                """
        )
    }
)
public class Get extends Task implements RunnableTask<Get.Output> {
    private static final Pattern EMAIL_ID_PATTERN = Pattern.compile("^[A-Za-z0-9-]+$");

    @Schema(
        title = "Resend API key",
        description = "Secret Resend token used for authentication."
    )
    @NotNull
    @ToString.Exclude
    @PluginProperty(group = "connection", secret = true)
    private Property<String> apiKey;

    @Schema(
        title = "Email ID",
        description = """
            ID of the email to retrieve, for example `{{ outputs.send_email.id }}`, a webhook `email_id` or a flow input.
            Only letters, numbers and hyphens are allowed."""
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> emailId;

    @Schema(
        title = "Proxy configuration",
        description = """
            Optional HTTP or SOCKS proxy used to reach the Resend API. Set `type` explicitly to `HTTP` or `SOCKS`
            (it defaults to `DIRECT`, which is rejected when `address` is set) and provide `address` and `port`.
            `username` and `password` enable Basic proxy authentication and are only supported for `HTTP` proxies.
            Without `proxy`, the task connects directly and does not apply Kestra's global proxy settings (standard JVM proxy settings such as `-Dhttps.proxyHost` still apply)."""
    )
    @PluginProperty(group = "connection")
    private ProxyConfiguration proxy;

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rEmailId = runContext.render(emailId).as(String.class)
            .filter(id -> !id.isBlank())
            .orElseThrow(() -> new IllegalArgumentException("'emailId' is required"));

        if (!EMAIL_ID_PATTERN.matcher(rEmailId).matches()) {
            throw new IllegalArgumentException("'emailId' must only contain letters, numbers and hyphens");
        }
        var resend = ResendClientFactory.create(runContext, apiKey, proxy);

        try {
            var email = resend.emails().get(rEmailId);
            if (email == null || email.getId() == null) {
                throw new IllegalStateException("Resend returned an empty response for email '" + rEmailId + "': verify that the emailId exists and the API key has access");
            }

            return Output.builder()
                .id(email.getId())
                .from(email.getFrom())
                .to(email.getTo())
                .cc(email.getCc())
                .bcc(email.getBcc())
                .replyTo(email.getReplyTo())
                .subject(email.getSubject())
                .html(email.getHtml())
                .text(email.getText())
                .createdAt(parseCreatedAt(email.getCreatedAt()))
                .lastEvent(email.getLastEvent())
                .messageId(email.getMessageId())
                .build();
        } catch (ResendException e) {
            throw new IllegalStateException("Failed to retrieve Resend email '" + rEmailId + "': " + e.getMessage(), e);
        }
    }

    private static Instant parseCreatedAt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }

        var normalized = raw.trim().replace(' ', 'T');
        if (normalized.matches(".*[+-]\\d{2}$")) {
            normalized = normalized + ":00";
        }

        try {
            return OffsetDateTime.parse(normalized).toInstant();
        } catch (DateTimeParseException e) {
            throw new IllegalStateException("Failed to parse Resend email 'createdAt' timestamp '" + raw + "'", e);
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Email ID")
        private final String id;

        @Schema(title = "Sender")
        private final String from;

        @Schema(title = "Recipients")
        private final List<String> to;

        @Schema(title = "CC recipients")
        private final List<String> cc;

        @Schema(title = "BCC recipients")
        private final List<String> bcc;

        @Schema(title = "Reply-To addresses")
        private final List<String> replyTo;

        @Schema(title = "Subject")
        private final String subject;

        @Schema(title = "HTML body")
        private final String html;

        @Schema(title = "Text body")
        private final String text;

        @Schema(title = "Creation time")
        private final Instant createdAt;

        @Schema(
            title = "Latest delivery status",
            description = """
                One of `scheduled`, `queued`, `sent`, `delivered`, `delivery_delayed`, `bounced`, `failed`, `suppressed`, `canceled`, `complained`, `opened` or `clicked`."""
        )
        private final String lastEvent;

        @Schema(title = "Message ID")
        private final String messageId;
    }
}